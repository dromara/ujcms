package com.ujcms.cms.ext.service;

import com.github.pagehelper.Page;
import com.github.pagehelper.page.PageMethod;
import com.ujcms.cms.core.component.WordScreeningService;
import com.ujcms.cms.core.component.WordScreeningService.WordHit;
import com.ujcms.cms.core.component.WordScreeningService.WordType;
import com.ujcms.cms.core.listener.SiteDeleteListener;
import com.ujcms.cms.core.listener.UserDeleteListener;
import com.ujcms.cms.core.security.HtmlSanitizeService;
import com.ujcms.cms.core.security.PolicyTier;
import com.ujcms.cms.core.service.AttachmentService;
import com.ujcms.cms.ext.component.UgcSubmitDispatcher;
import com.ujcms.cms.ext.domain.MessageBoard;
import com.ujcms.cms.ext.domain.generated.GeneratedMessageBoard;
import com.ujcms.cms.ext.listener.UgcSubmitListener.UgcSubmission;
import com.ujcms.cms.ext.mapper.MessageBoardMapper;
import com.ujcms.cms.ext.service.args.MessageBoardArgs;
import com.ujcms.common.db.identifier.SnowflakeSequence;
import com.ujcms.common.query.QueryInfo;
import com.ujcms.common.query.QueryParser;
import com.ujcms.common.web.exception.LogicException;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/**
 * 留言板 Service
 *
 * @author PONY
 */
@Service
public class MessageBoardService implements SiteDeleteListener, UserDeleteListener {
    private final AttachmentService attachmentService;
    private final MessageBoardMapper mapper;
    private final SnowflakeSequence snowflakeSequence;
    private final HtmlSanitizeService sanitizeService;
    private final WordScreeningService wordScreeningService;
    private final UgcSubmitDispatcher ugcSubmitDispatcher;

    public MessageBoardService(AttachmentService attachmentService, MessageBoardMapper mapper,
                               SnowflakeSequence snowflakeSequence, HtmlSanitizeService sanitizeService,
                               WordScreeningService wordScreeningService, UgcSubmitDispatcher ugcSubmitDispatcher) {
        this.attachmentService = attachmentService;
        this.mapper = mapper;
        this.snowflakeSequence = snowflakeSequence;
        this.sanitizeService = sanitizeService;
        this.wordScreeningService = wordScreeningService;
        this.ugcSubmitDispatcher = ugcSubmitDispatcher;
    }

    @Transactional(rollbackFor = Exception.class)
    public void insert(MessageBoard bean, Long userId, String ip) {
        bean.setId(snowflakeSequence.nextId());
        bean.setUserId(userId);
        bean.setIp(ip);
        // text 为纯文本（前台/后台均为 textarea），由模板在输出时转义（bbcode()/FreeMarker escape），
        // 不做 HTML 清理：OWASP 输出会把全角标点编码成 &#xff1f; 等实体，再经模板转义即成乱码。
        // replyText 为富文本 HTML，模板按原样输出，须在 update 时按 STRICT 清理。
        mapper.insert(bean);
        attachmentService.insertRefer(GeneratedMessageBoard.TABLE_NAME,bean.getId(), bean.getAttachmentUrls());
        // 留言默认即待审核，词库命中无须改状态（docs/spec/ai/screening.md §4.2）；命中随事件带出供审核流水线记录
        String text = StringUtils.defaultString(bean.getTitle())
                + "\n" + StringUtils.defaultString(bean.getText());
        List<WordHit> dictHits = wordScreeningService.screen(text).stream()
                .filter(hit -> hit.type() == WordType.SENSITIVE).toList();
        ugcSubmitDispatcher.dispatch(new UgcSubmission(UgcSubmission.TYPE_MESSAGE_BOARD, bean.getId(),
                bean.getSiteId(), userId, text, dictHits, bean.getStatus()));
    }

    @Transactional(rollbackFor = Exception.class)
    public void update(MessageBoard bean) {
        bean.setReplyText(sanitizeService.sanitize(bean.getReplyText(), PolicyTier.STRICT));
        bean.setReplied(StringUtils.isNotBlank(bean.getReplyText()));
        mapper.update(bean);
        attachmentService.updateRefer(GeneratedMessageBoard.TABLE_NAME, bean.getId(), bean.getAttachmentUrls());
    }

    @Transactional(rollbackFor = Exception.class)
    public int delete(Long id) {
        attachmentService.deleteRefer(GeneratedMessageBoard.TABLE_NAME, id);
        return mapper.delete(id);
    }

    @Transactional(rollbackFor = Exception.class)
    public int delete(List<Long> ids) {
        return ids.stream().filter(Objects::nonNull).mapToInt(this::delete).sum();
    }

    @Nullable
    public MessageBoard select(Long id) {
        return mapper.select(id);
    }

    public List<MessageBoard> selectList(MessageBoardArgs args) {
        QueryInfo queryInfo = QueryParser.parse(args.getQueryMap(), GeneratedMessageBoard.TABLE_NAME, "id_desc");
        return mapper.selectAll(queryInfo);
    }

    public List<MessageBoard> selectList(MessageBoardArgs args, int offset, int limit) {
        return PageMethod.offsetPage(offset, limit, false).doSelectPage(() -> selectList(args));
    }

    public Page<MessageBoard> selectPage(MessageBoardArgs args, int page, int pageSize) {
        return PageMethod.startPage(page, pageSize).doSelectPage(() -> selectList(args));
    }

    public long count(MessageBoardArgs args) {
        return PageMethod.count(() -> selectList(args));
    }

    /**
     * 更换 {@code ujcms.data-secret-key} 之后的重新加密（单批，独立事务）。取出一批填了联系人、电话、邮箱或地址的留言，
     * 用当前密钥重写这四列；读取时当前密钥解不开的由 {@code ujcms.data-secret-key-previous} 里的旧密钥解开。
     * 键集分页（{@code id_ > lastId}），每批独立提交，可续跑；重复执行只是用当前密钥再写一遍。
     *
     * @param lastId    上一批已处理的最大留言ID（首批传 0）
     * @param batchSize 批大小
     * @return 本批处理结果
     */
    @Transactional(rollbackFor = Exception.class)
    public ReencryptResult reencryptBatch(long lastId, int batchSize) {
        List<MessageBoard> batch = PageMethod.offsetPage(0, batchSize, false)
                .doSelectPage(() -> mapper.listForReencrypt(lastId));
        long maxId = lastId;
        for (MessageBoard bean : batch) {
            maxId = Math.max(maxId, bean.getId());
            mapper.updateEncrypted(bean);
        }
        return new ReencryptResult(batch.size(), maxId);
    }

    /**
     * 重新加密单批结果。
     *
     * @param processed 本批重写的留言数；为 0 表示已全部处理完
     * @param lastId    本批已处理的最大留言ID，作为下一批的游标
     */
    public record ReencryptResult(int processed, long lastId) {
    }

    @Override
    public void preSiteDelete(Long siteId) {
        mapper.deleteBySiteId(siteId);
    }

    /**
     * 提交过或答复过留言的用户不能删除：留言是公开的记录，与文章、表单一样先由操作员处理
     */
    @Override
    public void preUserDelete(Long userId) {
        if (mapper.existsByUserId(userId) > 0) {
            throw new LogicException("error.refer.messageBoard");
        }
    }

    @Override
    public int deleteListenerOrder() {
        // 留言外键引用留言类型，须先于留言类型(100)删除
        return 200;
    }
}