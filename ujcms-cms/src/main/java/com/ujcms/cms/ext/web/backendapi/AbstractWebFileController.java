package com.ujcms.cms.ext.web.backendapi;

import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.common.web.Uploads;
import com.ujcms.common.file.*;
import com.ujcms.common.web.Pages;
import com.ujcms.common.web.PathResolver;
import com.ujcms.common.web.Responses;
import com.ujcms.common.web.Servlets;
import com.ujcms.common.web.UrlBuilder;
import com.ujcms.common.web.exception.Http400Exception;
import com.ujcms.common.web.exception.Http403Exception;
import io.swagger.v3.oas.annotations.media.Schema;
import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

import static com.ujcms.cms.core.support.Constants.validPage;
import static com.ujcms.cms.core.support.Constants.validPageSize;
import static com.ujcms.common.file.FilesEx.SLASH;
import static com.ujcms.common.file.WebFile.TEXT_EXTENSIONS;

/**
 * @author PONY
 */
public abstract class AbstractWebFileController {
    private final PathResolver pathResolver;
    private final Props props;

    protected AbstractWebFileController(PathResolver pathResolver, Props props) {
        this.pathResolver = pathResolver;
        this.props = props;
    }

    /**
     * 获取需要排除的文件夹
     *
     * @return 需要排除的文件夹
     */
    protected abstract List<String> getExcludes();

    /**
     * 获取子目录。如 /1 /en
     *
     * @return 子目录
     */
    protected abstract String getSubDir();

    /**
     * 没有全局数据权限时，可以操作的文件是否在本站的目录（{@link #getSubDir()}）之内
     */
    protected boolean isWithinSubDir(String id) {
        String subDir = getSubDir();
        return id.equals(subDir) || id.startsWith(subDir + SLASH);
    }

    public static final String EXCLUDES_CP = "/cp";
    public static final String EXCLUDES_WEB_INF = "/WEB-INF";
    public static final String EXCLUDES_META_INF = "/META-INF";
    public static final String EXCLUDES_THEMES = "/themes";
    public static final String EXCLUDES_UPLOADS = "/uploads";

    /**
     * 目录列表。存储点不支持下推分页，整个目录读出、过滤、排序后在内存中切页：服务端仍按目录大小开销，
     * 但响应和表格只承载一页——按月归档的上传目录动辄上万个文件，整表返回时浏览器先于磁盘倒下。
     * 页码、每页条数的校验与其它列表接口相同（{@code validPage} / {@code validPageSize}）；
     * 要整个目录的调用方（复制/移动的目标目录树、模板工作台的文件树）传最大每页条数。
     */
    protected Page<WebFile> list(String parentId, boolean isDir, @Nullable String name, String sort,
                                 @Nullable Integer page, @Nullable Integer pageSize, Config.Storage storage) {
        checkFilesManagementEnabled();
        checkId(parentId);
        FileHandler fileHandler = storage.getFileHandler(pathResolver);
        WebFileFilter baseFilter = webFile -> !getExcludes().contains(webFile.getId())
                && (name == null || webFile.getName().contains(name));
        WebFileFilter filter = baseFilter;
        if (isDir) {
            filter = webFile -> webFile.isDirectory() && baseFilter.accept(webFile);
        }
        List<WebFile> list = fileHandler.listFiles(parentId, filter);
        String[] pair = sort.split("_");
        WebFile.sort(list, pair[0], pair.length > 1 ? pair[1] : "asc");
        return Pages.of(list, validPage(page), validPageSize(pageSize));
    }

    protected WebFile show(String id, Config.Storage storage) {
        checkFilesManagementEnabled();
        checkId(id);
        FileHandler fileHandler = storage.getFileHandler(pathResolver);
        return fileHandler.getWebFile(id);
    }

    protected ResponseEntity<Responses.Body> create(WebFileParams params, Config.Storage storage) {
        checkFilesManagementEnabled();
        checkId(params.parentId);
        checkName(params.name);
        FileHandler fileHandler = storage.getFileHandler(pathResolver);
        String filename = UrlBuilder.of(params.parentId).appendPath(params.name).toString();
        fileHandler.store(filename, params.text);
        return Responses.ok();
    }

    protected ResponseEntity<Responses.Body> mkdir(WebFileParams params, Config.Storage storage) {
        checkFilesManagementEnabled();
        checkId(params.parentId);
        checkName(params.name);
        FileHandler fileHandler = storage.getFileHandler(pathResolver);
        String dir = UrlBuilder.of(params.parentId).appendPath(params.name).toString();
        fileHandler.mkdir(dir);
        return Responses.ok();
    }

    protected ResponseEntity<Responses.Body> copy(WebFileBatchParams params, Config.Storage storage) {
        checkFilesManagementEnabled();
        checkId(params.dir, params.destDir);
        checkName(params.names);
        FileHandler fileHandler = storage.getFileHandler(pathResolver);
        fileHandler.copy(params.dir, params.names, params.destDir);
        return Responses.ok();
    }

    protected ResponseEntity<Responses.Body> move(WebFileBatchParams params, Config.Storage storage) {
        checkFilesManagementEnabled();
        checkId(params.dir, params.destDir);
        checkName(params.names);
        FileHandler fileHandler = storage.getFileHandler(pathResolver);
        fileHandler.moveTo(params.dir, params.names, params.destDir);
        return Responses.ok();
    }

    protected ResponseEntity<Responses.Body> upload(MultipartFile file, String parentId, Config.Storage storage) {
        checkFilesManagementEnabled();
        checkId(parentId);
        String name = file.getOriginalFilename();
        checkName(name);
        FileHandler fileHandler = storage.getFileHandler(pathResolver);
        fileHandler.store(UrlBuilder.of(parentId).appendPath(name).toString(), file);
        return Responses.ok();
    }

    protected ResponseEntity<Responses.Body> uploadZip(MultipartFile file, String parentId, Config.Storage storage) {
        checkFilesManagementEnabled();
        String originalFilename = file.getOriginalFilename();
        if (!ZipUtils.decompressSupport(originalFilename)) {
            throw new Http400Exception("Upload is not a Zip file: " + originalFilename);
        }
        // 与其它上传一样在服务端检查“文件最大长度”，不只靠浏览器
        Uploads.validateLimit(Contexts.getCurrentSite().getConfig().getUpload().getFileLimitByte(), file.getSize());
        checkId(parentId);
        String[] ignoredExtensions = props.getFilesExtensionExcludes().toArray(new String[0]);
        checkArchiveEntries(file, parentId, ignoredExtensions);
        FileHandler fileHandler = storage.getFileHandler(pathResolver);
        fileHandler.unzip(file, parentId, ignoredExtensions);
        return Responses.ok();
    }

    /**
     * 压缩包里的每一个条目，按它解出后的位置过一遍与单个文件相同的检查（{@link #checkId}）：只检查解压到哪个目录是不够的，
     * 条目自己带着路径——解压到根目录的包里放一个 {@code themes/1/default/templates/index.html} 或 {@code cp/…}，
     * 写进去的就是这里不允许碰的模板目录、控制台目录，或别的站点的目录。先整个检查、再解压：有一个条目不允许，就一个也不解出。
     * 被忽略的扩展名（{@code ignoredExtensions}）解压时本来就跳过，不在检查之列
     */
    private void checkArchiveEntries(MultipartFile file, String parentId, String[] ignoredExtensions) {
        List<String> entryNames;
        try (InputStream in = file.getInputStream()) {
            entryNames = ZipUtils.listEntries(in, ZipUtils.Limits.UNTRUSTED, ignoredExtensions);
        } catch (IOException e) {
            throw new Http400Exception("Cannot read the archive: " + file.getOriginalFilename());
        } catch (SecurityException | IllegalArgumentException | IllegalStateException e) {
            // 条目过多、过大，条目名称越出目标目录，或压缩包损坏：是这个压缩包的问题，不是服务器错误
            throw new Http400Exception("Archive rejected: " + e.getMessage());
        }
        for (String entryName : entryNames) {
            try {
                checkId(UrlBuilder.of(parentId).appendPath(entryName).toString());
            } catch (Http403Exception e) {
                // 不允许的是压缩包里的这个条目，不是操作人的权限：按压缩包被拒绝报 400，不报“没有权限”
                throw new Http400Exception("Archive rejected: entry " + entryName + " — " + e.getMessage());
            }
        }
    }

    protected void downloadZip(WebFileDownloadParams params, Config.Storage storage,
                               HttpServletResponse response) throws IOException {
        checkFilesManagementEnabled();
        checkId(params.dir);
        checkName(params.names);
        FileHandler fileHandler = storage.getFileHandler(pathResolver);
        Servlets.setAttachmentHeader(response, "downloads.zip");
        try (OutputStream out = response.getOutputStream()) {
            fileHandler.zip(params.dir, params.names, out);
        }
    }

    protected ResponseEntity<Responses.Body> update(WebFileParams params, Config.Storage storage) {
        checkFilesManagementEnabled();
        String name = FilenameUtils.getName(params.id);
        checkId(params.id);
        checkName(name, params.name);
        FileHandler fileHandler = storage.getFileHandler(pathResolver);
        // 是否文本文件
        if (Strings.CS.equalsAny(FilenameUtils.getExtension(params.id), TEXT_EXTENSIONS.toArray(new String[0]))) {
            fileHandler.store(params.id, params.text);
        }
        // 是否修改文件名
        if (!Strings.CS.equals(name, params.name)) {
            fileHandler.rename(params.id, params.name);
        }
        return Responses.ok();
    }

    protected ResponseEntity<Responses.Body> rename(WebFileParams params, Config.Storage storage) {
        checkFilesManagementEnabled();
        String name = FilenameUtils.getName(params.id);
        checkId(params.id);
        checkName(name, params.name);
        FileHandler fileHandler = storage.getFileHandler(pathResolver);
        // 是否修改文件名
        if (!Strings.CS.equals(name, params.name)) {
            fileHandler.rename(params.id, params.name);
        }
        return Responses.ok();
    }

    protected ResponseEntity<Responses.Body> delete(List<String> ids, Config.Storage storage) {
        checkFilesManagementEnabled();
        checkId(ids.toArray(new String[0]));
        FileHandler fileHandler = storage.getFileHandler(pathResolver);
        for (String id : ids) {
            fileHandler.deleteDirectory(id);
        }
        return Responses.ok();
    }

    protected void checkFilesManagementEnabled() {
        if (!props.isFilesManagementEnabled()) {
            throw new Http403Exception("Files management not enabled!");
        }
    }

    protected void checkId(String... ids) {
        for (String id : ids) {
            boolean globalPermission = Contexts.getCurrentUser().hasGlobalPermission();
            String[] illegals = new String[]{"./", "..", "\\", "//", "~"};
            String[] illegalsEnds = new String[]{".", " "};
            if (Strings.CS.containsAny(id, illegals) || Strings.CS.endsWithAny(id, illegalsEnds)) {
                throw new Http400Exception("Web file illegal id: " + id);
            }
            if (FilesEx.containsDir(id, getExcludes().toArray(new String[0]))) {
                throw new Http403Exception("Web file forbidden: " + id);
            }
            if (!globalPermission && !isWithinSubDir(id)) {
                throw new Http403Exception("Web file sub dir forbidden: " + id);
            }
        }
    }

    private void checkName(String... names) {
        for (String name : names) {
            String[] illegals = new String[]{"\\", "/"};
            String[] illegalsEnds = new String[]{".", " "};
            if (StringUtils.isBlank(name) ||
                    Strings.CS.containsAny(name, illegals) || Strings.CS.endsWithAny(name, illegalsEnds)) {
                throw new Http400Exception("Web file illegal name: " + name);
            }
            if (props.getFilesExtensionExcludes().contains(FilenameUtils.getExtension(name).toLowerCase())) {
                throw new Http400Exception("Web file illegal extension: " + name);
            }
        }
    }

    @Schema(name = "AbstractWebFileController.WebFileParams", description = "Web文件参数")
    public static class WebFileParams {
        private String id;
        private String parentId;
        private String name;
        private String text;

        public String getId() {
            return id;
        }

        public void setId(String id) {
            this.id = id;
        }

        public String getParentId() {
            return parentId;
        }

        public void setParentId(String parentId) {
            this.parentId = parentId;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getText() {
            return text;
        }

        public void setText(String text) {
            this.text = text;
        }
    }

    @Schema(name = "AbstractWebFileController.WebFileBatchParams", description = "Web文件批量参数")
    public static class WebFileBatchParams {
        private String dir;
        private String[] names;
        private String destDir;

        public String getDir() {
            return dir;
        }

        public void setDir(String dir) {
            this.dir = dir;
        }

        public String[] getNames() {
            return names;
        }

        public void setNames(String[] names) {
            this.names = names;
        }

        public String getDestDir() {
            return destDir;
        }

        public void setDestDir(String destDir) {
            this.destDir = destDir;
        }
    }

    @Schema(name = "AbstractWebFileController.WebFileDownloadParams", description = "Web文件下载参数")
    public static class WebFileDownloadParams {
        private String dir;
        private String[] names;

        public String getDir() {
            return dir;
        }

        public void setDir(String dir) {
            this.dir = dir;
        }

        public String[] getNames() {
            return names;
        }

        public void setNames(String[] names) {
            this.names = names;
        }
    }
}
