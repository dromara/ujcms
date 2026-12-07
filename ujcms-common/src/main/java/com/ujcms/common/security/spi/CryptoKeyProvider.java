package com.ujcms.common.security.spi;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 密钥与密码运算 SPI（密评 密码产品 / 密钥管理接缝）。
 * <p>
 * 默认实现 {@code LocalCryptoKeyProvider}（cms 模块）使用 BouncyCastle 软算法 + 内置的
 * {@code ujcms.data-secret-key} 派生密钥，行为与现有逻辑一致。后续若客户提供 SDF（GM/T 0018）
 * 密码机或 KMS，可新增实现替换，无需改动调用点（Phase 5）。本接缝于 Phase 2 引入，当前仅暴露
 * 审计日志签名所需的 HMAC-SM3；SM4 加解密等运算待密码机适配落地时再扩展。
 *
 * @author PONY
 */
public interface CryptoKeyProvider {
    /**
     * 计算带领域隔离的 HMAC-SM3，返回 64 个十六进制字符。
     * <p>
     * 密钥按领域派生（{@code key = SM3(dataSecretKey + ":" + domain)}），不同用途互不重叠；
     * 与 {@code data-secret-key} 同源同生命周期。签名一律用当前密钥；更换密钥之前签的，由 {@link #verifyHmacSm3Hex} 校验。
     *
     * @param domain 用途领域（如 {@code "audit"}）
     * @param data   待签名数据（已规范化的规范串）
     * @return HMAC-SM3 十六进制串（64 字符）
     */
    String hmacSm3Hex(String domain, String data);

    /**
     * 校验带领域隔离的 HMAC-SM3。更换过密钥的实现要同时接受用旧密钥算出的值：已有的签名不重签
     * （重签会把更换密钥之前被改过的数据洗成合法的），所以校验端必须认得旧密钥。
     *
     * @param domain    用途领域（如 {@code "audit"}）
     * @param data      待校验数据（已规范化的规范串）
     * @param signature 已保存的签名（64 个十六进制字符）
     * @return 签名与数据相符时为 {@code true}
     */
    default boolean verifyHmacSm3Hex(String domain, String data, String signature) {
        return MessageDigest.isEqual(hmacSm3Hex(domain, data).getBytes(StandardCharsets.UTF_8),
                signature.getBytes(StandardCharsets.UTF_8));
    }
}
