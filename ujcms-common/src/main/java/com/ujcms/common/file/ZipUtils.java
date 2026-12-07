package com.ujcms.common.file;

import static com.ujcms.common.file.FilesEx.SLASH;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.commons.compress.archivers.ArchiveEntry;
import org.apache.commons.compress.archivers.ArchiveInputStream;
import org.apache.commons.compress.archivers.ArchiveStreamFactory;
import org.apache.commons.io.FileUtils;
import org.apache.commons.io.FilenameUtils;
import org.apache.commons.io.IOUtils;
import org.apache.commons.lang3.Strings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.jspecify.annotations.Nullable;

import com.ujcms.common.web.UrlBuilder;

/**
 * Zip工具类
 *
 * @author PONY
 */
public class ZipUtils {
    private static final Logger logger = LoggerFactory.getLogger(ZipUtils.class);
    /**
     * 支持解压的文件类型后缀
     */
    private static final String[] DECOMPRESS_EXTENSION = { "zip", "7z" };

    // ZIP bomb protection constants
    /**
     * Maximum number of entries in an archive
     */
    private static final int MAX_ENTRIES = 100_000;

    /**
     * Maximum size of a single file in bytes (2GB)
     */
    private static final long MAX_FILE_SIZE = 2L * 1024 * 1024 * 1024;

    /**
     * Maximum total uncompressed size in bytes (10GB)
     */
    private static final long MAX_TOTAL_SIZE = 10L * 1024 * 1024 * 1024;

    /**
     * Maximum compression ratio (uncompressed/compressed) to detect suspicious
     * files
     */
    private static final double MAX_COMPRESSION_RATIO = 1000.0;

    /**
     * Maximum length of an entry name
     */
    private static final int MAX_NAME_LENGTH = 255;

    /**
     * 通过后缀判断是否支持解压
     *
     * @param filename 文件名
     * @return 是否支持解压
     */
    public static boolean decompressSupport(@Nullable String filename) {
        // 扩展名不区分大小写（SITE.ZIP、X.7Z），且须完全相等（x.gzip 不算 zip）
        return Strings.CI.equalsAny(FilenameUtils.getExtension(filename), DECOMPRESS_EXTENSION);
    }

    /**
     * 获取ZIP炸弹保护配置信息
     *
     * @return 保护配置信息
     */
    public static String getSecurityInfo() {
        return String.format(
                "ZIP Bomb Protection: Max entries=%d, Max file size=%d MB, Max total size=%d MB, Max compression ratio=%.1f",
                MAX_ENTRIES, MAX_FILE_SIZE / (1024 * 1024), MAX_TOTAL_SIZE / (1024 * 1024), MAX_COMPRESSION_RATIO);
    }

    /**
     * 压缩Zip文件
     *
     * @param dir     待压缩的文件夹
     * @param names   待压缩的文件名
     * @param out     压缩文件的输出流
     * @param handler 压缩处理对象
     */
    public static void zip(String dir, String[] names, OutputStream out, ZipHandler handler) {
        try (ZipOutputStream zipOut = new ZipOutputStream(new BufferedOutputStream(out))) {
            for (String name : names) {
                addToZip(dir, name, zipOut, "", handler);
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 压缩Zip文件。递归方法。
     *
     * @param dir     待压缩的文件夹
     * @param name    待压缩的文件名
     * @param zipOut  压缩文件的输出流
     * @param path    zip内的路径
     * @param handler 压缩处理对象
     */
    private static void addToZip(String dir, String name, ZipOutputStream zipOut, String path, ZipHandler handler)
            throws IOException {
        String filename = UrlBuilder.of(dir).appendPath(name).toString();
        String entryName = UrlBuilder.of(path).appendPath(name).toString();
        if (handler.isDir(filename)) {
            if (!entryName.endsWith(SLASH)) {
                entryName += SLASH;
            }
            handler.addDirEntry(entryName, zipOut);
            for (String childName : handler.listChildren(filename)) {
                addToZip(filename, FilenameUtils.getName(childName), zipOut, entryName, handler);
            }
            return;
        }
        handler.addEntry(filename, entryName, zipOut);
    }

    public static void zipFile(String source, String compressed) {
        File file = new File(source);
        if (!file.exists()) {
            return;
        }
        try (ZipOutputStream zipOut = new ZipOutputStream(new FileOutputStream(compressed));
                FileInputStream fileIn = new FileInputStream(source)) {
            ZipEntry zipEntry = new ZipEntry(file.getName());
            zipOut.putNextEntry(zipEntry);
            IOUtils.copyLarge(fileIn, zipOut);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static void unzipFile(String compressed) {
        File file = new File(compressed);
        if (!file.exists()) {
            return;
        }
        String dest = file.getParent();
        try (FileInputStream zipIn = new FileInputStream(file)) {
            decompress(zipIn, new FileStore(dest), new MakeDir(dest));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 解压文件。支持多种压缩文件格式(7z, ar, arj, cpio, dump, tar, zip)，且自动识别压缩文件编码。
     * 包含ZIP炸弹保护机制。
     *
     * @param in                压缩文件输入流
     * @param store             保存文件的方法
     * @param mkdir             创建文件夹的方法
     * @param ignoredExtensions 需要忽略的扩展名
     */
    public static void decompress(InputStream in, BiConsumer<String, InputStream> store,
            Consumer<String> mkdir, String... ignoredExtensions) {
        decompress(in, store, mkdir, Limits.UNTRUSTED, ignoredExtensions);
    }

    /**
     * 解压文件，按给定的限制检查条目，见 {@link Limits}。
     * <p>
     * 大小的限制按<b>实际读出</b>的字节数执行：交给 {@code store} 的输入流一边读一边计数，单个文件或累计超过限制时抛出
     * {@link SecurityException}。条目头里声明的大小只用来提前拒绝——它可以不写（数据描述符，大小为 -1），也可以写假的。
     *
     * @param in                压缩文件输入流
     * @param store             保存文件的方法。输入流只在这次调用期间有效，不要关闭它
     * @param mkdir             创建文件夹的方法
     * @param limits            条目数量、名称、大小的限制
     * @param ignoredExtensions 需要忽略的扩展名
     */
    public static void decompress(InputStream in, BiConsumer<String, InputStream> store,
            Consumer<String> mkdir, Limits limits, String... ignoredExtensions) {
        try (BufferedInputStream bufferedIn = new BufferedInputStream(in);
                ArchiveInputStream<?> archiveIn = new ArchiveStreamFactory().createArchiveInputStream(bufferedIn)) {

            DecompressionContext context = new DecompressionContext();
            ArchiveEntry entry;
            
            while ((entry = archiveIn.getNextEntry()) != null) {
                context.incrementEntryCount();
                validateEntryCount(context.getEntryCount(), limits);
                
                if (shouldSkipEntry(entry, archiveIn, ignoredExtensions)) {
                    continue;
                }
                
                validateEntryName(entry.getName(), limits);
                validateFileEntry(entry, context, limits);
                processEntry(entry, archiveIn, store, mkdir, context, limits);
            }

            logger.debug("Archive extraction completed safely. Entries: {}, Total size: {} bytes",
                    context.getEntryCount(), context.getTotalUncompressedSize());

        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 解压缩上下文，用于跟踪解压缩过程中的状态
     */
    private static class DecompressionContext {
        private int entryCount = 0;
        private long totalUncompressedSize = 0;

        public void incrementEntryCount() {
            entryCount++;
        }

        public int getEntryCount() {
            return entryCount;
        }

        public void addToTotalSize(long size) {
            totalUncompressedSize += size;
        }

        public long getTotalUncompressedSize() {
            return totalUncompressedSize;
        }
    }

    /**
     * 验证条目数量是否超过限制
     */
    private static void validateEntryCount(int entryCount, Limits limits) {
        if (entryCount > limits.maxEntries()) {
            throw new SecurityException("Archive contains too many entries: " + entryCount +
                    " (maximum allowed: " + limits.maxEntries() + ")");
        }
    }

    /**
     * 判断是否应该跳过当前条目
     */
    private static boolean shouldSkipEntry(ArchiveEntry entry, ArchiveInputStream<?> archiveIn, String... ignoredExtensions) {
        if (!archiveIn.canReadEntryData(entry)) {
            return true;
        }
        
        if (ignoredExtensions.length > 0) {
            String extension = FilenameUtils.getExtension(entry.getName());
            // 与单个文件上传一致，扩展名不区分大小写：shell.JSP、x.PhP 同样跳过
            return Strings.CI.equalsAny(extension, ignoredExtensions);
        }
        
        return false;
    }

    /**
     * 验证条目名称的安全性
     */
    private static void validateEntryName(String entryName, Limits limits) {
        if (entryName.contains("../") || entryName.contains("..\\")) {
            throw new IllegalArgumentException("Entry name contains illegal characters: " + entryName);
        }
        if (entryName.length() > limits.maxNameLength()) {
            throw new IllegalArgumentException("Entry name is too long: " + entryName.length());
        }
    }

    /**
     * 验证文件条目的安全性（ZIP炸弹保护）
     */
    private static void validateFileEntry(ArchiveEntry entry, DecompressionContext context, Limits limits) {
        if (entry.isDirectory()) {
            return;
        }

        long entrySize = entry.getSize();
        validateFileSize(entry, entrySize, limits);
        validateCompressionRatio(entry, entrySize, limits);
        validateTotalSize(entrySize, context, limits);
    }

    /**
     * 验证单个文件大小
     */
    private static void validateFileSize(ArchiveEntry entry, long entrySize, Limits limits) {
        // Skip validation if size is unknown (-1)
        if (entrySize == -1) {
            return;
        }
        
        if (entrySize > limits.maxFileSize()) {
            throw new SecurityException("File too large: " + entry.getName() +
                    " (size: " + entrySize + " bytes, maximum allowed: " + limits.maxFileSize() + " bytes)");
        }
    }

    /**
     * 验证压缩比率
     */
    private static void validateCompressionRatio(ArchiveEntry entry, long entrySize, Limits limits) {
        if (entrySize <= 0) {
            return;
        }

        try {
            long compressedSize = getCompressedSize(entry);
            if (compressedSize > 0) {
                double compressionRatio = (double) entrySize / compressedSize;
                if (compressionRatio > limits.maxCompressionRatio()) {
                    throw new SecurityException(
                            "Suspicious compression ratio detected for file: " + entry.getName() +
                                    " (ratio: " + String.format("%.2f", compressionRatio) +
                                    ", maximum allowed: " + limits.maxCompressionRatio() + ")");
                }
            }
        } catch (Exception e) {
            logger.debug("Could not determine compression ratio for entry: {}", entry.getName());
        }
    }

    /**
     * 获取压缩后的大小
     */
    private static long getCompressedSize(ArchiveEntry entry) {
        if (entry instanceof java.util.zip.ZipEntry zipEntry) {
            return zipEntry.getCompressedSize();
        }
        return -1;
    }

    /**
     * 按条目头里声明的大小提前验证总解压大小。累计值不在这里增加：实际读出多少字节由 {@link EntryStream} 计数
     */
    private static void validateTotalSize(long entrySize, DecompressionContext context, Limits limits) {
        if (entrySize > 0 && entrySize > limits.maxTotalSize() - context.getTotalUncompressedSize()) {
            throw new SecurityException("Total uncompressed size too large: "
                    + (context.getTotalUncompressedSize() + entrySize)
                    + " bytes (maximum allowed: " + limits.maxTotalSize() + " bytes)");
        }
    }

    /**
     * 只检查、不解出：按给定的限制检查每个条目，并读完全部数据（截断、损坏的压缩包在这一步报错）。
     * 恢复备份时先调用，检查通过后才清空目标目录，避免压缩包有问题时目录已被清空。
     *
     * @param in     压缩文件输入流
     * @param limits 条目数量、名称、大小的限制
     * @throws IllegalStateException    读取失败（截断、损坏）
     * @throws IllegalArgumentException 条目名称不合规
     * @throws SecurityException        超出限制
     */
    public static void validate(InputStream in, Limits limits) {
        decompress(in, (entryName, archiveIn) -> {
            try {
                IOUtils.consume(archiveIn);
            } catch (IOException e) {
                throw new IllegalStateException("Cannot read entry: " + entryName, e);
            }
        }, entryName -> {
        }, limits);
    }

    /**
     * 解压时的限制。
     *
     * @param maxEntries          最多条目数（含目录）
     * @param maxNameLength       条目名称的最大长度
     * @param maxFileSize         单个文件的最大长度（字节）
     * @param maxTotalSize        解压后的总长度（字节）
     * @param maxCompressionRatio 最大压缩比
     */
    public record Limits(int maxEntries, int maxNameLength, long maxFileSize, long maxTotalSize,
                         double maxCompressionRatio) {
        /**
         * 外来的压缩包（上传的主题、文件管理里解压的包等）：带 ZIP 炸弹保护
         */
        public static final Limits UNTRUSTED = new Limits(MAX_ENTRIES, MAX_NAME_LENGTH, MAX_FILE_SIZE, MAX_TOTAL_SIZE,
                MAX_COMPRESSION_RATIO);
        /**
         * 程序自己生成、放在服务器备份目录里的备份包：只检查条目名称不能越出目标目录。大站点的上传文件备份可能有几十万个条目、
         * 单个视频超过 2GB、总量超过 10GB，模板目录里的 node_modules 路径也可能超过 255 个字符，套用外来压缩包的限制就无法恢复
         */
        public static final Limits TRUSTED = new Limits(Integer.MAX_VALUE, Integer.MAX_VALUE, Long.MAX_VALUE,
                Long.MAX_VALUE, Double.MAX_VALUE);
    }

    /**
     * 处理条目（目录或文件）
     */
    private static void processEntry(ArchiveEntry entry, ArchiveInputStream<?> archiveIn,
            BiConsumer<String, InputStream> store, Consumer<String> mkdir,
            DecompressionContext context, Limits limits) {
        if (entry.isDirectory()) {
            mkdir.accept(entry.getName());
        } else {
            store.accept(entry.getName(), new EntryStream(archiveIn, entry.getName(), context, limits));
        }
    }

    /**
     * 一个条目的数据流：按实际读出的字节数执行单个文件和累计大小的限制。关闭它不会关闭压缩包的输入流
     */
    private static final class EntryStream extends FilterInputStream {
        private final String entryName;
        private final DecompressionContext context;
        private final Limits limits;
        private long entryBytes = 0;

        EntryStream(InputStream in, String entryName, DecompressionContext context, Limits limits) {
            super(in);
            this.entryName = entryName;
            this.context = context;
            this.limits = limits;
        }

        private void count(long n) {
            if (n <= 0) {
                return;
            }
            entryBytes += n;
            if (entryBytes > limits.maxFileSize()) {
                throw new SecurityException("File too large: " + entryName
                        + " (maximum allowed: " + limits.maxFileSize() + " bytes)");
            }
            context.addToTotalSize(n);
            if (context.getTotalUncompressedSize() > limits.maxTotalSize()) {
                throw new SecurityException("Total uncompressed size too large"
                        + " (maximum allowed: " + limits.maxTotalSize() + " bytes)");
            }
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) {
                count(1);
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            count(n);
            return n;
        }

        @Override
        public long skip(long n) throws IOException {
            long skipped = super.skip(n);
            count(skipped);
            return skipped;
        }

        @Override
        public boolean markSupported() {
            return false;
        }

        @Override
        public void close() {
            // 压缩包的输入流由 decompress 关闭：这里关了，后面的条目就读不到了
        }
    }

    /**
     * 列出压缩包里会被解出的条目名称（文件和目录；忽略的扩展名不在其中），不读取数据。条目数量、名称和声明的大小照常检查。
     * 用于解压之前先按目标位置逐个检查条目：检查不过的压缩包一个文件也不解出
     *
     * @param in                压缩文件输入流
     * @param limits            条目数量、名称、大小的限制
     * @param ignoredExtensions 需要忽略的扩展名
     * @return 条目名称，按压缩包里的顺序
     */
    public static List<String> listEntries(InputStream in, Limits limits, String... ignoredExtensions) {
        List<String> names = new ArrayList<>();
        decompress(in, (entryName, entryIn) -> names.add(entryName), names::add, limits, ignoredExtensions);
        return names;
    }

    public static class FileStore implements BiConsumer<String, InputStream> {
        private final String dest;

        public FileStore(String dest) {
            this.dest = dest;
        }

        @Override
        public void accept(String entryName, InputStream archiveIn) {
            File destFile = new File(UrlBuilder.of(dest).appendPath(entryName).toString());
            try {
                FileUtils.copyToFile(archiveIn, destFile);
                if (!destFile.setReadable(true, false)) {
                    logger.info("Failed to setReadable: {}", destFile.getParentFile());
                }
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    public static class MakeDir implements Consumer<String> {
        private final String dest;

        public MakeDir(String dest) {
            this.dest = dest;
        }

        @Override
        public void accept(String entryName) {
            File destDir = new File(UrlBuilder.of(dest).appendPath(entryName).toString());
            if (destDir.mkdirs()) {
                logger.info("Failed to mkdirs: {}", destDir.getAbsolutePath());
            }
        }
    }

    private ZipUtils() {
        throw new IllegalStateException("Utility class");
    }
}
