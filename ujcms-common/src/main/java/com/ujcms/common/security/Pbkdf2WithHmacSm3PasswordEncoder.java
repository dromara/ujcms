/*
 * Copyright 2002-2020 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
/*
 * Modified for UJCMS by 南昌蓝智科技有限公司 (https://www.ujcms.com). Derived from Spring Security 5.7.11:
 * org.springframework.security.crypto.password.Pbkdf2PasswordEncoder.
 * First modified before 2026-04-19, the start of this repository's history; later changes are in the VCS log.
 */

package com.ujcms.common.security;

import org.jspecify.annotations.Nullable;
import org.springframework.security.crypto.codec.Utf8;
import org.springframework.security.crypto.keygen.BytesKeyGenerator;
import org.springframework.security.crypto.keygen.KeyGenerators;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.util.EncodingUtils;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;

/**
 * PBKDF2-HMAC-SM3 口令散列。
 * <p>
 * 存储值自己写明参数：{@code <迭代次数>$<盐的 Base64>$<散列值的 Base64>}，如
 * {@code 100000$q83vEjRWeJCrze8SNFZ4kA$…}。迭代次数由配置决定（{@code ujcms.password-iterations}），
 * 以后调高时，已有的存储值照它自己写明的次数核对，{@link #upgradeEncoding} 答复“该换了”，由登录流程趁手里有明文
 * 按新的次数重新保存——口令不变，用户无感。
 * <p>
 * 早先的版本固定迭代 8192 次、盐 8 字节，存储值是盐与散列值拼在一起的 Base64（没有 {@code $}）。这样的值照旧能核对，
 * 同样在下一次登录成功时换成新的格式。
 * <p>
 * 核对一个迭代次数低于当前配置的存储值时，把差的次数补算一遍再答复：登录接口对不存在的用户名也核对一次（对一个按当前
 * 配置算出的假值），不补的话，“旧值的账号答得快、不存在的用户名答得慢”，耗时就把用户名存不存在透露出去了。
 *
 * @author PONY
 */
public class Pbkdf2WithHmacSm3PasswordEncoder implements PasswordEncoder {
    public static final String ALGORITHM = "PBKDF2WithHmacSM3";
    /**
     * 默认的迭代次数。在常见的云服务器上核对一次约 0.1 秒
     */
    public static final int DEFAULT_ITERATIONS = 100_000;
    /**
     * 迭代次数的下限：早先版本固定使用的次数，不能配得比它还低
     */
    public static final int MIN_ITERATIONS = 8192;
    /**
     * 迭代次数的上限。存储值里写明的次数超过它的不予核对，免得一个被改坏的值占住处理器
     */
    public static final int MAX_ITERATIONS = 10_000_000;

    private static final int SALT_LENGTH = 16;
    private static final int HASH_BITS = 256;
    /**
     * 散列值最长多少字节（SM3 的输出是 32 字节）
     */
    private static final int MAX_HASH_LENGTH = 64;
    private static final int LEGACY_SALT_LENGTH = 8;
    private static final int LEGACY_ITERATIONS = MIN_ITERATIONS;
    private static final char SEPARATOR = '$';

    private final BytesKeyGenerator saltGenerator = KeyGenerators.secureRandom(SALT_LENGTH);
    private final byte[] secret;
    private final int iterations;

    public Pbkdf2WithHmacSm3PasswordEncoder() {
        this("");
    }

    public Pbkdf2WithHmacSm3PasswordEncoder(CharSequence secret) {
        this(secret, DEFAULT_ITERATIONS);
    }

    /**
     * @param secret     胡椒值：接在盐的后面一起参与运算，不保存在存储值里
     * @param iterations 新存储值的迭代次数，{@link #MIN_ITERATIONS} 到 {@link #MAX_ITERATIONS}
     */
    public Pbkdf2WithHmacSm3PasswordEncoder(CharSequence secret, int iterations) {
        if (iterations < MIN_ITERATIONS || iterations > MAX_ITERATIONS) {
            throw new IllegalArgumentException("PBKDF2 iterations must be between " + MIN_ITERATIONS + " and "
                    + MAX_ITERATIONS + ": " + iterations);
        }
        this.secret = Utf8.encode(secret);
        this.iterations = iterations;
    }

    @Override
    public String encode(CharSequence rawPassword) {
        byte[] salt = this.saltGenerator.generateKey();
        byte[] hash = derive(rawPassword, salt, this.iterations, HASH_BITS);
        Base64.Encoder base64 = Base64.getEncoder().withoutPadding();
        return this.iterations + String.valueOf(SEPARATOR) + base64.encodeToString(salt) + SEPARATOR
                + base64.encodeToString(hash);
    }

    /**
     * 存储值为空或无法解析（如没有本地口令的账号存的哨兵值 {@code "0"}）时不匹配，而不是抛出异常：
     * 否则登录、改密对这类账号答复 500，并暴露出账号没有本地口令
     */
    @Override
    public boolean matches(CharSequence rawPassword, @Nullable String encodedPassword) {
        Stored stored = parse(encodedPassword);
        if (stored == null) {
            return false;
        }
        byte[] actual = derive(rawPassword, stored.salt, stored.iterations, stored.hash.length * Byte.SIZE);
        boolean matched = MessageDigest.isEqual(stored.hash, actual);
        // 存储值的迭代次数低于当前配置（升级之前、调高次数之前存下的）：把差的次数补上，耗时与当前配置的值相同
        if (stored.iterations < this.iterations) {
            derive(rawPassword, stored.salt, this.iterations - stored.iterations, HASH_BITS);
        }
        return matched;
    }

    /**
     * 存储值是否该按当前的参数重新保存：迭代次数低于当前配置，或盐比现在的短（早先版本的格式）。
     * 无法解析的值（空值、哨兵值）答复否：没有口令可言
     */
    @Override
    public boolean upgradeEncoding(@Nullable String encodedPassword) {
        Stored stored = parse(encodedPassword);
        return stored != null && (stored.iterations < this.iterations || stored.salt.length < SALT_LENGTH);
    }

    /**
     * 解析存储值。格式不对时返回 {@code null}
     */
    @Nullable
    private static Stored parse(@Nullable String encoded) {
        if (encoded == null) {
            return null;
        }
        try {
            int first = encoded.indexOf(SEPARATOR);
            if (first < 0) {
                // 早先版本的格式：盐（8 字节）与散列值拼在一起做 Base64，迭代 8192 次
                byte[] bytes = Base64.getDecoder().decode(encoded);
                if (bytes.length <= LEGACY_SALT_LENGTH || bytes.length > LEGACY_SALT_LENGTH + MAX_HASH_LENGTH) {
                    return null;
                }
                return new Stored(LEGACY_ITERATIONS, Arrays.copyOfRange(bytes, 0, LEGACY_SALT_LENGTH),
                        Arrays.copyOfRange(bytes, LEGACY_SALT_LENGTH, bytes.length));
            }
            int second = encoded.indexOf(SEPARATOR, first + 1);
            if (second < 0 || encoded.indexOf(SEPARATOR, second + 1) >= 0) {
                return null;
            }
            int iterations = Integer.parseInt(encoded.substring(0, first));
            byte[] salt = Base64.getDecoder().decode(encoded.substring(first + 1, second));
            byte[] hash = Base64.getDecoder().decode(encoded.substring(second + 1));
            if (iterations < 1 || iterations > MAX_ITERATIONS || salt.length == 0
                    || hash.length == 0 || hash.length > MAX_HASH_LENGTH) {
                return null;
            }
            return new Stored(iterations, salt, hash);
        } catch (IllegalArgumentException e) {
            // Base64 不合法、迭代次数不是数字
            return null;
        }
    }

    private byte[] derive(CharSequence rawPassword, byte[] salt, int iterations, int bits) {
        try {
            PBEKeySpec spec = new PBEKeySpec(rawPassword.toString().toCharArray(),
                    EncodingUtils.concatenate(salt, this.secret), iterations, bits);
            SecretKeyFactory skf = SecretKeyFactory.getInstance(ALGORITHM, Secures.PROVIDER);
            return skf.generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Could not create hash", ex);
        }
    }

    /**
     * 存储值里的参数和散列值
     */
    private record Stored(int iterations, byte[] salt, byte[] hash) {
    }
}
