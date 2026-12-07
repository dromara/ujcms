package com.ujcms.cms.core.security;

/**
 * 登记加密的列解不开：当前的 {@code ujcms.data-secret-key} 和 {@code ujcms.data-secret-key-previous} 里的旧密钥都不是
 * 加密这份数据时用的密钥。单独成类，是为了让调用方能从 MyBatis 包装的异常链里把它认出来，给出不夹带 SQL 的提示
 *
 * @author PONY
 * @see Sm4StringTypeHandler
 */
public class SecretDecryptException extends IllegalStateException {
    @java.io.Serial
    private static final long serialVersionUID = 1L;

    public SecretDecryptException(String message, Throwable cause) {
        super(message, cause);
    }
}
