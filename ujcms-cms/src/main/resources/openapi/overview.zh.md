## 地址与站点

每个接口的地址都以站点的地址为前缀，如 `https://www.example.com/api/channel`；程序部署在上下文路径下时再加上该路径，
如 `https://www.example.com/cms/api/channel`。

大多数接口同时提供两个地址，功能相同，只是识别用户的方式不同：

| 地址 | 识别用户 | 写请求的 CSRF 令牌 | 用在哪里 |
|---|---|---|---|
| `/api/…` | 请求头 `Authorization: Bearer <访问令牌>`，不使用会话 | 不需要 | 小程序、App、部署在其他域名的独立前端，以及服务器之间的调用 |
| `/frontend/…` | 前台登录的会话（Cookie） | `POST`、`PUT`、`DELETE` 需要 | 主题模板里的脚本。模板变量 `${api}` 就是这个前缀 |

本文档按 `/api/…` 书写；在主题里调用时把 `/api` 换成 `${api}`，如 `${api}/article/page`。

接口要知道是哪个站点的数据：

- 带 `siteId` 参数的接口按参数取站点，站点不存在时返回 404；
- 不带 `siteId` 时按请求的域名找站点，找不到就用默认站点。前后端分离的前端与程序不在同一个域名时，请求的域名就是程序的域名，
  多站点的数据要写 `siteId` 区分；
- 站点已关闭时返回 503。

## 登录与令牌

不登录也能调用的接口，页面里标着“匿名可以调用”。需要登录的接口，标题下方写着“需登录”，未登录时返回 401。

小程序、App 和独立前端用访问令牌登录，过程如下：

1. 取 SM2 公钥：[获取客户端SM2加密公钥](https://docs.ujcms.com/api-docs/get-env-client-public-key.html)，返回十六进制的公钥文本。
2. 用公钥加密密码。密码不能明文提交，加密的写法见[密码加密](https://docs.ujcms.com/develop/password-encryption.html#二、传输)的“传输”一节。
3. 登录：[登录](https://docs.ujcms.com/api-docs/post-auth-jwt-login.html)，返回访问令牌 `accessToken` 和刷新令牌 `refreshToken`。
4. 之后的请求在请求头带 `Authorization: Bearer <访问令牌>`。
5. 访问令牌过期（接口返回 401）后，用刷新令牌换一对新的：[刷新令牌](https://docs.ujcms.com/api-docs/post-auth-jwt-refresh-token.html)，
   两个令牌都换成返回的新值，再重试原来的请求。
6. 退出：[退出登录](https://docs.ujcms.com/api-docs/post-auth-jwt-logout.html)，只结束这一次登录，同一账号在别的设备上的登录不受影响。

关于这两个令牌：

- 令牌是不透明的字符串，不要解析它的内容，原样保存、原样提交。每一次登录在服务器上有一条记录，令牌只是指向它：
  退出、修改密码、管理员强制下线、长时间不用之后，令牌立即失效。
- 每个刷新令牌只能用一次，刷新后旧的作废；已经作废的刷新令牌再被提交，这次登录会被结束。所以同时有几个请求返回 401 时只刷新一次，
  刷新之后把两个令牌都保存下来。
- 只在服务器明确答复“这次登录已经结束”（刷新接口返回的 `status` 不为 `0`）时删除本地令牌。网络不通、HTTP 5xx 是暂时的故障，
  令牌仍然有效。
- 带了 `Authorization` 而令牌无效或已过期时，任何接口都返回 401，匿名可以调用的接口也是这样。不想以登录身份调用时不要带这个请求头。
- 访问令牌只用于本文档里的接口。管理后台的接口（`/api/backend/…`）不接受它，有后台角色的账号也一样：后台只能在控制台里登录。
- 浏览器里的独立前端不要把令牌放在页面脚本读得到的地方（`localStorage`、普通 Cookie）：由前端自己的服务器保存令牌、
  向浏览器发一个 `HttpOnly` 的 Cookie，页面只与自己的服务器通信。随程序提供的 Nuxt 示例站点就是这样做的。

需要人机验证、双因子登录、须先修改密码等情形，见登录接口的说明，以及
[会员注册与会员中心](https://docs.ujcms.com/users/member.html#前后端分离的网站和-app)的“前后端分离的网站和 App”一节。

主题模板里的脚本不用令牌：用 `${api}` 调用，访客在前台的登录状态直接有效。

各接口写的“未登录返回 401”指 `/api/…`。经 `/frontend/…`（模板里的 `${api}`）调用需要登录的接口时，未登录不返回 401，
而是 302 跳转到登录页 `/login`：浏览器的 `fetch` 会跟着跳转，拿到的是登录页的 HTML（状态 200，`response.redirected` 为 `true`），
直接 `response.json()` 会出错。所以模板里的脚本先判断访客有没有登录，再调用这些接口：

```freemarker
<script nonce="${csp_nonce!''}">
  // 静态页按游客生成，模板变量 user 恒为空，登录状态要在浏览器里问：未登录时返回 {}
  fetch('${api}/user/me', { credentials: 'include' })
    .then(response => response.json())
    .then(me => {
      if (!me.id) return; // 未登录：显示“登录”链接，不调用需要登录的接口
      fetch('${api}/notification/unread-count', { credentials: 'include' })
        .then(response => response.json())
        .then(count => { document.getElementById('unread').textContent = count; });
    });
</script>
```

默认主题的 `window.currentMember()`（`assets/js/theme.js`）就是这样做的。

## CSRF 令牌

`/frontend/…`（模板里的 `${api}`）的写请求要带 CSRF 令牌，没带或不对时返回 403。令牌可以从模板变量 `_csrf` 取，
也可以请求 `${api}/env/csrf` 现取；以请求头 `X-CSRF-TOKEN` 发送。默认主题的写法：

```freemarker
<script nonce="${csp_nonce!''}">
  async function favorite() {
    await window.fetchCsrf();
    await window.request('POST', '${api}/favorite', { articleId: '${article.id?c}' });
  }
</script>
```

不用默认主题的函数时，自己取令牌、放进请求头：

```js
const csrf = await fetch('/frontend/env/csrf', { credentials: 'include' }).then(r => r.json());
await fetch('/frontend/favorite', {
  method: 'POST',
  credentials: 'include',
  headers: { 'Content-Type': 'application/json', [csrf.headerName]: csrf.token },
  body: JSON.stringify({ articleId: '1234567890123456789' }),
});
```

`/api/…` 不校验 CSRF 令牌。详细规则见[前台表单与 AJAX 的 CSRF 令牌](https://docs.ujcms.com/theme/csrf.html#四、ajax-提交)的“AJAX 提交”一节。

## 数据格式

- 请求体和响应体都是 JSON（上传文件的接口除外，用 `multipart/form-data`）。请求体以 `Content-Type: application/json` 发送。
- **ID 和长整数是字符串。** 文章、栏目等数据的 ID 是 19 位的整数，超出了 JavaScript 数字能精确表示的范围，接口一律以字符串返回，
  如 `"id": "1876543210987654321"`；浏览次数等长整数同样是字符串。提交时也写成字符串，见
  [主键生成](https://docs.ujcms.com/develop/primary-key.html#四、接口中的-id-是字符串)的“接口中的 ID 是字符串”一节。
- 日期时间以 ISO 8601 格式返回，带时区，如 `"2026-11-19T10:30:00+08:00"`。查询参数里的日期写成 `2026-11-19` 或
  `2026-11-19 10:30:00`。
- 布尔参数写 `true` 或 `false`。可以取多个值的参数用英文逗号分隔，如 `channelId=23,5,89`。
- 返回单个对象的接口，对象不存在时多数返回 404；个别接口返回 200 和空的响应体，各接口的说明里写明。

## 列表、分页与排序

同一种数据通常有两个接口：列表接口（如 `GET /api/article`）用 `offset`、`limit` 控制条数，返回数组；分页接口
（如 `GET /api/article/page`）用 `page`、`pageSize`，返回分页结果：

```json
{
  "content": [ { "id": "1876543210987654321", "title": "…" } ],
  "page": { "size": "10", "number": "0", "totalElements": "47", "totalPages": "5" }
}
```

- `page` 从 1 算起，返回的 `page.number` 却从 0 算起；`page.totalElements` 是总条数，`page.totalPages` 是总页数，都是字符串。
- `limit`、`pageSize` 最大 1000。列表接口不写 `limit` 时，文章列表取 20 条，其它列表一般取 1000 条。
- 多数列表接口接受 `orderBy` 排序（如 `publishDate_desc,id_desc`）和 `Q_` 开头的查询条件（如按自定义字段筛选文章），
  公开接口不能按密码、手机号等敏感字段筛选或排序，否则返回 400。

各参数的默认值、上限和写法见[模板标签与 API 的通用参数](https://docs.ujcms.com/theme/tags-and-api-params.html#一、列表标签与分页标签)。

## 错误与状态码

| 状态码 | 含义 |
|---|---|
| 200 | 成功 |
| 400 | 参数不对：格式错误、取值超出范围、查询条件或排序字段不允许，以及操作过于频繁、超过每日次数等，`message` 写明原因 |
| 401 | 需要登录而没有登录，或访问令牌无效、已过期 |
| 403 | 已登录但没有权限（如会员所在的用户组不能浏览这个栏目），或 `/frontend/…` 的写请求没带 CSRF 令牌 |
| 404 | 数据不存在、不公开，或功能没有开启（如站点没有开放投稿） |
| 409 | 与另一个正在进行的操作冲突，或要保存的数据已经存在（如两个请求同时提交了相同的数据）。按 `message` 的提示重试，或刷新后再提交 |
| 500 | 服务器出错。响应里有错误编号 `errorId`，管理员凭它在服务器日志中查找原因 |
| 503 | 站点已关闭 |

出错时响应体是 JSON，`status` 是状态码，`message` 是提示文字，可以直接显示给访客，`exception` 是出错的类名，供排查：

```json
{
  "timestamp": "2026-11-19T15:42:09.144+00:00",
  "status": 400,
  "error": "Bad Request",
  "exception": "com.ujcms.common.web.exception.Http400Exception",
  "message": "Unknown query field: nope_desc",
  "path": "/api/channel"
}
```

## 跨域调用

前端部署在另一个域名、由浏览器直接请求 `/api/…` 时属于跨域调用，程序默认不允许。在配置文件里用 `ujcms.api-cors-allowed-origins`
列出前端的来源，如 `https://app.example.com`，见[配置文件参考](https://docs.ujcms.com/ops/configuration.html#_3-8-安全与合规)的
“安全与合规”一节。`/frontend/…` 不开放跨域。前端与程序使用同一个域名，或由前端的服务器转发 `/api`，不需要这项设置。

## 标签与接口

取数据的接口大多对应一个模板标签，标题里下划线后面的英文名就是标签名：“栏目列表_ChannelList”对应 `[@ChannelList]`。
标签的参数名与接口的查询参数相同，用驼峰写法；循环变量拿到的数据与接口返回的 JSON 基本一致。各接口页的“标签使用示例”给出常用写法，
示例是模板的片段，所在的模板文件要有转义块 `[#escape x as (x)!?html]`，见
[模板编写](https://docs.ujcms.com/theme/theme-templates.html#五、每个文件都要声明转义)的“每个文件都要声明转义”一节。

标签与接口有几处不同：

- 标签由主题作者编写，系统按模板写的参数原样取数：能取草稿等其它状态的数据，查询条件和排序不受敏感字段的限制；接口只给公开的数据。
- 标签不写 `limit` 时最多取 1000 条，文章列表接口不写时取 20 条。
- 按 ID 取单个对象的标签（`Article`、`Channel`）不检查浏览权限，接口检查。

完整的对照见[用标签取数据](https://docs.ujcms.com/theme/data-tags.html#四、标签与公开接口的区别)的“标签与公开接口的区别”一节。

商业版的标签只在相应版本中存在。各版本都会渲染的模板（首页、侧栏面板等）里用到它们时，要放在版本判断里，
否则在较低的版本中整个页面会出错：

```freemarker
[#if config.commercialTier gte 2]
  [@TopicList limit='5'; topics]
    [#list topics as bean]<a href="${bean.url}">${bean.name}</a>[/#list]
  [/@TopicList]
[/#if]
```

`config.commercialTier` 是当前的版本：0 社区版、1 基础版、2 标准版、3 高级版、4 旗舰版。

## 没有对应接口的标签与函数

以下标签和函数只在模板里使用，没有对应的接口：

| 名称 | 用途 | 说明 |
|---|---|---|
| `[@A]` | 输出文章、栏目等对象的链接，可截断标题、指定打开方式 | [模板标签与 API 的通用参数](https://docs.ujcms.com/theme/tags-and-api-params.html#六、-a-标签)的“[@A] 标签”一节 |
| `[@region]` | 渲染页面上可在可视化构建器中编排的区域 | [组件、区域与演示数据](https://docs.ujcms.com/theme/theme-components.html) |
| `format()` | 格式化日期时间，如 `${format(article.publishDate, 'yyyy-MM-dd')}` | [模板函数与内置函数](https://docs.ujcms.com/theme/functions.html#一、ujcms-提供的函数)的“UJCMS 提供的函数”一节 |
| `substring()` | 按显示宽度截断文字 | 同上 |
| `bbcode()` | 把留言、信件等纯文本转成 HTML | 同上 |
| `paging()` | 生成第 N 页的地址 | 同上 |
| `addParam()` | 生成筛选链接 | 同上 |

全局变量（`site`、`user`、`config`、`dy`、`api` 等）见[全局变量与页面变量](https://docs.ujcms.com/theme/template-variables.html#一、全局变量一览)的“全局变量一览”一节。
