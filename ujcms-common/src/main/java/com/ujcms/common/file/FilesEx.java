package com.ujcms.common.file;

import com.ujcms.common.ip.IpAddresses;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.text.DecimalFormat;
import java.util.Optional;

import org.apache.commons.io.FileUtils;
import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.jspecify.annotations.Nullable;

import jakarta.servlet.http.HttpServletResponse;

/**
 * 文件工具类
 *
 * @author PONY
 */
public class FilesEx {
    public static final String SLASH = "/";
    /**
     * 双点 .. 代表上级文件夹
     */
    public static final String DOUBLE_DOT = "..";

    private static final long KB = 1024;
    private static final int THRESHOLD_10 = 10;
    private static final int THRESHOLD_100 = 100;
    private static final int THRESHOLD_900 = 900;
    private static final String HTTP = "http";
    private static final String HTTPS = "https";
    private static final int HTTP_PORT = 80;
    private static final int HTTPS_PORT = 443;

    /**
     * 抓取远程文件的连接超时（毫秒）
     */
    public static final int FETCH_CONNECT_TIMEOUT_MILLIS = 5_000;
    /**
     * 抓取远程文件的读取超时（毫秒）：两次收到数据之间最长等待的时间
     */
    public static final int FETCH_READ_TIMEOUT_MILLIS = 15_000;
    /**
     * 抓取远程文件的总时长上限（毫秒）：对方一点一点地发送数据时，读取超时管不住，靠它结束
     */
    public static final long FETCH_TOTAL_TIMEOUT_MILLIS = 60_000;
    /**
     * 抓取远程文件默认的大小上限（字节）：20 MB。调用方没有给出上限（0 或负数）时使用
     */
    public static final long FETCH_MAX_BYTES = 20L * 1024 * 1024;

    /**
     * 正规化 文件名。并且去除可以返回上级的 `..` 字符。
     */
    public static String normalize(String filename) {
        return Optional.ofNullable(FilenameUtils.normalize(Strings.CS.remove(filename, DOUBLE_DOT), true)).orElse("");
    }

    private static String withSlash(String filename) {
        filename = Strings.CS.replace(filename, "\\", "/");
        if (!filename.startsWith(SLASH)) {
            filename = SLASH + filename;
        }
        if (!filename.endsWith(SLASH)) {
            filename = filename + SLASH;
        }
        return filename;
    }

    public static boolean containsDir(String filename, String... dirs) {
        if (StringUtils.isBlank(filename)) {
            return false;
        }
        filename = withSlash(filename);
        for (String dir : dirs) {
            dir = withSlash(dir);
            if (Strings.CI.contains(filename, dir)) {
                return true;
            }
        }
        return false;
    }

    public static String getSize(@Nullable Long length) {
        if (length == null) {
            return "0 KB";
        }
        if (length <= KB) {
            return "1 KB";
        }
        long lengthKb = length / KB;
        // 小于900是为了避免出现999KB 和 0.98M 哪个大的问题
        if (lengthKb < THRESHOLD_900) {
            return lengthKb + " KB";
        }
        DecimalFormat format0 = new DecimalFormat("0");
        DecimalFormat format1 = new DecimalFormat("0.#");
        DecimalFormat format2 = new DecimalFormat("0.##");
        BigDecimal lengthMb = new BigDecimal(length).divide(new BigDecimal(KB * KB), 2, RoundingMode.HALF_DOWN);
        if (lengthMb.compareTo(new BigDecimal(THRESHOLD_10)) < 0) {
            return format2.format(lengthMb) + " MB";
        } else if (lengthMb.compareTo(new BigDecimal(THRESHOLD_100)) < 0) {
            return format1.format(lengthMb) + " MB";
        } else if (lengthMb.compareTo(new BigDecimal(THRESHOLD_900)) < 0) {
            return format0.format(lengthMb) + " MB";
        }
        BigDecimal lengthGb = new BigDecimal(length).divide(new BigDecimal(KB * KB * KB), 2, RoundingMode.HALF_DOWN);
        if (lengthGb.compareTo(new BigDecimal(THRESHOLD_10)) < 0) {
            return format2.format(lengthGb) + " GB";
        } else if (lengthGb.compareTo(new BigDecimal(THRESHOLD_100)) < 0) {
            return format1.format(lengthGb) + " GB";
        } else if (lengthGb.compareTo(new BigDecimal(THRESHOLD_900)) < 0) {
            return format0.format(lengthGb) + " GB";
        }
        BigDecimal lengthTb = new BigDecimal(length).divide(new BigDecimal(KB * KB * KB * KB), 2, RoundingMode.HALF_DOWN);
        if (lengthTb.compareTo(new BigDecimal(THRESHOLD_10)) < 0) {
            return format2.format(lengthTb) + " TB";
        } else if (lengthTb.compareTo(new BigDecimal(THRESHOLD_100)) < 0) {
            return format1.format(lengthTb) + " TB";
        } else {
            return format0.format(lengthTb) + " TB";
        }
    }

    /**
     * 为避免覆盖已有文件，返回一个尚不存在的文件：{@code file} 不存在时原样返回，否则在主文件名后依次追加
     * {@code (1)}、{@code (2)}……（扩展名不变），直到找到未被占用的名称。
     *
     * @param file 期望使用的文件
     * @return 当前不存在的文件
     */
    public static File getUniqueFile(final File file) {
        if (!file.exists()) {
            return file;
        }
        File dir = file.getAbsoluteFile().getParentFile();
        String name = file.getName();
        String ext = FilenameUtils.getExtension(name);
        String stem = FilenameUtils.getBaseName(name);
        // 空白扩展名（如 "a. "）视同没有扩展名，不追加
        String tail = StringUtils.isBlank(ext) ? "" : "." + ext;
        for (int index = 1; ; index += 1) {
            File candidate = new File(dir, stem + "(" + index + ")" + tail);
            if (!candidate.exists()) {
                return candidate;
            }
        }
    }

    /**
     * 还可以参考 {@link FileUtils#copyURLToFile(URL, File)} {@link FileUtils#copyURLToFile(URL, File, int, int)}
     *
     * @param url         要获取的URL地址
     * @param contentType url 响应的 Content Type 需包含该字符串。为 null 则不限制。
     * @return 通过 url 获取的文件
     * @throws IOException IO 异常
     */
    @Nullable
    public static File getFileFromUrl(URL url, String contentType) throws IOException {
        File temp = Files.createTempFile(null, null).toFile();
        boolean fetched = false;
        try {
            fetched = getFileFromUrl(url, temp, contentType);
        } finally {
            // 未下载（地址不允许、响应非 200 或类型不符）或中途出错（超时、超过大小上限）：删除临时文件，
            // 返回 null 或抛出异常，不留下 0 字节或残缺的文件
            if (!fetched) {
                FileUtils.deleteQuietly(temp);
            }
        }
        return fetched ? temp : null;
    }

    /**
     * 远程地址是否允许抓取：仅 http/https；仅默认、80、443 端口；主机不得指向内网/保留地址（防止服务端请求伪造，
     * 解析域名全部地址、任一命中即拒绝，IPv4 与 IPv6 内网段均覆盖）。无法解析的主机名视为不允许。
     * <p>
     * 这里的内网判定是提前给出明确结果用的；建立连接时 {@link RemoteFetch} 还会对实际连接的地址再判定一次，
     * 两次解析之间结果变化（DNS rebinding）由后者把关。
     */
    public static boolean isAllowedUrl(URL url) {
        String protocol = url.getProtocol();
        if (!HTTP.equals(protocol) && !HTTPS.equals(protocol)) {
            return false;
        }
        int port = url.getPort();
        if (port != -1 && port != HTTP_PORT && port != HTTPS_PORT) {
            return false;
        }
        try {
            return !IpAddresses.isInternalHost(url.getHost());
        } catch (UnknownHostException e) {
            return false;
        }
    }

    /**
     * 还可以参考 {@link FileUtils#copyURLToFile(URL, File)} {@link FileUtils#copyURLToFile(URL, File, int, int)}
     *
     * @param url         要获取的URL地址
     * @param file        要保存的文件
     * @param contentType url 响应的 Content Type 需包含该字符串。为 null 则不限制。
     * @return 是否已下载并写入文件；地址不允许（见 {@link #isAllowedUrl}，连接时解析出内网地址也算）、响应非 200
     * 或 Content Type 不符时返回 {@code false}
     * @throws IOException IO 异常；超时抛 {@link java.net.SocketTimeoutException}，超过 {@link #FETCH_MAX_BYTES}
     *                     或总时长上限抛 {@link FetchLimitException}，此时文件里可能已有部分内容
     */
    public static boolean getFileFromUrl(URL url, File file, @Nullable String contentType) throws IOException {
        if (!isAllowedUrl(url)) {
            return false;
        }
        try (RemoteFetch remote = RemoteFetch.open(url)) {
            if (remote.getStatus() != HttpServletResponse.SC_OK) {
                return false;
            }
            // ContentType 需包含自定字符串
            String responseType = remote.getContentType();
            if (StringUtils.isNotBlank(contentType) && (responseType == null || !responseType.contains(contentType))) {
                return false;
            }
            remote.copyTo(file, FETCH_MAX_BYTES);
            return true;
        } catch (RemoteFetch.InternalAddressException e) {
            // 检查之后域名改为解析到内网地址：与检查时就不允许一样对待
            return false;
        }
    }

    /**
     * 抓取远程文件超过了大小上限或总时长上限
     */
    public static class FetchLimitException extends IOException {
        private static final long serialVersionUID = 1L;

        /**
         * 超过的是哪一项上限
         */
        public enum Reason {
            /**
             * 大小上限，{@link #getLimit()} 的单位为字节
             */
            SIZE,
            /**
             * 总时长上限，{@link #getLimit()} 的单位为毫秒
             */
            TIME
        }

        private final Reason reason;
        private final long limit;

        public FetchLimitException(Reason reason, long limit) {
            super(reason == Reason.SIZE
                    ? "Remote file exceeds the size limit of " + limit + " bytes"
                    : "Remote file took longer than " + limit + " ms to download");
            this.reason = reason;
            this.limit = limit;
        }

        public Reason getReason() {
            return reason;
        }

        public long getLimit() {
            return limit;
        }
    }

    /**
     * 工具类不能实例化
     */
    private FilesEx() {
    }
}
