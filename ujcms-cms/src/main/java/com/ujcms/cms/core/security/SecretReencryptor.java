package com.ujcms.cms.core.security;

/**
 * 其它表里加密列的重新加密。
 * <p>
 * 自己的表里有用 {@link Sm4StringTypeHandler} 加密的列时，实现本接口并注册为 Bean（商业模块的依申请公开、领导信箱就是这样接入的）：更换 {@code ujcms.data-secret-key}
 * 之后的“重新加密”（{@code DataReencryptController}）处理完全局设置、用户、留言三张表，再按 ID 分批依次调用各实现，
 * 把这些列改用当前密钥保存。不实现的话，删除旧密钥之后这些列再也读不出来。
 * <p>
 * 实现的写法与 {@code MessageBoardService#reencryptBatch} 相同：查询 ID 大于 {@code afterId} 的一批行，结果映射上的
 * {@link Sm4StringTypeHandler} 按任一密钥解密，再逐行更新，参数上的 {@link Sm4StringTypeHandler} 用当前密钥加密；
 * 每一批单独提交。
 *
 * @author PONY
 */
public interface SecretReencryptor {
    /**
     * 这类数据的名称，用在中止提示和返回结果里，如“图书联系人”
     */
    String reencryptName();

    /**
     * 重新加密 ID 大于 {@code afterId} 的一批数据（最多 {@code size} 行），并提交这一批。
     *
     * @param afterId 上一批的最大 ID，第一批为 0
     * @param size    每批的最大行数
     * @return 本批的行数和最大 ID；行数为 0 表示已全部处理
     */
    Batch reencryptBatch(long afterId, int size);

    /**
     * 一批的处理结果
     *
     * @param processed 本批重新加密的行数
     * @param lastId    本批的最大 ID，作为下一批的 {@code afterId}
     */
    record Batch(int processed, long lastId) {
    }
}
