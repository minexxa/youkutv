# 优酷TV（YoukuTV）

Android TV 端第三方优酷客户端。**使用自己登录的账号、在自己账号权限内观看视频，不破解 VIP**——登录态来自用户本人扫码，播放清晰度跟随账号。

> ⚠️ 免责声明：本项目仅供学习研究，访问优酷数据属灰色地带（违反平台用户协议），请勿分发、勿商用。异常请求可能触发优酷风控导致账号受限。

## 工程结构

```
app/src/main/java/com/youku/tv/
├── App.kt                          # Application 入口
├── data/
│   ├── model/Models.kt             # VideoCard / VideoDetail / Episode
│   ├── db/AppDatabase.kt           # Room：收藏 + 历史（含断点续播）
│   ├── remote/Http.kt              # OkHttp 统一客户端（UA/Referer/Cookie/限频）
│   ├── remote/MtopSigner.kt        # mtop H5 签名（握手取 token + md5 sign，appKey 24679788）
│   └── repo/YoukuRepository.kt     # 爬取层：分类/搜索/详情/分集（防御式解析）
├── auth/
│   ├── SessionManager.kt           # 登录态持久化（原生 Cookie + WebView 同步）
│   └── QrLoginHelper.kt            # 扫码登录（lgToken 轮询）
├── playback/
│   ├── PlayUrlResolver.kt          # 通道1：原生解析 m3u8（带登录 Cookie）
│   ├── PlaybackActivity.kt         # Media3/ExoPlayer 播放，失败自动降级
│   └── WebPlayerActivity.kt        # 通道2：WebView 官方 H5 播放页兜底
└── ui/
    ├── HomeActivity.kt             # Leanback 首页（分类海报墙）
    ├── SearchActivity.kt           # 搜索（软键盘输入 + 防抖）
    ├── DetailsActivity.kt          # 详情 + 剧集列表 + 收藏
    ├── LoginActivity.kt            # 扫码登录（原生二维码界面）
    └── WebLoginActivity.kt         # 备用网页登录
```

## 构建运行

1. 用 Android Studio（Hedgehog 及以上）打开 `YoukuTV/`；
2. Android SDK 34 + JDK 17；
3. 真机/模拟器安装：`./gradlew installDebug`，或 Android Studio 直接 Run。

## 数据层适配记录（2026-12）

优酷前端已改版，旧抓取逻辑会返回空列表。当前实现按实测页面结构重写：

| 项 | 旧实现（失效） | 新实现 |
|---|---|---|
| 分类入口 | `list.youku.com/category/page?params=...`（302 回首页） | `www.youku.com/ku/<pathName>`（取自页面 `navList`） |
| 搜索入口 | `search.youku.com/search/video?keywords=`（302 回首页） | `search.youku.com/search_video?keyword=` |
| 卡片提取 | DOM 里 `a[href*="v_show/id_"]`（新页面 0 命中） | SSR `window.__INITIAL_DATA__` 递归提取 `previewInfo.videoId` / `videoId` |
| JSON 解析 | 直接 `JSONObject` | 先把非标准 `undefined` 归一化为 `null`（否则 org.json 抛错） |
| 详情解析 | 全树找第一个 `title`/`img` | 读 `pageMap.extra.videoTitle` / `videoImg`，不再误取"简介"/"首页" |
| 抓取顺序 | WebView 优先（每页额外等 1.5s） | HTTP SSR 优先，WebView 仅作兜底 |

SSR 数据字段会随优酷发版变动，若列表再次变空，先看 logcat `YoukuTV-DATA` 标签的条数。

## 登录 / 分集 / 播放适配记录（2026-12）

| 问题 | 根因 | 修复 |
|---|---|---|
| 登录不上 | `Http` 从未配置 CookieJar，扫码/网页登录返回的 Set-Cookie 全部丢弃，`isLoggedIn()` 永远 false | OkHttp 接 `SessionManager.PersistentCookieJar`，Cookie 持久化并自动按 domain/path 注入 |
| 扫码失败 | 接口返回字段是 `url`（官方二维码图片），旧代码读不存在的 `qrCodeURL` 后自己拼链接 | 直接用官方二维码图片（Glide），下载失败才用 zxing 兜底 |
| WebView 登录无效 | `getCookie()` 返回 `"a=1; b=2"` 多 Cookie 串，被当成一个 Set-Cookie 头解析 | 按 `;` 拆分逐个构造 Cookie |
| 分集列表为空 | 旧 `parseEpisodes` 只找 `videos`/`episodes` 数组，但真实数据藏在 `moduleList[].components[]` 里 title=`选集` 的组件，每集 vid 在 `item.action_value`（`JUMP_TO_VIDEO`） | 按实测结构提取，**本地解析验证拿到完整 30 集**（"嫁金钗"），仅保留"第N集"正片，过滤花絮 |
| 点播放跳移动网页且白屏 | `PlayUrlResolver` 用的 `play.youku.com/play/get.json` 实测 404，必然降级；WebPlayerActivity 用移动端 UA，`v.youku.com` 302 到 `m.youku.com` | 播放器兜底改 PC UA；原生通道改为 mtop `play.ups.appinfo.get`（见下） |

### mtop 签名（2026-12 抓包破解，无需 appSecret）

之前判断"需要真机抓 appSecret"是**错误的**。签名是公开算法，本地已完整复现并拿到接口 SUCCESS：

```
sign = md5(token + "&" + t + "&" + appKey + "&" + data)   // appKey = 24679788
token = Set-Cookie:_m_h5_tk 的下划线前半段（首次不带 sign 请求触发下发）
```

实测结论：
- `mtop.youku.columbus.ycp.query` → 播放页讨论区配置（非选集，70KB）
- `mtop.youku.columbus.gateway.new.execute` → 首页/频道数据（ms_codes=`2019061000`）
- `mtop.youku.detail.innovation.query` → 需要 `system_info`+`params`+`ms_codes` 三层包装，但拿全集**不必走它**（SSR 已够）
- `mtop.youku.play.ups.appinfo.get` → 播放地址，需 `__PAGE_CONF__.defaultCkey` + 上述签名；本机请求 SUCCESS 但被风控返回 `-6004`（数据中心 IP），**m3u8 字段路径为协议推断，未在真机验证**

## 上线前必须做的「真机校准」

沙箱/数据中心 IP 会被优酷风控拦截，以下需在**家庭网络真机环境**核对一次：

| 位置 | 内容 | 说明 |
|---|---|---|
| `QrLoginHelper` | 二维码生成/轮询端点 | 淘宝统一扫码流程公开可查，核对参数与域名差异 |
| `PlayUrlResolver` | m3u8 字段路径 | 签名/握手/ckey 已按抓包实现，本机被 `-6004` 风控拿不到 stream；真机若能拿到，请核对 `pickBestStream` 的字段路径，失败会自动降级 WebView 播放（功能不受影响） |

> 分集列表：SSR 已含完整选集，无需真机校准；若某次发版结构再变，`parseEpisodes` 会退回"立即播放"单集入口。

## 设计原则

- **不碰账密**：登录全部由用户在官方入口完成（扫码确认 / 官方登录页），App 只持久化 Cookie；
- **权限跟随账号**：能否看 VIP 内容、最高清晰度，完全由账号自身决定，代码不做任何绕过；
- **克制请求**：数据层加缓存思路已预留、分类逐行加载、防抖搜索，降低风控触发概率；
- **双通道兜底**：原生解析失败自动降级 WebView 官方播放页，保证 App 永远可用。
