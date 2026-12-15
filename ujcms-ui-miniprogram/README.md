# ujcms-ui-miniprogram

UJCMS 原生微信小程序，功能对应 `ujcms-ui-ssr-vue` 示例站点，直接调用同一套 `/api/**` 公共 REST API。使用原生 JavaScript、WXML、WXSS，无需 Nuxt 服务或专用后端接口。

项目配置默认使用官方占位 AppID `touristappid`（游客模式），请替换为你自己的 AppID；个人 AppID 保存于不入库的 `project.private.config.json`。此处的“类似 SSR”指**功能对应**：小程序在微信内渲染原生页面，不执行 Nuxt SSR，也不提供浏览器 HTML 的 SEO 能力。

## 开始使用

需要 Node.js 22+、微信开发者工具，以及已启动且带演示数据的 UJCMS 后端。

```bash
cd ujcms-ui-miniprogram
npm ci
npm run build
```

1. 在微信开发者工具中导入 **`ujcms-ui-miniprogram` 目录**，不要单独导入 `miniprogram` 子目录。仓库默认使用占位 AppID `touristappid`（游客模式，不能预览、真机调试和上传）；导入后在「详情 → 基本信息」改为自己的 AppID，工具会写入被 git 忽略的 `project.private.config.json`，不会改动入库配置。
2. 编辑 `miniprogram/config.js`：默认后端为 `http://localhost:8080`，适用于后端与开发者工具在同一台电脑上运行。真机调试时将 `apiBase` 改为手机可访问的后端地址；使用局域网地址时，请按后端电脑的实际 IP 配置，不要使用 `localhost`。站点 ID 为 `1`，首页栏目别名为 `news`。没有此栏目的站点可修改别名，或设为空字符串以列出全站文章。ID 均作为字符串使用。
3. 本地 HTTP 调试时，在开发者工具的「详情 → 本地设置」中勾选「不校验合法域名、web-view（业务域名）、TLS 版本以及 HTTPS 证书」。提交的项目配置默认保留域名校验开启。
4. 修改接口地址或本地设置后，点击「编译」以重新加载配置；如果仍报旧的 `localhost` 地址，清除编译缓存后重新编译，并确认导入的是当前项目目录。底部导航为首页、栏目、留言、我的。会员功能使用 **UJCMS 账号**，并非微信一键登录；无需 AppSecret。

构建仅生成 `miniprogram/vendor/sm2.js` 及其第三方许可证文件。生成文件不入库，拉取项目后必须先构建；不需要使用开发者工具的「构建 npm」。源码变更由开发者工具直接编译。

真机不能通过 `localhost` 连接电脑。真机及上线环境需将 `apiBase` 改为可访问的 HTTPS 后端，在所用 AppID 的小程序管理后台配置 `request` 合法域名和附件的 `downloadFile` 合法域名，并确认 CMS 返回的图片、视频等资源地址可访问。所用 AppID 的预览、真机调试和上传要求当前微信账号具备相应权限。

## 功能

| 页面 | 能力                                                                                           |
| ---- | ---------------------------------------------------------------------------------------------- |
| 首页 | 站点名称、焦点轮播、栏目入口、最新文章分页、热门阅读、站点访问统计展示、分享                   |
| 栏目 | 导航、子栏目、栏目文章排序与分页、字典字段筛选、单页正文、首个子栏目跳转、外链复制             |
| 文章 | 正文、来源、作者、日期、阅读数、视频、音频、图片预览、文档与附件、标签、上下篇、相关文章、分享 |
| 搜索 | 关键词、栏目、起止日期、快捷日期范围、命中高亮、分页                                           |
| 留言 | 类别及回复状态筛选、公开留言详情、管理员回复、提交表单、公开开关、登录要求和审核提示           |
| 会员 | 登录、退出、持久会话、令牌刷新、图形验证码、强制改密、双因子验证（短信或动态口令）             |
| 注册 | 注册开关、用户名与密码规则、重名预检、无需审核／人工审核／邮箱验证／短信验证模式               |

留言开关、登录要求、注册规则、审核方式均由后端决定。邮箱、短信验证的注册方式需要站点已配置相应发送服务。双因子登录只对能进入后台的账号生效：验证方式为短信验证码时同样需要短信服务；为动态口令时不需要发送服务，但账号须先登录一次控制台、按提示用验证器 App 登记，未登记的在小程序登录会被拒绝。字符验证码使用后端允许的 `GET /api/captcha?type=char`，不加载浏览器 CAPTCHA 脚本，不绕过验证。

小程序与网页的呈现差异：

- 正文用原生 `rich-text` 渲染。后端负责 HTML 清洗；前端适配图片路径和宽度。网页脚本、iframe、正文内的网页交互及任意主题 CSS 不会执行。
- 外部站点链接复制到剪贴板；没有通用 `web-view` 页面，因此不依赖业务域名认证。正文中的超链接受 `rich-text` 自身能力限制。
- PDF、Office 附件下载后用 `wx.openDocument` 预览；其他格式复制下载链接。视频、音频、图库使用微信原生能力。
- 网站桌面侧栏和页脚按移动端布局整合；不包含浏览器专属的 RSS、sitemap 页面或 SEO 标签。

## 会话和请求

- 公共内容不附带会员令牌；`/user/me` 和留言提交使用 Bearer 令牌。会话按后端地址和站点隔离，存于小程序本地存储；页面 `data` 不包含令牌。
- 使用后端原生客户端模式 `browser: false`（闲置 30 天内不必重新登录）。令牌是不透明的字符串，不解析。每个刷新令牌只能用一次：并发的 401 合并成一次刷新，刷新后两个令牌一起替换。只有服务器明确答复这次登录已经结束（刷新接口的 `status` 不为 `0`）才清除会话并要求重新登录；网络失败、HTTP 5xx 保留当前会话。退出只结束本机这一次登录，并立即清除本机状态。
- 登录被要求先修改密码（状态 `1010`、`1011`）时，登录接口给出修改密码凭据 `changeToken`：只提交它和新密码，不再提交原密码。凭据只放在页面实例上，不进 `data`。
- 密码按现有 UJCMS 契约使用 SM2 C1C3C2 + `04` 前缀 + Base64。构建时替换 `sm-crypto` 的浏览器随机源，使用 `wx.getRandomValues` 为每次加密提供新随机字节，不依赖 DOM 或 Node.js 的 `crypto`。生产传输仍使用 HTTPS。
- 分页保留失败页码以便重试，合并列表时按字符串 ID 去重，切换筛选条件后忽略旧请求。内容请求不持久缓存；下拉刷新重新取数。

## 检查与测试

```bash
# 构建、配置与 JS 检查、官方 WXML/WXSS 编译、自动化回归测试
npm test

# 对已启动的演示后端运行真实 API 冒烟测试
npm run test:api

# 增加真实登录、令牌刷新、退出测试（会产生登录日志）
UJCMS_TEST_MEMBER=1 npm run test:api
```

API 测试可设置 `UJCMS_API_BASE`、`UJCMS_SITE_ID`。会员测试默认使用仓库文档的演示账号 `admin` / `password`，可用 `UJCMS_TEST_USER`、`UJCMS_TEST_PASS` 覆盖；这些参数只属于 Node.js 测试进程，不会打包进小程序。验证码已触发时真实登录测试会明确跳过，需在开发者工具内手动完成。内容冒烟测试要求演示站有 `news` 栏目、文章及已开启的留言板。

测试涵盖真实内容 API、原生页面控制器、SM2 加解密互操作、无浏览器加密运行环境、并发令牌刷新、退出竞态、分页竞态、登录与注册分支，以及留言失败重试。注册、短信发送、改密和留言写入使用模拟响应，避免自动测试修改演示数据；真实文章详情测试会增加一次阅读数。

`miniprogram-compiler` 使用微信发布的独立 WXML/WXSS 编译器，能检查模板和样式语法，但不能替代当前开发者工具、微信基础库或真机。交付环境未安装开发者工具，因此尚未验证该 AppID 的预览权限及真机呈现。导入后建议检查：轮播与分页、栏目筛选、富文本和媒体、搜索、登录／退出、验证码、留言提交与分享；有配置短信服务时再检查短信流程。

## 目录

```text
miniprogram/
  config.js       后端地址、站点和首页栏目配置
  app.*           应用启动、页面注册、导航和共享样式
  pages/          11 个原生页面
  components/     文章列表、加载状态、字符验证码
  utils/          请求、会话、内容适配、导航、分页、密码加密
  vendor/         构建生成的 SM2 文件与许可证（不入库）
crypto/           小程序安全随机源与加密构建入口
scripts/          构建和原生编译检查
tests/            回归测试、API 冒烟测试和 wx 测试适配器
```

## 许可证

本目录的代码按 MIT 协议授权，许可证全文见同目录的 `LICENSE`，可以在此基础上开发、发布自己的小程序。构建时打包进 `miniprogram/vendor/sm2.js` 的第三方组件（sm-crypto、jsbn）按各自的许可证授权，许可证文本由构建写入 `miniprogram/vendor/THIRD_PARTY_LICENSES.txt`。小程序调用的 UJCMS 程序不在 MIT 授权范围内，按其自身的许可证授权。

微信参考文档：[项目配置](https://developers.weixin.qq.com/miniprogram/dev/devtools/projectconfig.html)、[网络请求](https://developers.weixin.qq.com/miniprogram/dev/framework/ability/network.html)、[rich-text](https://developers.weixin.qq.com/miniprogram/dev/component/rich-text.html)、[安全随机数](https://developers.weixin.qq.com/miniprogram/dev/api/device/crypto/wx.getRandomValues.html)、[文档预览](https://developers.weixin.qq.com/miniprogram/dev/api/file/wx.openDocument.html)。
