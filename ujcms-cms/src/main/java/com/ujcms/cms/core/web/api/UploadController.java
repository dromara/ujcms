package com.ujcms.cms.core.web.api;

import com.ujcms.cms.core.domain.Config;
import com.ujcms.cms.core.domain.Site;
import com.ujcms.cms.core.service.AttachmentService;
import com.ujcms.cms.core.service.ConfigService;
import com.ujcms.cms.core.service.SiteService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.cms.core.web.backendapi.AbstractUploadController;
import com.ujcms.cms.core.web.support.SiteResolver;
import com.ujcms.common.image.ImageHandler;
import com.ujcms.common.image.ResizeMode;
import com.ujcms.common.web.PathResolver;
import com.ujcms.common.web.exception.Http400Exception;
import com.ujcms.common.web.exception.Http403Exception;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;

import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;
import static com.ujcms.common.web.Uploads.AVATAR_TYPE;
import static com.ujcms.common.web.Uploads.IMAGE_TYPE;

/**
 * 上传 Controller
 *
 * @author PONY
 */
@Tag(name = "上传接口", description = "会员在前台上传头像、评论图片和投稿图片，都要登录，以 `multipart/form-data` 提交。没有对应的模板标签。")
@RestController
@RequestMapping({API + "/upload", FRONTEND_API + "/upload"})
public class UploadController extends AbstractUploadController {
    /**
     * 会员上传配额的计数窗口（docs/spec/member-contribute/plan.md D10），与 {@code ContributeService} 的投稿计数同窗
     */
    public static final Duration MEMBER_UPLOAD_QUOTA_WINDOW = Duration.ofHours(24);

    private final ConfigService configService;
    private final SiteService siteService;
    private final SiteResolver siteResolver;

    public UploadController(AttachmentService attachmentService, ImageHandler imageHandler, PathResolver pathResolver,
                            ConfigService configService, SiteService siteService, SiteResolver siteResolver,
                            Props props) {
        super(attachmentService, imageHandler, pathResolver, props);
        this.configService = configService;
        this.siteService = siteService;
        this.siteResolver = siteResolver;
    }

    /**
     * 会员上传评论图片。
     */
    @Operation(summary = "上传评论图片。需登录。会员评论里的配图", description = """
            会员发表评论前上传配图，返回图片地址；把各张图片的 `url` 放进“[发表评论](https://docs.ujcms.com/api-docs/post-comment.html)”接口的 `images` 数组。
            默认主题文章页的评论框在站点开启了评论图片时用它。

            需要登录：未登录返回 401。以 `multipart/form-data` 提交：文件放在字段 `file` 里；`siteId` 是评论所在的站点，可以放在表单字段里，
            不写时按请求的域名确定，子目录站点与主站同一个域名，要写。

            - 站点的 **配置 → 站点设置 › 评论设置** 里“是否开启图片”没有打开时返回 HTTP 403。一条评论最多几张图由“单条评论图片数上限”决定，在发表评论时检查。
            - 类型取 **全局设置 › 上传设置** 的“允许的图片类型”；单张大小取“会员图片最大长度”（默认 5 MB）与“图片最大长度”中较小的；
              每位会员 24 小时内最多上传“会员每日图片上限”张（默认 50，与投稿图片、头像等合计），超过时返回 HTTP 400“24 小时内最多上传 N 张图片，请稍后再试”。
              见[全局设置](https://docs.ujcms.com/ops/global-settings.html#会员上传的图片)的“会员上传的图片”一节。
            - 图片按上传设置的“图片最大宽度”“图片最大高度”缩小（默认宽不超过 1920），不加水印。

            返回 JSON 对象，不是响应对象：`name` 原文件名，`url` 图片地址，`size` 文件大小（字节，字符串）。其它失败为 HTTP 400，`message` 写明原因：
            “文件太大：…，不能超过 …”；“不允许上传扩展名为“…”的文件，允许的扩展名：…”；“出于安全原因，不允许上传扩展名为“…”的文件”；
            “不支持的图片格式，或者文件不是图片”；“图片文件已损坏或无法读取”；宽乘高超过 1 亿像素时“图片尺寸太大：…”。

            ## 接口调用示例

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function uploadCommentImage(file) {
                var csrf = await window.fetchCsrf();
                var formData = new FormData();
                formData.append('file', file);
                formData.append('siteId', '${site.id?c}');
                // multipart 不能用 JSON 版的 window.request
                var res = await fetch('${api}/upload/image-upload', {
                  method: 'POST',
                  credentials: 'include',
                  headers: { [csrf.headerName]: csrf.token },
                  body: formData,
                });
                var data = await res.json();
                if (!res.ok) throw new Error(data.message || '上传失败');
                return data.url; // 放进发表评论请求的 images 数组
              }
            </script>
            ```

            App 用 `POST /api/upload/image-upload`，请求头带 `Authorization: Bearer <访问令牌>`，不要自己设置 `Content-Type`（由 `FormData` 带上分隔符）。
            微信小程序用 `wx.uploadFile`，`name` 为 `file`，`formData` 里带 `siteId`。
            """)
    @PostMapping("image-upload")
    @PreAuthorize("isAuthenticated()")
    public Map<String, Object> imageUpload(
            @Parameter(description = "站点ID。评论所在的站点，可以放在表单字段里。不写时按请求的域名确定") @RequestParam(required = false) Long siteId,
            HttpServletRequest request) throws IOException {
        // 按评论所在的站点：子目录站点与默认站点同一域名，只按域名会查到别的站点的评论设置，附件也记到别的站点
        Site site = siteResolver.resolve(request, siteId);
        Contexts.setCurrentSite(site);
        // 站点未开启评论图片则不允许上传，避免累积无用附件
        if (!site.getComment().isImageEnabled()) {
            throw new Http403Exception("Comment image is not enabled.");
        }
        return doMemberImageUpload(request);
    }

    /**
     * 会员上传投稿图片。
     */
    @Operation(summary = "上传投稿图片。需登录。投稿的封面和正文插图", description = """
            会员投稿时上传封面和正文里的插图，返回图片地址：封面填进“[投稿](https://docs.ujcms.com/api-docs/post-contribute.html)”接口的 `image`，
            插图以 `<img>` 写进正文 `text`。默认主题会员中心的投稿表单（上传封面、编辑器里插图）用它。

            需要登录：未登录返回 401。以 `multipart/form-data` 提交：文件放在字段 `file` 里；`siteId` 是投稿的站点，可以放在表单字段里，
            不写时按请求的域名确定，子目录站点与主站同一个域名，要写。

            - 站点的 **配置 → 站点设置 › 投稿设置** 里“是否开启”或“是否允许图片”没有打开时返回 HTTP 403。
            - 类型、单张大小、每日张数和压缩与“[上传评论图片](https://docs.ujcms.com/api-docs/post-upload-image-upload.html)”接口相同，
              每日张数与评论图片等合计，见[会员投稿](https://docs.ujcms.com/content/contribute.html#_1-2-会员图片的大小和张数)的“会员图片的大小和张数”一节。

            返回 JSON 对象，不是响应对象：`name` 原文件名，`url` 图片地址，`size` 文件大小（字节，字符串）。大小、张数、类型、图片尺寸不符时为 HTTP 400，
            `message` 写明原因，与“上传评论图片”接口相同。

            ## 接口调用示例

            ```freemarker
            <script nonce="${csp_nonce!''}">
              async function uploadContributeImage(file) {
                var csrf = await window.fetchCsrf();
                var formData = new FormData();
                formData.append('file', file);
                formData.append('siteId', '${site.id?c}');
                var res = await fetch('${api}/upload/contribute-image-upload', {
                  method: 'POST',
                  credentials: 'include',
                  headers: { [csrf.headerName]: csrf.token },
                  body: formData,
                });
                var data = await res.json().catch(function () { return null; });
                if (!res.ok || !data || !data.url) throw new Error((data && data.message) || '上传失败');
                return data.url; // 封面填进投稿请求的 image
              }
            </script>
            ```
            """)
    @PostMapping("contribute-image-upload")
    @PreAuthorize("isAuthenticated()")
    public Map<String, Object> contributeImageUpload(
            @Parameter(description = "站点ID。投稿的站点，可以放在表单字段里。不写时按请求的域名确定") @RequestParam(required = false) Long siteId,
            HttpServletRequest request) throws IOException {
        // 与投稿接口一样按投稿的站点（docs/spec/member-contribute/plan.md D4）检查投稿设置、记附件归属
        Site site = siteResolver.resolve(request, siteId);
        Contexts.setCurrentSite(site);
        Site.Contribute contribute = site.getContribute();
        if (!contribute.isEnabled() || !contribute.isImageEnabled()) {
            throw new Http403Exception("Contribute image is not enabled.");
        }
        return doMemberImageUpload(request);
    }

    /**
     * 会员图片上传的共用门禁与处理（docs/spec/member-contribute/plan.md D10）：按人按 24 小时的张数配额
     * （{@code Config.Upload.memberImageDailyLimit}，评论与投稿合计——图片在内容之前就落盘，不能等内容侧的配额兜底），
     * 单张大小取会员上限与“图片最大长度”中较小者（{@link Config.Upload#getMemberImageLimitByte()}），再按全局设置压缩
     */
    private Map<String, Object> doMemberImageUpload(HttpServletRequest request) throws IOException {
        Config.Upload upload = configService.getUnique().getUpload();
        requireMemberImageQuota(upload);
        ExtraHandle extraHandle = (tempFile, baseName, extension, pathname, fileHandler, s, userId, result) -> {
            int imageMaxWidth = upload.getImageMaxWidth();
            int imageMaxHeight = upload.getImageMaxHeight();
            if (imageMaxWidth > 0 || imageMaxHeight > 0) {
                imageHandler.resize(tempFile.getAbsolutePath(), tempFile.getAbsolutePath(),
                        imageMaxWidth, imageMaxHeight, ResizeMode.normal);
            }
        };
        return doUpload(request, upload.getMemberImageLimitByte(), upload.getImageTypes(), IMAGE_TYPE, extraHandle);
    }

    /**
     * 会员每日图片上限：这个账号 24 小时内上传的附件达到上限时拒绝。评论图片、投稿图片、头像的上传和裁剪共用——
     * 任何一个不查的入口，就是登录会员不限量往磁盘上写文件的入口
     */
    private void requireMemberImageQuota(Config.Upload upload) {
        int dailyLimit = upload.getMemberImageDailyLimit();
        if (dailyLimit <= 0) {
            return;
        }
        OffsetDateTime since = OffsetDateTime.now().minus(MEMBER_UPLOAD_QUOTA_WINDOW);
        if (attachmentService.countByUserCreated(Contexts.getCurrentUser().getId(), since) >= dailyLimit) {
            throw new Http400Exception("error.upload.memberImageDailyLimit", String.valueOf(dailyLimit));
        }
    }

    @Operation(summary = "上传头像。需登录。上传头像原图，接着裁剪", description = """
            头像设置的第一步：上传一张图片，返回它的地址；接着用“[裁剪头像](https://docs.ujcms.com/api-docs/post-upload-avatar-crop.html)”接口选取范围，
            再用“[修改头像](https://docs.ujcms.com/api-docs/put-settings-avatar.html)”接口设为头像。三步连起来的写法见“修改头像”接口的示例。
            默认主题会员中心的 **头像设置** 这样用。

            需要登录：未登录返回 401。以 `multipart/form-data` 提交，文件放在字段 `file` 里。

            - 类型取 **全局设置 › 上传设置** 的“允许的图片类型”（默认 `jpg,jpeg,jfif,pjpeg,pjp,png,gif,webp`）；单张大小取“会员图片最大长度”（默认 5 MB）
              与“图片最大长度”中较小的，超过时返回 HTTP 400“文件太大：…，不能超过 …”。
            - 与评论图片、投稿图片共用“会员每日图片上限”（默认 24 小时 50 张）：达到上限时返回 HTTP 400“24 小时内最多上传 N 张图片，请稍后再试”。
              上传的原图算 1 张，裁剪一次生成 4 个文件，算 4 张。
              见[全局设置](https://docs.ujcms.com/ops/global-settings.html#会员上传的图片)的“会员上传的图片”一节。
            - 文件保存在当前会员的头像目录 `/avatar/{用户ID}/` 下，扩展名按图片的实际格式确定，不压缩。

            返回 JSON 对象，不是响应对象：`name` 原文件名，`url` 图片地址（如 `/uploads/avatar/1876543210987654321/20261119153012345_k3j9x2m8q1ab.jpg`），
            `size` 文件大小（字节，字符串）。失败时 HTTP 400，`message` 为原因：“文件太大：…，不能超过 …”；“不允许上传扩展名为“…”的文件，允许的扩展名：…”；
            “出于安全原因，不允许上传扩展名为“…”的文件”；“不支持的图片格式，或者文件不是图片”；“图片文件已损坏或无法读取”；宽乘高超过 1 亿像素时“图片尺寸太大：…”。

            ## 接口调用示例

            App 的写法：

            ```js
            const form = new FormData();
            form.append('file', file);
            const response = await fetch('/api/upload/avatar-upload', {
              method: 'POST',
              headers: { Authorization: `Bearer ${accessToken}` }, // 不要自己设置 Content-Type，由 FormData 带上分隔符
              body: form,
            });
            const uploaded = await response.json();
            if (!response.ok) throw new Error(uploaded.message);
            // 接着用 uploaded.url 调用裁剪头像接口
            ```

            主题模板里的写法见“修改头像”接口的示例。
            """)
    @PostMapping("avatar-upload")
    @PreAuthorize("isAuthenticated()")
    public Map<String, Object> avatarUpload(HttpServletRequest request) throws IOException {
        Config config = configService.getUnique();
        Site site = getDefaultSite(config.getDefaultSiteId());
        Contexts.setCurrentSite(site);
        Config.Upload upload = config.getUpload();
        // 与评论图片、投稿图片同样的配额和大小上限：这里以前按后台的“图片最大长度”（出厂不限）且不查张数，
        // 任何一个登录会员都可以不限量、不限大小地往头像目录里传文件
        requireMemberImageQuota(upload);
        return doUpload(request, upload.getMemberImageLimitByte(), upload.getImageTypes(), AVATAR_TYPE, null);
    }

    @Operation(summary = "裁剪头像。需登录。从原图裁出三种尺寸的头像", description = """
            头像设置的第二步：在“[上传头像](https://docs.ujcms.com/api-docs/post-upload-avatar-upload.html)”接口传上来的原图上取一块区域，
            生成大、中、小三种尺寸的头像，返回新图片的地址；再把这个地址的文件名交给“[修改头像](https://docs.ujcms.com/api-docs/put-settings-avatar.html)”接口，
            头像才生效。三步连起来的写法见“修改头像”接口的示例。

            需要登录：未登录返回 401。请求体是 JSON：

            - `url`：“上传头像”接口返回的 `url`。只能是当前会员头像目录 `/avatar/{用户ID}/` 下的图片，否则返回 HTTP 400（`invalid avatar url: …`）；
              文件不存在时返回 HTTP 400（`file not found: …`）。
            - `x`、`y`、`width`、`height`：裁剪区域，原图上的像素，左上角为原点。`width`、`height` 必须大于 0，为 0 或不写时返回 HTTP 400（`width and height must be > 0`）；超出原图的部分自动收回到图内。
              默认主题用 Cropper.js 按 1:1 选取，传它给出的 `x`、`y`、`width`、`height`。
            - `maxWidth`、`maxHeight`：大头像的最大宽高，不写时取注册设置的“大头像尺寸”（默认 960）。一般不写。

            裁剪一次生成 4 个文件，计入“会员每日图片上限”；已达到上限时返回 HTTP 400“24 小时内最多上传 N 张图片，请稍后再试”。

            返回 JSON 对象 `{url}`，不是响应对象：`url` 是从原图复制出的新图片。同时在它后面加 `@large.扩展名`、`@medium.扩展名`、`@small.扩展名`
            生成三个文件：大头像是裁出的区域，缩到“大头像尺寸”以内；中、小头像再缩到“中头像尺寸”“小头像尺寸”以内（默认 240、80）。
            设为头像后，用户的 `avatar` 就是这个 `url`，`largeAvatar`、`mediumAvatar`、`smallAvatar` 是三种尺寸，
            见[会员注册与会员中心](https://docs.ujcms.com/users/member.html#_1-2-头像尺寸与默认头像)的“头像尺寸与默认头像”一节。

            ## 接口调用示例

            ```freemarker
            <script nonce="${csp_nonce!''}">
              // uploadedUrl 是上传头像接口返回的 url；crop 是用户选取的区域，原图上的像素
              async function cropAvatar(uploadedUrl, crop) {
                await window.fetchCsrf();
                var res = await window.request('POST', '${api}/upload/avatar-crop', {
                  url: uploadedUrl, x: crop.x, y: crop.y, width: crop.width, height: crop.height,
                });
                return res.url.substring(res.url.lastIndexOf('/') + 1); // 交给修改头像接口的 image
              }
            </script>
            ```
            """)
    @PostMapping("avatar-crop")
    @PreAuthorize("isAuthenticated()")
    public Map<String, Object> avatarCrop(@RequestBody CropParams params) throws IOException {
        Config config = configService.getUnique();
        Site site = getDefaultSite(config.getDefaultSiteId());
        Contexts.setCurrentSite(site);
        // 裁剪一次生成四个文件，同样先查配额
        requireMemberImageQuota(config.getUpload());
        return doAvatarCrop(config, params);
    }

    private Site getDefaultSite(Long defaultSiteId) {
        return Optional.ofNullable(siteService.select(defaultSiteId)).orElseThrow(() ->
                new IllegalStateException("default site not found. ID: " + defaultSiteId));
    }

}
