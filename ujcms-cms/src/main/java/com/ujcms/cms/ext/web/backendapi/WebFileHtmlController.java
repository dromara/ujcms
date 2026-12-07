package com.ujcms.cms.ext.web.backendapi;

import com.ujcms.cms.core.aop.annotations.OperationLog;
import com.ujcms.cms.core.aop.enums.OperationType;
import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.service.SiteService;
import com.ujcms.cms.core.service.args.SiteArgs;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.cms.core.web.support.RecentLogin;
import com.ujcms.common.file.FilesEx;
import com.ujcms.common.file.WebFile;
import com.ujcms.common.web.PathResolver;
import com.ujcms.common.web.Responses;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.io.IOException;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import static com.ujcms.cms.core.support.UrlConstants.BACKEND_API;

/**
 * @author PONY
 */
@RestController("backendWebFileHtmlController")
@RequestMapping(BACKEND_API + "/ext/web-file-html")
public class WebFileHtmlController extends AbstractWebFileController {
    private final PathResolver pathResolver;
    private final SiteService siteService;

    public WebFileHtmlController(PathResolver pathResolver, Props props, SiteService siteService) {
        super(pathResolver, props);
        this.pathResolver = pathResolver;
        this.siteService = siteService;
    }

    /**
     * 站点的静态页在根目录（没有子目录、没有打开多域名）时，根目录下除其它站点的子目录外都属于本站。
     * 根目录的 ID 以“/”开头（/foo），子目录站点的 ID 不带开头的“/”（en/foo）
     */
    @Override
    protected boolean isWithinSubDir(String id) {
        if (!FilesEx.SLASH.equals(getSubDir())) {
            return super.isWithinSubDir(id);
        }
        if (!id.startsWith(FilesEx.SLASH)) {
            return false;
        }
        String first = StringUtils.substringBefore(id.substring(1), FilesEx.SLASH);
        if (first.isEmpty()) {
            return true;
        }
        Long currentSiteId = Contexts.getCurrentSiteId();
        return siteService.selectList(SiteArgs.of()).stream()
                .filter(site -> !site.getId().equals(currentSiteId))
                .map(Site::getSubDir).filter(Objects::nonNull)
                .noneMatch(first::equalsIgnoreCase);
    }

    /**
     * 除固定的几个目录外，模板、上传、主题包存储点落在 HTML 存储目录之下的（默认都在网站根目录下：/themes、/uploads、
     * /theme-packages），也不在这里列出、不能在这里改动：主题包库的 ZIP 被删、被换，安装时就找不到或绕过了安装时的校验
     */
    @Override
    protected List<String> getExcludes() {
        List<String> excludes = new ArrayList<>(Arrays.asList(EXCLUDES_WEB_INF, EXCLUDES_META_INF, EXCLUDES_CP,
                EXCLUDES_THEMES, EXCLUDES_UPLOADS));
        Config config = Contexts.getCurrentSite().getConfig();
        Config.Storage html = config.getHtmlStorage();
        for (Config.Storage other : List.of(config.getTemplateStorage(), config.getUploadStorage(),
                config.getPackageStorage())) {
            String dir = nestedDir(html, other);
            if (dir != null && !excludes.contains(dir)) {
                excludes.add(dir);
            }
        }
        return excludes;
    }

    /**
     * 另一个存储点是本地存储、并且在 HTML 存储目录之下时，返回它相对 HTML 存储目录的路径（如 /theme-packages），否则返回 {@code null}
     */
    @Nullable
    String nestedDir(Config.Storage html, Config.Storage other) {
        if (html.getType() != Config.Storage.TYPE_LOCAL || other.getType() != Config.Storage.TYPE_LOCAL) {
            return null;
        }
        String htmlPath = realPath(html.getPath());
        String otherPath = realPath(other.getPath());
        if (htmlPath == null || otherPath == null) {
            return null;
        }
        if (!otherPath.startsWith(htmlPath + FilesEx.SLASH)) {
            return null;
        }
        String relative = otherPath.substring(htmlPath.length());
        return relative.length() > 1 ? relative : null;
    }

    /**
     * 存储路径换成统一形式：{@code file:} 开头的是磁盘绝对路径，其它的相对网站根目录。取不到时返回 {@code null}
     */
    @Nullable
    private String realPath(String path) {
        String real = path.startsWith(PathResolver.FILE_PREFIX) ? path.substring(PathResolver.FILE_PREFIX.length())
                : pathResolver.getRealPath(path.isEmpty() ? FilesEx.SLASH : path);
        if (real == null) {
            return null;
        }
        String normalized = Paths.get(real).normalize().toString().replace('\\', '/');
        return Strings.CS.removeEnd(normalized, FilesEx.SLASH);
    }

    @Override
    protected String getSubDir() {
        String staticBase = Contexts.getCurrentSite().getStaticBase();
        if (StringUtils.isBlank(staticBase)) {
            return FilesEx.SLASH;
        }
        return staticBase;
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('webFileHtml:list','*')")
    public Page<WebFile> list(@RequestParam(defaultValue = "/") String parentId,
                              @RequestParam(defaultValue = "false") boolean isDir,
                              @RequestParam(required = false) String name,
                              @RequestParam(defaultValue = "name") String sort,
                              @RequestParam(required = false) Integer page,
                              @RequestParam(required = false) Integer pageSize) {
        Site site = Contexts.getCurrentSite();
        return super.list(parentId, isDir, name, sort, page, pageSize, site.getConfig().getHtmlStorage());
    }

    @GetMapping("show")
    @PreAuthorize("hasAnyAuthority('webFileHtml:show','*')")
    public WebFile show(String id) {
        Site site = Contexts.getCurrentSite();
        return super.show(id, site.getConfig().getHtmlStorage());
    }

    @PostMapping
    @RecentLogin
    @PreAuthorize("hasAnyAuthority('webFileHtml:create','*')")
    @OperationLog(module = "webFileHtml", operation = "create", type = OperationType.CREATE)
    public ResponseEntity<Responses.Body> create(@RequestBody @Valid WebFileParams params) {
        Site site = Contexts.getCurrentSite();
        return super.create(params, site.getConfig().getHtmlStorage());
    }

    @PostMapping("mkdir")
    @PreAuthorize("hasAnyAuthority('webFileHtml:mkdir','*')")
    @OperationLog(module = "webFileHtml", operation = "mkdir", type = OperationType.CREATE)
    public ResponseEntity<Responses.Body> mkdir(@RequestBody @Valid WebFileParams params) {
        Site site = Contexts.getCurrentSite();
        return super.mkdir(params, site.getConfig().getHtmlStorage());
    }

    @PostMapping("copy")
    @RecentLogin
    @PreAuthorize("hasAnyAuthority('webFileHtml:copy','*')")
    @OperationLog(module = "webFileHtml", operation = "copy", type = OperationType.CREATE)
    public ResponseEntity<Responses.Body> copy(@RequestBody @Valid AbstractWebFileController.WebFileBatchParams params) {
        Site site = Contexts.getCurrentSite();
        return super.copy(params, site.getConfig().getHtmlStorage());
    }

    @PostMapping("move")
    @RecentLogin
    @PreAuthorize("hasAnyAuthority('webFileHtml:move','*')")
    @OperationLog(module = "webFileHtml", operation = "move", type = OperationType.UPDATE)
    public ResponseEntity<Responses.Body> move(@RequestBody @Valid AbstractWebFileController.WebFileBatchParams params) {
        Site site = Contexts.getCurrentSite();
        return super.move(params, site.getConfig().getHtmlStorage());
    }

    @PostMapping("upload")
    @RecentLogin
    @PreAuthorize("hasAnyAuthority('webFileHtml:upload','*')")
    @OperationLog(module = "webFileHtml", operation = "upload", type = OperationType.CREATE)
    public ResponseEntity<Responses.Body> upload(@RequestParam(value = "file") MultipartFile file, String parentId) {
        Site site = Contexts.getCurrentSite();
        return super.upload(file, parentId, site.getConfig().getHtmlStorage());
    }

    @PostMapping("upload-zip")
    @RecentLogin
    @PreAuthorize("hasAnyAuthority('webFileHtml:uploadZip','*')")
    @OperationLog(module = "webFileHtml", operation = "uploadZip", type = OperationType.CREATE)
    public ResponseEntity<Responses.Body> uploadZip(@RequestParam(value = "file") MultipartFile file, String parentId) {
        Site site = Contexts.getCurrentSite();
        return super.uploadZip(file, parentId, site.getConfig().getHtmlStorage());
    }

    @PostMapping("download-zip")
    @PreAuthorize("hasAnyAuthority('webFileHtml:downloadZip','*')")
    public void downloadZip(@RequestBody @Valid WebFileDownloadParams params, HttpServletResponse response)
            throws IOException {
        Site site = Contexts.getCurrentSite();
        super.downloadZip(params, site.getConfig().getHtmlStorage(), response);
    }

    @PutMapping
    @RecentLogin
    @PreAuthorize("hasAnyAuthority('webFileHtml:update','*')")
    @OperationLog(module = "webFileHtml", operation = "update", type = OperationType.UPDATE)
    public ResponseEntity<Responses.Body> update(@RequestBody @Valid WebFileParams params) {
        Site site = Contexts.getCurrentSite();
        return super.update(params, site.getConfig().getHtmlStorage());
    }

    @PutMapping("rename")
    @RecentLogin
    @PreAuthorize("hasAnyAuthority('webFileHtml:update','*')")
    @OperationLog(module = "webFileHtml", operation = "rename", type = OperationType.UPDATE)
    public ResponseEntity<Responses.Body> rename(@RequestBody @Valid WebFileParams params) {
        Site site = Contexts.getCurrentSite();
        return super.rename(params, site.getConfig().getHtmlStorage());
    }

    @DeleteMapping
    @PreAuthorize("hasAnyAuthority('webFileHtml:delete','*')")
    @OperationLog(module = "webFileHtml", operation = "delete", type = OperationType.DELETE)
    public ResponseEntity<Responses.Body> delete(@RequestBody List<String> ids) {
        Site site = Contexts.getCurrentSite();
        return super.delete(ids, site.getConfig().getHtmlStorage());
    }
}
