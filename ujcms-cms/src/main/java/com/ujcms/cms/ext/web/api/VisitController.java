package com.ujcms.cms.ext.web.api;

import com.ujcms.cms.core.domain.User;
import com.ujcms.cms.core.service.GlobalService;
import com.ujcms.cms.core.support.Contexts;
import com.ujcms.cms.core.support.Props;
import com.ujcms.cms.core.web.support.FrontendInterceptor;
import com.ujcms.cms.ext.component.VisitService;
import com.ujcms.cms.ext.domain.VisitLog;
import com.ujcms.cms.ext.domain.VisitStat;
import com.ujcms.cms.ext.domain.global.GlobalVisitorCount;
import com.ujcms.common.ip.IpSeeker;
import com.ujcms.common.ip.Region;
import com.ujcms.common.web.Servlets;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import ua_parser.Client;
import ua_parser.Parser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.apache.commons.lang3.StringUtils;
import org.jspecify.annotations.Nullable;
import org.apache.commons.lang3.Strings;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.UriComponents;
import org.springframework.web.util.UriComponentsBuilder;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.io.Serializable;
import java.util.Optional;

import static com.ujcms.cms.core.domain.User.ANONYMOUS_ID;
import static com.ujcms.cms.core.support.UrlConstants.API;
import static com.ujcms.cms.core.support.UrlConstants.FRONTEND_API;

/**
 * Visit访问统计 接口
 *
 * @author PONY
 */
@Tag(name = "访问统计接口", description = "访问统计的上报和在线访客数。模板渲染的站点由系统脚本 `/static/visit.js` 自动上报，前后端分离的网站、小程序自己调用上报接口。")
@RestController
public class VisitController {
    private final GlobalService globalService;
    private final VisitService service;
    private final IpSeeker ipSeeker;
    private final Props props;
    private final Parser uaParser;
    /**
     * 按 User-Agent 记下解析结果。每次浏览都上报一次（visit.js），解析要用几百条正则表达式逐条匹配；
     * 访客的 User-Agent 种类不多。条数有上限，乱填的 User-Agent 只是每次重新解析；过长的不记
     * （{@link FrontendInterceptor#CACHED_USER_AGENT_MAX_LENGTH}）
     */
    private final Cache<String, Client> clients = Caffeine.newBuilder().maximumSize(10_000).build();

    public VisitController(GlobalService globalService, VisitService service, IpSeeker ipSeeker, Props props,
                           Parser uaParser) {
        this.globalService = globalService;
        this.service = service;
        this.ipSeeker = ipSeeker;
        this.props = props;
        this.uaParser = uaParser;
    }

    @Operation(summary = "在线访客数。最近 20 分钟内有浏览的访客数", description = """
            取在线访客数：最近 20 分钟内有过浏览的访客数，全部站点合计。默认主题显示在页脚的“在线访客”。
            见[访问统计与排行榜](https://docs.ujcms.com/theme/statistics.html#_3-1-页脚的站点访问量与-pageviewcounted)的“页脚的站点访问量与 pageViewCounted”一节。

            - 匿名可以调用。
            - 返回一个数字，在 JSON 里是字符串，如 `"12"`。
            - 数字来自访问统计的上报，每分钟更新一次；页面没有接入访问统计时一直是 `0`。

            ## 接口调用示例

            默认主题的页脚：

            ```freemarker
            在线访客：<span id="onlineVisitors">-</span>
            <script nonce="${csp_nonce!''}">
              fetch('${api}/visit/online-visitors')
                .then(function (res) { return res.json(); })
                .then(function (n) { document.getElementById('onlineVisitors').textContent = n; })
                .catch(function () {});
            </script>
            ```
            """)
    @GetMapping({API + "/visit/online-visitors", FRONTEND_API + "/visit/online-visitors"})
    public long onlineVisitors() {
        return globalService.selectGlobalDataOrInit(new GlobalVisitorCount(), GlobalVisitorCount.class).getVisitor();
    }

    @Operation(summary = "上报访问统计。访客打开、离开页面时各上报一次", description = """
            把一次页面浏览上报给访问统计，控制台 **统计** 菜单下的流量分析、访客分析报表由这些上报汇总而成。
            访客打开页面时上报一次（`count=1`），离开页面或切到别的标签页时再上报一次（`count=0`），用来计算访问时长。
            说明见[访问统计与浏览量](https://docs.ujcms.com/seo/visit-statistics.html#二、统计数据怎样产生)的“统计数据怎样产生”一节。

            模板渲染的站点不需要直接调用：引入系统脚本 `/static/visit.js` 即可，它在浏览器里生成访客标识、取 CSRF 令牌，
            以 `POST ${api}/visit/{站点ID}` 上报（地址参数加表单形式，CSRF 令牌放在表单里），见下文的示例。
            前后端分离的网站、小程序不加载 `visit.js`，在访客一端调用这个接口，请求体是 JSON。

            - 匿名可以调用，不校验 CSRF 令牌。已登录时记下会员。
            - 必填 `url`、`si`、`uv`、`newVisitor`、`count`、`duration`，缺少时返回 400。不检查 `siteId` 对应的站点是否存在。
            - 成功时返回 200，响应体为空。User-Agent 被识别为爬虫的请求同样返回 200，但不记录。
            - IP、地域、设备、操作系统、浏览器取自发出请求的一方，所以要在访客的浏览器或小程序里调用，不要由服务器代为上报。
              程序前面有 Nginx、CDN 时要设置真实 IP，否则记到的都是代理的地址。
            - 页面地址去掉 `?` 和 `#` 及后面的部分，最长记 255 个字符。上报先放在内存里，大约每分钟写入数据库并汇总，报表一般要一两分钟后才看到。

            ## 接口调用示例

            ### 在主题里接入

            在每个页面都会包含的片段里加一行（默认主题写在 `snippets/js.html`），脚本自己完成上报，不需要再写代码：

            ```freemarker
            <script src="${ctx}/static/visit.js?v=${v}" data-api="${api}" data-site-id="${site.id?c}" data-consent="off" defer nonce="${csp_nonce!''}"></script>
            ```

            `data-consent` 为 `optional` 或 `required` 时先征求访客同意，见
            [访问统计与排行榜](https://docs.ujcms.com/theme/statistics.html#二、征求访客同意)的“征求访客同意”一节。

            ### 前后端分离的网站

            访客标识 `uv` 长期保存，访问编号 `si` 在一次访问内保持不变，两者都是随机正整数，以字符串传递：

            ```js
            const SITE_ID = '1'; // 换成实际的站点ID
            function randomId() {
              return String(Math.floor(Math.random() * Number.MAX_SAFE_INTEGER) + 1);
            }
            const isNew = !localStorage.getItem('uv');
            const uv = localStorage.getItem('uv') || randomId();
            localStorage.setItem('uv', uv);
            const si = sessionStorage.getItem('si') || randomId();
            sessionStorage.setItem('si', si);
            const entryUrl = sessionStorage.getItem('entryUrl') || location.href;
            sessionStorage.setItem('entryUrl', entryUrl);
            const newVisitor = sessionStorage.getItem('newVisitor') ?? String(isNew);
            sessionStorage.setItem('newVisitor', newVisitor);
            const start = Date.now();

            function report(count) {
              fetch(`/api/visit/${SITE_ID}`, {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                keepalive: true, // 离开页面时请求也能发出
                body: JSON.stringify({
                  url: location.href,
                  entryUrl,
                  referrer: document.referrer,
                  si,
                  uv,
                  newVisitor: newVisitor === 'true',
                  count,
                  duration: Math.floor((Date.now() - start) / 1000),
                }),
              }).catch(() => {});
            }

            report(1);
            document.addEventListener('visibilitychange', () => {
              if (document.visibilityState === 'hidden') report(0);
            });
            ```

            `duration` 是本次访问已持续的秒数，`visit.js` 按整次访问累计；上面的简化写法只算当前页面。
            前端与程序不在同一个域名时，要在 `ujcms.api-cors-allowed-origins` 中列出前端的来源。
            """)
    @PostMapping(API + "/visit/{siteId}")
    public void visit(@Parameter(description = "站点ID") @PathVariable Long siteId,
                      @RequestBody @Valid VisitParams params,
                      HttpServletRequest request) {
        doVisit(siteId, params, request);
    }

    @Operation(summary = "上报访问统计（模板用）。系统脚本 visit.js 调用，参数在地址里，CSRF 令牌在表单里")
    @PostMapping(FRONTEND_API + "/visit/{siteId}")
    public void visit(@Parameter(description = "站点ID") @PathVariable Long siteId,
                      @Parameter(description = "受访URL地址。即需要记录的访问地址。js中可以使用`document.location.href`获取") String url,
                      @Parameter(description = "入口地址。用户每次浏览网站，通常会浏览多个页面，第一个打开的页面即为入口页面") String entryUrl,
                      @Parameter(description = "来源页面。当前页面的上一个页面。js中可以使用`document.referrer`获取") String referrer,
                      @Parameter(description = "会话ID(Session ID)。可以在页面中使用随机数生成会话ID，同一个会话访问需确保会话ID相同。可将会话ID保存至cookie中，cookie会在关闭浏览器时清空数据") Long si,
                      @Parameter(description = "访客ID(Unique Visitor)。可以在页面中使用随机数生成访客ID，同一个访客访问需确保访客ID相同。可将访客ID数据保存在localstorage中，localstorage可永久保存数据") Long uv,
                      @Parameter(description = "是否新访客。如果用户是第一次访问网站，本次会话的所有访问都应为新访客访问") Boolean newVisitor,
                      @Parameter(description = "访问计数。正常访问为`1`，用于记录访问信息；关闭页面结束访问为`0`，用于记录访问结束时间，统计访问时长") Integer count,
                      @Parameter(description = "持续时间。本次访问会话的持续时间，从本次会话访问的第一个页面开始计算时间。单位：秒") Integer duration,
                      HttpServletRequest request) {
        VisitParams params = new VisitParams();
        params.setUrl(url);
        params.setEntryUrl(entryUrl);
        params.setReferrer(referrer);
        params.setSi(si);
        params.setUv(uv);
        params.setNewVisitor(newVisitor);
        params.setCount(count);
        params.setDuration(duration);
        doVisit(siteId, params, request);
    }

    private void doVisit(Long siteId, VisitParams params, HttpServletRequest request) {
        String host = UriComponentsBuilder.fromUriString(params.getUrl()).build().getHost();
        String source = VisitStat.SOURCE_DIRECT;
        String sourceType = VisitStat.SOURCE_DIRECT;
        String referrer = params.getReferrer();
        if (StringUtils.isNotBlank(referrer)) {
            UriComponents uriComp = UriComponentsBuilder.fromUriString(referrer).build();
            String referHost = StringUtils.lowerCase(uriComp.getHost());
            if (Strings.CS.equals(host, referHost)) {
                source = VisitStat.SOURCE_INNER;
                sourceType = VisitStat.SOURCE_INNER;
            } else {
                StringBuilder sourceBuff = new StringBuilder(uriComp.getScheme() + "://" + referHost);
                if (uriComp.getPort() != -1) {
                    sourceBuff.append(":").append(uriComp.getPort());
                }
                source = sourceBuff.toString();
                if (VisitStat.isSearchEngine(referHost)) {
                    sourceType = VisitStat.SOURCE_SEARCH;
                } else {
                    sourceType = VisitStat.SOURCE_OUTER;
                }
            }
        }

        String userAgentString = request.getHeader("user-agent");
        // 解析器是共用的一个：新建一个要读入并编译全部正则表达式，每次上报都新建的话比解析本身还慢得多
        Client client = userAgentString == null
                || userAgentString.length() > FrontendInterceptor.CACHED_USER_AGENT_MAX_LENGTH
                ? uaParser.parse(userAgentString) : clients.get(userAgentString, uaParser::parse);
        String browser = client.userAgent.family;
        String os = client.os.family;
        String device = client.device.family;
        
        // 不统计机器人访问的数据
        if ("Bot".equals(device) || "Spider".equals(device) || "Crawler".equals(device)) {
            return;
        }
        
        String ip = Servlets.getRemoteAddr(request, props.getIpProxyDepth());
        Region region = ipSeeker.find(ip);

        VisitLog bean = new VisitLog();
        bean.setSiteId(siteId);
        bean.setUserId(Optional.ofNullable(Contexts.findCurrentUser()).map(User::getId).orElse(ANONYMOUS_ID));
        bean.setUrl(pageAddress(params.getUrl()));
        bean.setEntryUrl(pageAddress(params.getEntryUrl()));
        bean.setSource(source);
        bean.setSourceType(sourceType);
        bean.setCountry(region.getCountry());
        bean.setProvince(region.getProvince());
        bean.setDevice(device);
        bean.setOs(os);
        bean.setBrowser(browser);
        bean.setUserAgent(StringUtils.substring(userAgentString, 0, 255));
        bean.setCount(params.getCount());
        bean.setSi(params.getSi());
        bean.setUv(params.getUv());
        bean.setIp(ip);
        bean.setDuration(params.getDuration());
        bean.setNewVisitor(params.getNewVisitor());
        service.cacheVisitLog(bean);
    }

    /**
     * 页面地址：去掉 # 及后面的锚点、? 及后面的参数，最长 255 个字符。/article/1#comments 与 /article/1 是同一个页面
     */
    @Nullable
    static String pageAddress(@Nullable String url) {
        return StringUtils.substring(StringUtils.substringBefore(StringUtils.substringBefore(url, "#"), "?"), 0, 255);
    }

    @Schema(name = "VisitController.VisitParams", description = "访问统计参数")
    public static class VisitParams implements Serializable {
        private static final long serialVersionUID = 1L;
        /**
         * 受访URL地址。即需要记录的访问地址。js中可以使用`document.location.href`获取
         */
        @NotEmpty
        private String url;
        /**
         * 入口地址。用户每次浏览网站，通常会浏览多个页面，第一个打开的页面即为入口页面
         */
        private String entryUrl;
        /**
         * 来源页面。当前页面的上一个页面。js中可以使用`document.referrer`获取
         */
        private String referrer;
        /**
         * 会话ID(Session ID)。可以在页面中使用随机数生成会话ID，同一个会话访问需确保会话ID相同
         */
        @NotNull
        private Long si;
        /**
         * 访客ID(Unique Visitor)。可以在页面中使用随机数生成访客ID，同一个访客访问需确保访客ID相同
         */
        @NotNull
        private Long uv;
        /**
         * 是否新访客。如果用户是第一次访问网站，本次会话的所有访问都应为新访客访问
         */
        @NotNull
        private Boolean newVisitor;
        /**
         * 访问计数。正常访问为`1`，关闭页面结束访问为`0`
         */
        @NotNull
        private Integer count;
        /**
         * 持续时间。本次访问会话的持续时间，从本次会话访问的第一个页面开始计算时间。单位：秒
         */
        @NotNull
        private Integer duration;

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
        }

        public String getEntryUrl() {
            return entryUrl;
        }

        public void setEntryUrl(String entryUrl) {
            this.entryUrl = entryUrl;
        }

        public String getReferrer() {
            return referrer;
        }

        public void setReferrer(String referrer) {
            this.referrer = referrer;
        }

        public Long getSi() {
            return si;
        }

        public void setSi(Long si) {
            this.si = si;
        }

        public Long getUv() {
            return uv;
        }

        public void setUv(Long uv) {
            this.uv = uv;
        }

        public Boolean getNewVisitor() {
            return newVisitor;
        }

        public void setNewVisitor(Boolean newVisitor) {
            this.newVisitor = newVisitor;
        }

        public Integer getCount() {
            return count;
        }

        public void setCount(Integer count) {
            this.count = count;
        }

        public Integer getDuration() {
            return duration;
        }

        public void setDuration(Integer duration) {
            this.duration = duration;
        }
    }

}
