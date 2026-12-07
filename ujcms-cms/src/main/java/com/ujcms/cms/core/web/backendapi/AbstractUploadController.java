package com.ujcms.cms.core.web.backendapi;

import com.ujcms.cms.core.domain.Attachment;
import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.AttachmentService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.file.FileHandler;
import com.ujcms.common.image.ImageHandler;
import com.ujcms.common.image.Images;
import com.ujcms.common.image.ResizeMode;
import com.ujcms.common.web.PathResolver;
import com.ujcms.common.web.Uploads;
import com.ujcms.common.web.exception.Http400Exception;
import com.ujcms.common.web.exception.LogicException;
import org.apache.commons.io.FileUtils;
import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;

import jakarta.servlet.http.HttpServletRequest;
import javax.imageio.ImageIO;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static com.ujcms.common.file.FilesEx.SLASH;
import static com.ujcms.common.web.Uploads.*;

/**
 * 上传抽象类。包含前后台上传的共用方法。
 *
 * @author PONY
 */
public abstract class AbstractUploadController {
    /**
     * 图片像素上限（宽 × 高）。解码前按文件头的尺寸把关：几 KB 的文件头里可以声称几万 × 几万像素，
     * {@code ImageIO.read} 按声称的尺寸分配内存，一张精心构造的小图就能把堆打爆（解压炸弹）。
     * 1 亿像素约合 10000 × 10000，解码后约 400MB，已远超任何正常的网页配图；超出者在接收后立即 400
     */
    public static final long MAX_IMAGE_PIXELS = 100_000_000L;

    protected final AttachmentService attachmentService;
    protected final ImageHandler imageHandler;
    protected final PathResolver pathResolver;
    protected final Props props;

    protected AbstractUploadController(AttachmentService attachmentService, ImageHandler imageHandler,
                                       PathResolver pathResolver, Props props) {
        this.attachmentService = attachmentService;
        this.imageHandler = imageHandler;
        this.pathResolver = pathResolver;
        this.props = props;
    }

    protected Map<String, Object> doUpload(HttpServletRequest request, long limitByte, String types, String type,
                                           @Nullable ExtraHandle extraHandle) throws IOException {
        MultipartFile multipart = getMultipart(request);
        Site site = Contexts.getCurrentSite();
        User user = Contexts.getCurrentUser();
        // 检查文件大小
        long length = multipart.getSize();
        validateLimit(limitByte, length);
        // 检查文件后缀
        String extension = FilenameUtils.getExtension(multipart.getOriginalFilename());
        if (props.getUploadsExtensionExcludes().contains(StringUtils.lowerCase(extension))) {
            throw new Http400Exception("error.upload.extensionBlacklisted", extension);
        }
        validateType(types, extension);

        FileHandler fileHandler = Contexts.getCurrentSite().getConfig().getUploadStorage().getFileHandler(pathResolver);
        File tempFile = Files.createTempFile(null, "." + extension).toFile();
        String name = Optional.ofNullable(multipart.getOriginalFilename()).orElse("");
        try {
            Map<String, Object> result = new HashMap<>(8);
            multipart.transferTo(tempFile);
            if (IMAGE_TYPE.equalsIgnoreCase(type) || AVATAR_TYPE.equalsIgnoreCase(type)) {
                // 使用图片格式作为后缀。有时候支持透明格式的图片使用了错误的后缀(如png图片使用jpg后缀)，会导致透明部分变成黑色。
                extension = Images.getFormatName(tempFile);
                if (extension == null) {
                    throw new Http400Exception("error.upload.imageFormat");
                }
                // 解码前先按文件头声称的尺寸把关（解压炸弹，见 MAX_IMAGE_PIXELS）：会员上传接口对任何登录用户开放
                Images.Dimension dimension = Images.readDimension(tempFile);
                if (dimension == null) {
                    throw new Http400Exception("error.upload.imageCorrupt");
                }
                if (dimension.pixels() > MAX_IMAGE_PIXELS) {
                    throw new Http400Exception("error.upload.imageTooLarge", String.valueOf(dimension.width()),
                            String.valueOf(dimension.height()), String.valueOf(MAX_IMAGE_PIXELS));
                }
                // 退化图片（签名完好但数据截断/损坏）须在此显式失败为 400：否则后续缩放步骤的解码异常
                // 带 EOFException 因由，被 Spring 的断连客户端静默机制吞成空 200 响应
                // （docs/spec/upload-degenerate-image/plan.md）
                try {
                    if (ImageIO.read(tempFile) == null) {
                        throw new Http400Exception("error.upload.imageCorrupt");
                    }
                } catch (IOException ignored) {
                    throw new Http400Exception("error.upload.imageCorrupt");
                }
                File newFile = new File(FilenameUtils.removeExtension(tempFile.getName()) + "." + extension);
                if (tempFile.renameTo(newFile)) {
                    tempFile = newFile;
                }
            }
            // 获得存储路径和显示路径
            String pathname;
            if (AVATAR_TYPE.equalsIgnoreCase(type)) {
                // 头像按用户归档（裁剪、会员中心保存头像都校验 /avatar/{userId}/ 前缀），文件名与其它上传同一套
                pathname = SLASH + AVATAR_TYPE + SLASH + user.getId() + SLASH + getRandomName(extension);
            } else {
                pathname = site.getBasePath(SLASH + type) + Uploads.getRandomFilename(extension);
            }
            String url = fileHandler.getDisplayPrefix() + pathname;
            // 执行额外的处理
            if (extraHandle != null) {
                String baseName = FilenameUtils.getBaseName(name);
                extraHandle.handle(tempFile, baseName, extension, pathname, fileHandler, site, user.getId(), result);
            }
            fileHandler.store(pathname, tempFile);
            attachmentService.insert(new Attachment(site.getId(), user.getId(), name, pathname, url, length));
            result.put("name", name);
            result.put("url", url);
            result.put("size", length);
            return result;
        } finally {
            if (tempFile.exists()) {
                FileUtils.deleteQuietly(tempFile);
            }
        }
    }

    protected Map<String, Object> doAvatarCrop(Config config, CropParams params) throws IOException {
        params.validate();
        Config.Register register = config.getRegister();
        User user = Contexts.getCurrentUser();
        FileHandler fileHandler = config.getUploadStorage().getFileHandler(pathResolver);
        String src = fileHandler.getName(params.url);
        String prefix = "/" + AVATAR_TYPE + "/" + user.getId() + "/";
        if (src == null || !src.startsWith(prefix)) {
            throw new Http400Exception("invalid avatar url: " + params.url);
        }
        File file = fileHandler.getFile(src);
        if (file == null) {
            throw new Http400Exception("file not found: " + src);
        }
        String extension = FilenameUtils.getExtension(src);
        String name = src.substring(src.lastIndexOf("/") + 1);
        File tempFile = null;
        try {
            // 复制图片
            String filename = prefix + getRandomName(extension);
            String url = fileHandler.getDisplayPrefix() + filename;
            fileHandler.store(filename, file);
            attachmentService.insert(new Attachment(Contexts.getCurrentSiteId(), user.getId(),
                    name, filename, url, file.length()));
            // 图片裁剪。图片任意裁剪，生成新图片。
            String largeFilename = filename + Config.Register.AVATAR_LARGE + extension;
            String largeUrl = fileHandler.getDisplayPrefix() + largeFilename;
            tempFile = Files.createTempFile(null, "." + extension).toFile();
            // 大头像按“大头像尺寸”缩小：控制台传入这个尺寸，前台页面只传裁剪区域，未传时取注册设置
            if (params.getMaxWidth() <= 0 && params.getMaxHeight() <= 0) {
                params.setMaxWidth(register.getLargeAvatarSize());
                params.setMaxHeight(register.getLargeAvatarSize());
            }
            // 裁剪
            crop(fileHandler, file, tempFile, largeFilename, params);
            attachmentService.insert(new Attachment(Contexts.getCurrentSiteId(), user.getId(),
                    name, largeFilename, largeUrl, tempFile.length()));
            // 中头像
            String mediumFilename = filename + Config.Register.AVATAR_MEDIUM + extension;
            String mediumUrl = fileHandler.getDisplayPrefix() + mediumFilename;
            long mediumLength = thumbnail(imageHandler, fileHandler, tempFile, mediumFilename, extension,
                    register.getMediumAvatarSize(), register.getMediumAvatarSize());
            attachmentService.insert(new Attachment(Contexts.getCurrentSiteId(), user.getId(),
                    name, mediumFilename, mediumUrl, mediumLength));
            // 小头像
            String smallFilename = filename + Config.Register.AVATAR_SMALL + extension;
            String smallUrl = fileHandler.getDisplayPrefix() + smallFilename;
            long smallLength = thumbnail(imageHandler, fileHandler, tempFile, smallFilename, extension,
                    register.getSmallAvatarSize(), register.getSmallAvatarSize());
            attachmentService.insert(new Attachment(Contexts.getCurrentSiteId(), user.getId(),
                    name, smallFilename, smallUrl, smallLength));
            Map<String, Object> result = new HashMap<>(4);
            result.put("url", url);
            return result;
        } finally {
            if (file.exists()) {
                FileUtils.deleteQuietly(file);
            }
            if (tempFile != null && tempFile.exists()) {
                FileUtils.deleteQuietly(tempFile);
            }
        }
    }

    protected void crop(FileHandler fileHandler, File file, File tempFile, String pathname, CropParams params)
            throws IOException {
        // 未裁剪成功，则直接拷贝原图
        if (!imageHandler.crop(file.getAbsolutePath(), tempFile.getAbsolutePath(),
                params.x, params.y, params.width, params.height)) {
            FileUtils.copyFile(file, tempFile);
        }
        imageHandler.resize(tempFile.getAbsolutePath(), tempFile.getAbsolutePath(),
                params.maxWidth, params.maxHeight, ResizeMode.normal);
        fileHandler.store(pathname, tempFile);
    }

    public static long thumbnail(ImageHandler imageHandler, FileHandler fileHandler, File file, String filename,
                                 String extension, Integer thumbnailWidth, Integer thumbnailHeight) throws IOException {
        // 缩略图。图集需要缩略图，其他一般不需要。
        if (thumbnailWidth == null || thumbnailHeight == null) {
            return 0;
        }
        File thumbnailFile = Files.createTempFile(null, "." + extension).toFile();
        try {
            if (!imageHandler.resize(file.getAbsolutePath(), thumbnailFile.getAbsolutePath(),
                    thumbnailWidth, thumbnailHeight, ResizeMode.normal)) {
                FileUtils.copyFile(file, thumbnailFile);
            }
            fileHandler.store(filename, thumbnailFile);
            return thumbnailFile.length();
        } finally {
            FileUtils.deleteQuietly(thumbnailFile);
        }
    }

    protected MultipartFile getMultipart(HttpServletRequest request) {
        if (!(request instanceof MultipartHttpServletRequest)) {
            throw new LogicException("MultipartHttpServletRequest is required");
        }
        MultipartHttpServletRequest multiRequest = (MultipartHttpServletRequest) request;
        Map<String, MultipartFile> fileMap = multiRequest.getFileMap();
        // 优先获取名为 file 的部件。视频上传时会附带名为 image 的截图部件，且截图部件位于视频部件之前，不能误取
        MultipartFile file = fileMap.get("file");
        if (file != null) {
            return file;
        }
        return fileMap.entrySet().stream()
                .filter(entry -> !"image".equals(entry.getKey()))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElseThrow(() -> new LogicException("Upload file not found"));
    }

    protected interface ExtraHandle {
        /**
         * 处理文件
         *
         * @param tempFile    上传文件转存的临时文件
         * @param baseName    上传文件的原基础名称（不含扩展名）
         * @param extension   上传文件的扩展名
         * @param pathname    存储文件名
         * @param fileHandler 文件处理对象
         * @param site        站点
         * @param userId      用户ID
         * @param result      返回前台的数据
         * @throws IOException IO异常
         */
        void handle(File tempFile, String baseName, String extension, String pathname, FileHandler fileHandler,
                    Site site, Long userId, Map<String, Object> result) throws IOException;
    }

    public static class CropParams {
        /**
         * 裁剪区域须有宽高。在复制、裁剪图片之前检查：写错了的请求回答 400，也不留下复制出的文件和附件记录
         */
        public void validate() {
            if (width <= 0 || height <= 0) {
                throw new Http400Exception("width and height must be > 0");
            }
        }

        /**
         * 要裁剪的图片地址。裁剪头像时须是当前用户刚上传的头像（上传头像接口返回的 `url`），否则返回 400
         */
        private String url;
        /**
         * 裁剪区域左上角的横坐标，单位像素，按原图尺寸计算；小于 0 时按 0
         */
        private int x;
        /**
         * 裁剪区域左上角的纵坐标，单位像素，按原图尺寸计算；小于 0 时按 0
         */
        private int y;
        /**
         * 裁剪区域的宽度，单位像素，须大于 0；超出原图的部分不计
         */
        private int width;
        /**
         * 裁剪区域的高度，单位像素，须大于 0；超出原图的部分不计
         */
        private int height;
        /**
         * 裁剪后图片的最大宽度，单位像素，超过时等比缩小；0 为不限。裁剪头像时与 `maxHeight` 都不传（或为 0），按注册设置的大头像尺寸
         */
        private int maxWidth;
        /**
         * 裁剪后图片的最大高度，单位像素，超过时等比缩小；0 为不限。裁剪头像时与 `maxWidth` 都不传（或为 0），按注册设置的大头像尺寸
         */
        private int maxHeight;
        /**
         * 缩略图宽度，单位像素。只用于控制台的图片裁剪，与 `thumbnailHeight` 都传时另生成缩略图；裁剪头像时不用
         */
        private Integer thumbnailWidth;
        /**
         * 缩略图高度，单位像素。只用于控制台的图片裁剪，与 `thumbnailWidth` 都传时另生成缩略图；裁剪头像时不用
         */
        private Integer thumbnailHeight;

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
        }

        public int getX() {
            return x;
        }

        public void setX(int x) {
            this.x = x;
        }

        public int getY() {
            return y;
        }

        public void setY(int y) {
            this.y = y;
        }

        public int getWidth() {
            return width;
        }

        public void setWidth(int width) {
            this.width = width;
        }

        public int getHeight() {
            return height;
        }

        public void setHeight(int height) {
            this.height = height;
        }

        public int getMaxWidth() {
            return maxWidth;
        }

        public void setMaxWidth(int maxWidth) {
            this.maxWidth = maxWidth;
        }

        public int getMaxHeight() {
            return maxHeight;
        }

        public void setMaxHeight(int maxHeight) {
            this.maxHeight = maxHeight;
        }

        public Integer getThumbnailWidth() {
            return thumbnailWidth;
        }

        public void setThumbnailWidth(Integer thumbnailWidth) {
            this.thumbnailWidth = thumbnailWidth;
        }

        public Integer getThumbnailHeight() {
            return thumbnailHeight;
        }

        public void setThumbnailHeight(Integer thumbnailHeight) {
            this.thumbnailHeight = thumbnailHeight;
        }
    }
}
