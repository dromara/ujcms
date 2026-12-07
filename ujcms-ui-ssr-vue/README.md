# ujcms-ui-ssr-vue

UJCMS 前后端分离（Headless）示例站点，基于 Nuxt 4 + Vue 3.5 + TypeScript + Tailwind CSS v4。

## 项目简介

UJCMS 前台默认采用 FreeMarker 模板渲染，主题、模板市场、可视化编排与静态化均以此为基础。

本项目演示另一种架构：前台基于 Nuxt 独立开发与部署，数据全部来自 UJCMS 公共 REST API（`/api/**`）。

主要特点：

- **内容与互动页面**：首页、栏目页、文章页、搜索页，以及留言列表、详情、提交、登录和注册。
- **只使用公共 API**：调用的接口与移动 App、小程序完全相同，后端没有为本项目提供任何专用接口。
- **服务端渲染（SSR）**：页面在服务端生成 HTML，对搜索引擎友好。

如果你的网站需要前后端分离，可以把本项目作为起点，再按自己的需求扩展。

## 环境要求

- Node.js `>=22.13.0`（或 `^20.19.0`）
- pnpm
- 一个已启动的 UJCMS 后端，默认地址为 `http://localhost:8080`

## 快速开始

```bash
pnpm install
pnpm dev
```

启动后访问 <http://localhost:3000>。

## 常用命令

| 命令             | 说明                                                         |
| ---------------- | ------------------------------------------------------------ |
| `pnpm dev`       | 启动开发服务器（端口 3000）                                  |
| `pnpm build`     | 生产环境构建，产物输出到 `.output` 目录                      |
| `pnpm start`     | 运行构建产物                                                 |
| `pnpm typecheck` | TypeScript 类型检查                                          |
| `pnpm lint`      | 代码检查（ESLint + Prettier）                                |
| `pnpm lint:fix`  | 自动修复代码风格问题                                         |
| `pnpm test:e2e`  | 冒烟测试（会自动构建并启动本项目，后端需已启动且有演示数据） |

## 配置后端地址

后端地址通过环境变量 `UJCMS_API_BASE` 指定，默认为 `http://localhost:8080`：

```bash
UJCMS_API_BASE=https://demo.ujcms.com pnpm dev
```

该变量在运行时读取，因此对构建产物同样有效，无需重新构建：

```bash
UJCMS_API_BASE=https://demo.ujcms.com pnpm start
```

## 请求是如何转发的

Nuxt 只负责渲染页面，以下路径会原样代理到 UJCMS 后端（配置见 `nuxt.config.ts`）：

| 路径                             | 内容                 |
| -------------------------------- | -------------------- |
| `/api/**`                        | 公共 REST API        |
| `/static/captcha.js`             | 后端共用人机验证组件 |
| `/uploads/**`                    | 上传的图片、附件     |
| `/download-file/**`              | 文件下载             |
| `/rss`                           | RSS 订阅             |
| `/sitemap.xml`、`/sitemap-*.xml` | 站点地图             |

取数分两种情况：

- **服务端渲染时**：Nuxt 服务端直接请求后端（`UJCMS_API_BASE`）。
- **浏览器中**：请求相对路径 `/api/**`，由 Nuxt 转发到后端（`server/routes/api`），不存在跨域问题。管理后台的接口（`/api/backend/**`）和控制台的登录接口（`/api/auth/console/**`）不转发，返回 404：本站是面向访客的前台，控制台由后端自己提供。

会员请求通过 Nuxt 的 `/member-api/**` 白名单网关调用同一套后端公共 API。访问令牌和刷新令牌保存于 HttpOnly、SameSite=Lax 会话 Cookie 中，不进入页面脚本、localStorage 或 SSR 数据；HTTPS 下使用 Secure Cookie，名称带 `__Host-` 前缀（同一主域的其它子域名写不进、盖不掉）。网关校验写请求的来源和 JSON Content-Type，并在访问令牌失效时用刷新令牌换一对新的再重试：每个刷新令牌只能用一次，换来的两个令牌一起写回 Cookie。只有后端明确答复这次登录已经结束，网关才清除 Cookie；后端重启、网络不通时保留，恢复后登录状态仍在。退出只结束这一次登录。SSR 获取当前用户时会把刷新后的 Cookie 传给浏览器，带会员状态的页面禁止共享缓存。

登录被要求先修改密码时，后端给出的修改密码凭据同样只放在 HttpOnly Cookie 里（10 分钟），页面只提交新密码。

### 访客的 IP 地址

后端按访客的 IP 限制登录尝试、短信发送和人机验证的次数，登录日志和登录会话里也记着它。经本站转发的请求在后端看来都来自 Nuxt 服务器，所以转发时（`server/utils/backend.ts`）把对端地址追加到 `X-Forwarded-For`，并带上浏览器的 `User-Agent`。**后端必须相应设置 `ujcms.ip-proxy-depth`**：浏览器直接访问 Nuxt 时设为 `1`，Nuxt 前面还有一层反向代理（Nginx）时设为 `2`，依此类推。不设置的话，所有访客共用一个 IP：一个人连续输错密码，所有人都会被要求输入验证码甚至暂时不能登录。

## 留言与会员

- `/message-board`：按回复状态、类别筛选，分页查看公开且已审核的留言。
- `/message-board/:id`：留言正文与管理员回复。
- `/message-board/create`（兼容 `/message-board/form`）：按站点设置要求登录，支持公开或非公开留言、联系人信息、人机验证与提交反馈。
- `/login`、`/register`：SM2 密码加密、登录后的站内返回地址、注册开关与用户名/密码规则。注册支持人机验证、人工审核、邮箱和短信验证；登录支持验证码、强制改密及双因子验证（短信验证码或动态口令）。
- 页头展示会员名称和退出按钮；刷新页面保留登录状态。

注册邮箱/短信模式需先在后端配置相应发送服务。双因子登录只对能进入后台的账号生效：验证方式为短信验证码时同样需要短信服务；为动态口令时不需要发送服务，但账号须先登录一次控制台、按提示用验证器 App 登记，未登记的在本站登录会被拒绝。留言开关、登录要求和审核规则均由后端控制。

会员回归测试使用演示账号 `admin` / `password`，可通过 `UJCMS_ADMIN_USER`、`UJCMS_ADMIN_PASS` 覆盖。测试验证真实登录、令牌刷新（每个刷新令牌只用一次）、退出，以及后台接口不经本站转发；注册、留言写入和强制改密使用模拟响应，避免修改演示数据。若本地 3000 端口已有开发服务器，可使用 `UJCMS_E2E_REUSE_SERVER=1 pnpm test:e2e`；也可设置 `UJCMS_E2E_PORT=3100` 在独立端口运行构建测试。

## 目录结构

```
app/
  pages/          首页、栏目、文章、搜索、留言板、登录与注册页面
  components/     组件：页头、页脚、导航，以及文章、栏目、搜索相关的展示组件
  layouts/        页面布局
  api/            接口请求封装（http.ts 是统一的 fetch 封装）
  composables/    useSessionState（站点配置）、useMember（会员状态）
  utils/          格式化、分页等工具函数
server/
  routes/         member-api：会员操作与 HttpOnly 会话网关；api：把 /api/** 转发到后端（不含后台接口）
  utils/          backend：后端地址、转发时附带的访客地址和 User-Agent
  middleware/     spring-passthrough：代理 /sitemap-article.xml、/sitemap-article-{n}.xml
shared/types/     后端 API 响应的 TypeScript 类型
tests/e2e/        冒烟测试（Playwright）
```

## 缓存与静态化

- **不做跨请求缓存**：每次访问都会向后端请求最新数据，后台修改内容后，刷新页面即可看到。
- **不做预渲染**：如果需要生成静态页面，请使用 FreeMarker 模板的静态化功能。

访问量较大的站点，建议自行在前面加上 CDN 或反向代理缓存。
