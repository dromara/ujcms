package com.ujcms.common.security;

import org.jspecify.annotations.Nullable;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;

/**
 * 动态口令（TOTP，RFC 6238）：验证器 App 按共享密钥和当前时间算出的 6 位数字。
 * <p>
 * 参数固定为各种验证器 App 都支持的那一组：HMAC-SHA1、6 位、30 秒一个时间步。换成别的算法（SHA-256、SM3）或位数，
 * 多数 App 扫了二维码也算不出对的口令——它们忽略二维码里的算法参数。HMAC 的安全性不依赖哈希函数的抗碰撞性，
 * SHA-1 的碰撞问题不影响这里的用法（RFC 6238 至今以它为默认）。
 * <p>
 * 这里只有算法，没有状态：哪个时间步已经用过（防止同一个口令被用两次）由调用方保存，见 {@link #match}。
 *
 * @author PONY
 */
public final class Totp {
    /** 时间步的长度，秒。 */
    public static final int STEP_SECONDS = 30;
    /** 口令的位数。 */
    public static final int DIGITS = 6;
    /** 向前、向后各接受几个时间步：容许手机与服务器的时钟相差半分钟，以及输入口令花掉的时间。 */
    public static final int WINDOW = 1;
    /** 密钥的字节数。160 位，与 HMAC-SHA1 的输出等长（RFC 4226 的建议值）。 */
    private static final int SECRET_BYTES = 20;
    private static final String ALGORITHM = "HmacSHA1";
    private static final String BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final int[] POWERS = {1, 10, 100, 1000, 10000, 100000, 1000000};
    private static final SecureRandom RANDOM = new SecureRandom();

    private Totp() {
    }

    /**
     * 生成一个新的密钥，Base32 编码（32 个字符，没有填充）：这是验证器 App 手工输入时用的写法
     */
    public static String generateSecret() {
        byte[] bytes = new byte[SECRET_BYTES];
        RANDOM.nextBytes(bytes);
        return encodeBase32(bytes);
    }

    /**
     * 时刻所在的时间步
     *
     * @param epochSeconds 自 1970-01-01 起的秒数
     */
    public static long stepAt(long epochSeconds) {
        return Math.floorDiv(epochSeconds, STEP_SECONDS);
    }

    /**
     * 密钥在某个时间步的口令
     *
     * @param secret Base32 编码的密钥
     * @return 6 位数字，不足的在前面补 0
     */
    public static String code(String secret, long step) {
        byte[] hash = hmac(decodeBase32(secret), ByteBuffer.allocate(Long.BYTES).putLong(step).array());
        // 动态截取（RFC 4226 5.3）：最后一个字节的低 4 位指出从哪里取 4 个字节
        int offset = hash[hash.length - 1] & 0x0F;
        int binary = ((hash[offset] & 0x7F) << 24) | ((hash[offset + 1] & 0xFF) << 16)
                | ((hash[offset + 2] & 0xFF) << 8) | (hash[offset + 3] & 0xFF);
        String digits = Integer.toString(binary % POWERS[DIGITS]);
        return "0".repeat(DIGITS - digits.length()) + digits;
    }

    /**
     * 口令对应哪一个时间步。在当前时间步前后各 {@link #WINDOW} 步之内找，只找比 {@code afterStep} 新的：
     * 已经用过的时间步及更早的不再接受，同一个口令不能用第二次（被人从旁看到、截获之后重放）。
     * 找到之后调用方要把返回的时间步保存为新的“已用到”，并且用带条件的更新保存：两个请求同时提交同一个口令时只有一个成功。
     *
     * @param secret       Base32 编码的密钥
     * @param code         提交的口令。前后的空白、中间的空格（App 显示成“123 456”）不计
     * @param epochSeconds 当前时刻
     * @param afterStep    已经用到的时间步；没有用过为 0
     * @return 匹配的时间步；不匹配（包括格式不对、密钥无法解码）返回 {@code null}
     */
    @Nullable
    public static Long match(String secret, @Nullable String code, long epochSeconds, long afterStep) {
        String digits = code == null ? "" : code.replace(" ", "").trim();
        if (digits.length() != DIGITS || !digits.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return null;
        }
        byte[] submitted = digits.getBytes(StandardCharsets.US_ASCII);
        long current = stepAt(epochSeconds);
        Long matched = null;
        try {
            // 每个时间步都比一遍，不在第一个匹配处停下：耗时不透露口令落在哪一步
            for (long step = current - WINDOW; step <= current + WINDOW; step++) {
                boolean equal = MessageDigest.isEqual(submitted, code(secret, step).getBytes(StandardCharsets.US_ASCII));
                if (equal && step > afterStep && matched == null) {
                    matched = step;
                }
            }
        } catch (IllegalArgumentException e) {
            return null;
        }
        return matched;
    }

    /**
     * 验证器 App 扫码用的地址（Key URI Format）。只写密钥、签发者和账号：算法、位数、时间步都是默认值，
     * 写出来反而有 App 因为不认识参数而拒绝
     *
     * @param issuer  签发者，App 里显示在账号前面，通常是网站名称
     * @param account 账号，通常是用户名
     * @param secret  Base32 编码的密钥
     */
    public static String uri(String issuer, String account, String secret) {
        // 标签里的冒号是签发者与账号的分隔符，名称自身的冒号去掉
        String cleanIssuer = issuer.replace(":", " ").trim();
        String label = cleanIssuer.isEmpty() ? encode(account) : encode(cleanIssuer) + ":" + encode(account);
        StringBuilder uri = new StringBuilder("otpauth://totp/").append(label).append("?secret=").append(secret);
        if (!cleanIssuer.isEmpty()) {
            uri.append("&issuer=").append(encode(cleanIssuer));
        }
        return uri.toString();
    }

    private static String encode(String value) {
        // 验证器 App 按 URI 的规则解码，不认表单编码里代表空格的加号
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static byte[] hmac(byte[] key, byte[] message) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(key, ALGORITHM));
            return mac.doFinal(message);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA1 is not available", e);
        }
    }

    static String encodeBase32(byte[] bytes) {
        StringBuilder sb = new StringBuilder((bytes.length * 8 + 4) / 5);
        int buffer = 0;
        int bits = 0;
        for (byte b : bytes) {
            buffer = (buffer << 8) | (b & 0xFF);
            bits += 8;
            while (bits >= 5) {
                sb.append(BASE32.charAt((buffer >> (bits - 5)) & 0x1F));
                bits -= 5;
            }
        }
        if (bits > 0) {
            sb.append(BASE32.charAt((buffer << (5 - bits)) & 0x1F));
        }
        return sb.toString();
    }

    /**
     * @throws IllegalArgumentException 不是 Base32
     */
    static byte[] decodeBase32(String text) {
        String clean = text.replace("=", "").replace(" ", "").toUpperCase(Locale.ROOT);
        if (clean.isEmpty()) {
            throw new IllegalArgumentException("Empty Base32 text");
        }
        byte[] bytes = new byte[clean.length() * 5 / 8];
        int buffer = 0;
        int bits = 0;
        int index = 0;
        for (int i = 0; i < clean.length(); i++) {
            int value = BASE32.indexOf(clean.charAt(i));
            if (value < 0) {
                throw new IllegalArgumentException("Not a Base32 character: " + clean.charAt(i));
            }
            buffer = (buffer << 5) | value;
            bits += 5;
            if (bits >= 8) {
                bytes[index++] = (byte) ((buffer >> (bits - 8)) & 0xFF);
                bits -= 8;
            }
        }
        return bytes;
    }
}
