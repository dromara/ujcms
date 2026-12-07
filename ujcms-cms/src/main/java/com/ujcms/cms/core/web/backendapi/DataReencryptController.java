package com.ujcms.cms.core.web.backendapi;

import com.ujcms.cms.core.aop.annotations.OperationLog;
import com.ujcms.cms.core.aop.enums.OperationType;
import com.ujcms.cms.core.security.SecretDecryptException;
import com.ujcms.cms.core.security.SecretReencryptor;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.UserService;
import com.ujcms.cms.core.support.UrlConstants;
import com.ujcms.cms.ext.service.MessageBoardService;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Responses.Body;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 更换 {@code ujcms.data-secret-key} 之后的重新加密 Controller。
 * <p>
 * 更换密钥的做法：把原来的密钥写入 {@code ujcms.data-secret-key-previous}、新密钥写入 {@code ujcms.data-secret-key}，
 * 重启后旧数据照常读取（{@link com.ujcms.cms.core.security.Sm4StringTypeHandler} 逐个密钥试解，按手机号 / 邮箱的查找
 * 同时比对旧索引）；再调用本接口，把全部登记加密的数据改用当前密钥保存。官方登记加密的表有三张：全局设置、用户、留言
 * （{@code SecretColumnGuardTest} 在新增加密列时提醒补上）；商业模块的表（依申请公开、领导信箱，
 * {@code CommercialSecretColumnGuardTest} 把守）和二次开发的表实现 {@link SecretReencryptor}，排在这三张之后。
 * 审计日志的签名不重签，见
 * {@link com.ujcms.cms.core.security.AuditSignature}。
 *
 * @author PONY
 */
@RestController("backendDataReencryptController")
@RequestMapping(UrlConstants.BACKEND_API + "/core/config")
public class DataReencryptController {
    /** 批大小。一次性维护操作，按 ID 键集分页逐批独立提交。 */
    private static final int BATCH_SIZE = 500;

    private final ConfigService configService;
    private final UserService userService;
    private final MessageBoardService messageBoardService;
    private List<SecretReencryptor> reencryptors = Collections.emptyList();

    public DataReencryptController(ConfigService configService, UserService userService,
                                   MessageBoardService messageBoardService) {
        this.configService = configService;
        this.userService = userService;
        this.messageBoardService = messageBoardService;
    }

    @Autowired(required = false)
    public void setReencryptors(List<SecretReencryptor> reencryptors) {
        this.reencryptors = reencryptors;
    }

    /**
     * 用当前的 {@code ujcms.data-secret-key} 重新加密全部登记加密的数据。仅全部功能权限可执行、且记审计日志。
     * <p>
     * 批量、可断点续跑、幂等：全局设置一次写完，用户和留言按 ID 每批独立提交；遇到解不开的密文或手机号 / 邮箱重复即中止，
     * 返回停在哪一类、哪个 ID 之后，以及已经写完的数量。<strong>不在应用启动时自动运行</strong>。
     */
    @PostMapping("reencrypt-data")
    @PreAuthorize("hasAnyAuthority('*')")
    @OperationLog(module = "config", operation = "reencryptData", type = OperationType.OTHER)
    public ResponseEntity<Body> reencryptData() {
        String stage = "全局设置";
        long lastId = 0;
        int config = 0;
        int users = 0;
        int messageBoards = 0;
        Map<String, Integer> others = new LinkedHashMap<>();
        try {
            config = configService.reencryptSecrets();
            stage = "用户";
            while (true) {
                UserService.PiiBackfillResult result = userService.reencryptPiiBatch(lastId, BATCH_SIZE);
                if (result.selected() == 0) {
                    break;
                }
                users += result.processed();
                lastId = result.lastId();
            }
            stage = "留言";
            lastId = 0;
            while (true) {
                MessageBoardService.ReencryptResult result = messageBoardService.reencryptBatch(lastId, BATCH_SIZE);
                if (result.processed() == 0) {
                    break;
                }
                messageBoards += result.processed();
                lastId = result.lastId();
            }
            for (SecretReencryptor reencryptor : reencryptors) {
                stage = reencryptor.reencryptName();
                lastId = 0;
                int count = 0;
                others.put(stage, count);
                while (true) {
                    SecretReencryptor.Batch result = reencryptor.reencryptBatch(lastId, BATCH_SIZE);
                    if (result.processed() == 0) {
                        break;
                    }
                    count += result.processed();
                    others.put(stage, count);
                    lastId = result.lastId();
                }
            }
        } catch (RuntimeException e) {
            StringBuilder done = new StringBuilder("全局设置 " + config + " 项、用户 " + users + " 个、留言 "
                    + messageBoards + " 条");
            others.forEach((name, count) -> done.append("、").append(name).append(' ').append(count).append(" 行"));
            return Responses.failure("重新加密中止，停在" + stage + "（ID 大于 " + lastId + " 的一批）。已完成："
                    + done + "。原因：" + reason(e));
        }
        return Responses.ok(new ReencryptDataResult(config, users, messageBoards, others));
    }

    /**
     * 中止原因。密文解不开时异常被 MyBatis 包了几层、夹带 SQL，取出原始提示；其它情况原样给出
     */
    static String reason(RuntimeException e) {
        int index = ExceptionUtils.indexOfType(e, SecretDecryptException.class);
        return index >= 0 ? ExceptionUtils.getThrowables(e)[index].getMessage() : String.valueOf(e.getMessage());
    }

    /**
     * 重新加密结果。
     *
     * @param config        重写的全局设置加密列数
     * @param users         重写了手机号 / 邮箱的用户数
     * @param messageBoards 重写了联系信息的留言数
     * @param others        经 {@link SecretReencryptor} 登记的其它数据（旗舰版的依申请公开、领导信箱，以及二次开发的表）
     *                      各重写的行数，按名称列出
     */
    public record ReencryptDataResult(int config, int users, int messageBoards, Map<String, Integer> others) {
    }
}
