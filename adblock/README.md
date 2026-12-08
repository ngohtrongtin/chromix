# 独立广告过滤核心

本目录封装了基于上游固定提交 uBlock Origin 核心的独立网络与外观过滤引擎、规则流式编译器、重定向与 scriptlet 资源适配及 Android 打包脚本；Android 宿主集成说明见 [Android 接入记录](ANDROID_INTEGRATION.md)。

## 当前能力

| 模块 | 已实现 | 后续接入边界 |
| --- | --- | --- |
| [engine.js](core/engine.js) | 使用原版 uBO 静态网络引擎判定阻断/放行、removeparam、redirect/redirect-rule，例外、important、badfilter、资源类型、来源域、top、method、PSL 第三方判断；总开关、顶层主机精确例外 | 只返回决定，不取消真实请求；不等于 uBO 完整 traffic 层或主页面严格阻断流程 |
| [compiler.js](core/compiler.js) | 上游 AST 解析/编译，条件列表分支、多行规则、错误行、来源映射、不可变编译产物、带版本与 SHA-256 校验的序列化；CSS 与支持的过程式规则交给 uBO 外观引擎编译 | 不支持的请求动作、过程式算子及 scriptlet 显式诊断 |
| [subscriptions.js](core/subscriptions.js) | 添加/删除/启停配置，手动强制更新、按间隔判断是否更新、ETag/Last-Modified、失败回退、离线缓存恢复、串行事务 | 调用方负责调度；提供内存存储用于测试，Android 持久化需实现原子存储接口 |
| [log.js](core/log.js) | 默认关闭的有界内存日志、筛选、分页、暂停/清空、来源追踪及执行结果确认 | 调用方执行请求动作后回填结果；未接原生日志页或请求通道 |
| [外观查询](core/engine.js) | 站点/实体/通用 CSS 隐藏、`#@#` 例外、原生 `:has()`、`generichide` / `specifichide` / `elemhide`、顶层站点暂停 | 返回带文档身份和代次的 CSS 计划，传输及 frame 路由由宿主提供 |
| [cosmetic-runtime.js](page/cosmetic-runtime.js) | 安装/替换/撤销自己的样式，发现新增和改名的 class/id，处理查询超时、乱序、销毁与页面恢复 | 当前为普通 DOM 样式；CSP、样式优先级、Shadow DOM 等限制见[页面接入说明](page/README.md) |
| [procedural-runtime.js](page/procedural-runtime.js) | 复用 uBO PSelector，动态处理文本/属性/父节点等条件，执行隐藏、样式和移除动作，提供预算与跳过诊断 | 不支持 Shadow DOM 和 content 根节点；运行效果与移动端性能待验证 |
| [element-picker.js](page/element-picker.js) | 点击选择、高亮、父级调整、候选选择器、编辑预览、取消、明确保存确认与失败重试 | 原生控制面板、宿主持久化及移动端手势仍需接入；[规则工具](core/picker-rules.js)负责再次校验和去重追加 |

支持 `removeparam` 及 46 种内置 `redirect` / `redirect-rule` 资源，具体范围见下节。未打包资源报告 `unsupported-resource` 并整条跳过。CSP/响应头/正文处理尚未执行，相关选项报告 `unsupported-action` 或 `page-adapter-required`；不把不支持的动作误当成普通阻断。声明式 CSS 及 `:has-text()`、`:upward()`、`:remove()`、`:style()` 等过程式/动作规则已接入；完整范围见[页面说明](page/README.md#过程式元素过滤042)。未支持的过程式算子返回 `unsupported-procedural`，普通 scriptlet 自 0.4.64 起按下述范围执行；未打包或 trusted 资源分别诊断为 `unsupported-scriptlet` / `scriptlet-trust-required`，HTML 过滤返回 `page-adapter-required`。所有规则解析失败均返回诊断，自定义规则有语法错误时订阅事务拒绝提交；订阅列表中无效规则可跳过并保留诊断，行为不应被界面显示成“完整支持”。

`!#if` 使用上游预处理器，当前环境为 `ublock / chromium / mobile`，不宣称 HTML 过滤等未实现能力。0.4.61 起支持活动分支内的受控 `!#include`：按父列表最终地址解析相对文件，递归下载、缓存并与父列表一起编译；保留订阅来源、子列表地址和原始行号。拒绝越目录/跨源路径、循环、缺失及不安全重定向，失败保留旧版本。AdGuard 原生 `$app=` 规则给出方言诊断，网页过滤应选择官方 uBO 版本。

## 查询参数与重定向资源（0.4.3）

`removeparam` 使用上游查询过滤；支持参数名、正则、反选、例外及优先级。每次删除参数后重新匹配最终 URL，最多清理 8 次；失败或达到上限不改请求。资源替代沿用 `redirect` / `redirect-rule`、别名、数字优先级与 `none`；`redirect-rule` 本身不产生阻断。

```text
||cdn.example^$removeparam=utm_source
@@||cdn.example/keep$removeparam=utm_source
||ads.example/banner.js$script,redirect=noopjs
||ads.example/pixel$image,redirect=1x1-transparent.gif
```

0.4.65 支持 Google IMA、GPT、AdsByGoogle、分析脚本兼容桩、空 HTML、MP3/MP4 和 VAST/VMAP；最初打包 `noop.js`、`noop.css`、`noop.json`、`noop.txt` 和 1x1 GIF / 2x2、3x2、32x32 PNG；选择及允许类型见 [redirect-selection.json](core/redirect-selection.json)。修饰动作只适用于 HTTP/HTTPS 的 GET/HEAD 子资源/子文档，主文档及其他方法不改写。已知资源类型不匹配时保留阻断并记录原因；未打包资源在编译时诊断并整条跳过。Android 使用 `Fetch.continueRequest(url)` / `Fetch.fulfillRequest` 执行，详见 [接入边界](ANDROID_INTEGRATION.md#参数清理与重定向资源043)。

## 执行与测试

0.4.2 新增过程式过滤用例，0.4.3 新增参数清理、资源替代、裸 V8 与 Android 命令构造用例；这些用例只做语法/编译检查，**没有运行测试**。下述通过记录属于此前版本。

无需安装 npm 依赖，使用 Node.js 22+：

```sh
node --test adblock/test/*.test.mjs
python3 adblock/tools/vendor.py --verify
python3 adblock/tools/adapt_cosmetic.py --verify
python3 adblock/tools/adapt_procedural.py --verify
node adblock/tools/adapt_redirects.mjs --verify
node adblock/examples/match.mjs
```

Node 是独立核心开发/验证环境；Android 0.4.0 通过 JavaScriptSandbox 运行打包核心，见接入记录。核心使用 ES modules、顶层 await、URL、TypedArray、定时器及 `crypto.randomUUID()`；订阅/缓存模块还使用 TextEncoder/Decoder、Web Crypto、AbortController、流式响应及 structuredClone。接入 Android 时要提供等价宿主能力或将订阅 IO 放到原生层，不能声称直接复制到任意 QuickJS 就可运行。

当前验证：Node `v24.22.1` + 独立桌面 Chrome `156.0.8078.47`，47 项测试通过、0 跳过（含浏览器测试父项）。其中 48 组请求在独立 worker 中直接调用同一固定提交的原版 uBO 核心，与封装结果和命中规则对照；下载测试使用本地 HTTP 服务，覆盖重定向、304、损坏响应、大小限制、超时、取消、存储失败和整批更新回退。浏览器内另有 13 个场景验证 DOM/CSS、例外、CSP 失败、乱序/超时、模拟 BFCache 生命周期及标记保存流程。测试没有运行 Android Gradle、安装 APK、重启手机 Chrome 或验证移动端广告拦截。

浏览器测试默认查找 `/opt/google/chrome/chrome`，可通过 `ADBLOCK_TEST_CHROME=/path/to/chrome` 指定；未找到时显式跳过该项，不能把这种结果记为页面验证通过。测试使用临时独立 profile 和本地页面，结束后清理。

## 核心接口

```js
import { UboEngine, compileLists, RequestLog } from './core/index.js';

// publicSuffixText 由宿主加载 vendor/public_suffix_list.dat。
const engine = UboEngine.create({ publicSuffixText });
const bundle = compileLists([
    { id: 'subscription-url', text: '||ads.example^\n@@||ads.example/allowed' },
    { id: 'user-rules', text: '||tracker.example^$3p' },
]);
engine.replace(bundle);
engine.configure({ enabled: true, disabledSites: ['example.org'] });

const request = {
    url: 'https://ads.example/banner.js',
    type: 'script',
    originURL: 'https://frame.example/',
    topURL: 'https://site.example/',
    method: 'GET',
};
const log = new RequestLog({ capacity: 1000 });
log.enabled = true;
const decision = engine.matchRequest(request, { explain: log.enabled });
const logId = log.record(request, decision);
// 宿主执行 decision.action 后，调用 log.complete(logId, outcome, error)。
// outcome 为 blocked / allowed / rewritten / substituted / failed / unknown；尚未确认时保持 pending。
engine.close();
```

`result` 与上游一致：`0` 无匹配、`1` 阻断、`2` 例外匹配；`reason` 另行区分停用、尚未准备、站点例外、上下文缺失和未知资源类型。`action` 为 block / allow / rewrite / redirect，仅为建议决定；redirect 的 result 仍为 1，rewrite 保留最终匹配的 result。`explain` 关闭时不生成命中规则与来源数据；开启时 modifiers 单独记录参数清理/资源选择规则及来源（最多 32 条），不混同最终网络阻断规则。

每个 JS realm 只允许一个实例，`create` / `close` 强制管理所有权。所有 `replace` 和匹配都同步执行；编译/下载期间旧引擎可继续使用，整体替换期间不会在同一 JS 事件循环中暴露半套规则。大列表同步编译/装载仍可能占用该事件循环，Android 集成需安排专用运行线程，不能放在 UI 或同步网络回调上。跨线程准备需传递源数据或验证后的缓存，在目标 realm 编译取得产物；不能直接传入任意 JSON 指令。

请求 URL 支持 HTTP/HTTPS/WS/WSS；`originURL` 与 `topURL` 必须为宿主已解析的 HTTP/HTTPS 文档上下文。未知、opaque、`about:blank` 继承来源须先由宿主确定，未提供时返回 `invalid-context` 并放行。顶层站点例外采用精确主机名，不扩大到子域；与来源 frame 域和资源域分开判断。当前接受已规范化的浏览器资源类型；CDP 的 `Document` 等类型需要结合 frame 身份转换后传入。

规则来源用编译指纹匹配，支持同一规则来自多个列表及 uBO 的规范化拼写。优化后无法回溯时 `origins` 可为空，界面应显示来源未知，不能推测列表。日志每条字符串字段合计最多 16384 个 UTF-16 单元（另有短状态字段），来源最多 20 项，发生截断会标记；队列默认 1000 条，上限 10000 条。`clear()` 不复用 ID，避免迟到的确认写入新条目。

## 订阅与存储接口

`SubscriptionManager` 接收与现有 `AdBlockConfig` 相同的版本 1 配置，包括 `enabled`、`subscriptions`、`customRules`、`disabledSites`。`refresh(config)` 捕获配置后依次获取启用列表，编译全部活动规则并保存一代状态；`force: true` 强制发起网络检查，仍可接受 304。默认检查间隔 24 小时，是否调用由宿主调度。已停用列表不下载，保留可复用缓存；已删除来源移除缓存。

```js
const manager = new SubscriptionManager({ store, fetcher });
const prepared = await manager.refresh(config, { force: true, signal });
engine.replace(prepared.bundle);
engine.configure(prepared.config);
```

`prepared` 表示订阅内容已下载、编译并保存，**尚未在浏览器执行**。`manager.status` 的 `ready` 同样只描述准备状态。宿主应在一个同步步骤内替换核心和应用配置，分别记录持久化代次与实际生效代次；运行时装载失败不得显示新版本已生效。`restore()` 不联网，根据保存的配置和列表重建编译产物。

存储契约：`get(key)` 返回对象/undefined，`set(key, value)` 必须原子提交且成功后才 resolve，失败保留旧对象。当前键为 `chrome-adblock-subscriptions-v1`；每个存储空间只由一个 manager 写入。实现保存事务时禁止把订阅下载正文塞进现有 2 MiB 的 `AdBlockConfig` 字段，应另建广告缓存存储。Android 接入保持 `ScriptStore` 备份格式不变，另用 SQLite 保存可重建订阅缓存。

每个订阅最多 64 个文件（含根文件）、8 层 include；全部缓存最多 512 个文件。父列表 304 仍逐个更新活动子列表；同一批共享文件只下载一次。停用不下载，删除后回收没有其他订阅引用的缓存。下载每份上限 32 MiB，全部缓存合计 128 MiB（均为 UTF-8 正文字节，不代表总 JS 堆上限）；单次默认 15 秒，含正文读取；最多 5 次重定向，拒绝 HTTPS 降级。下载使用 UTF-8 严格解码并剥离 BOM，拒绝空响应和 HTML 错误页，不携带浏览器 Cookie。304 必须对应已缓存的最终 URL 和验证信息；跨地址不转发缓存验证头。`fetcher` 应支持 manual redirect、AbortSignal、Headers 和可取消的 ReadableStream。

编译产物序列化包含核心版本、原文、编译结果及摘要。0.4.65 格式为 `7`，旧格式拒绝加载，需从规则原文重建；用户配置仍为版本 `1`。`restoreBundle` 校验后重新编译比对，禁止把外部提供的编译指令直接加载到 uBO；目前这是可校验缓存格式，**尚未实现跳过编译的快速启动快照**。内存存储不会跨进程持久化。

## 并行集成约定

此目录可以单独演进。共享设置、数据库、CDP 和生命周期仍由统一集成方接入，广告代码不直接导入用户脚本类。将核心接入 Android 前需要完成运行环境、原子存储、请求上下文、取消/放行执行与故障释放；已有页面执行器和标记器的[宿主接口契约](page/README.md)需同时落实，再接原生控制面板和日志界面。

文件与许可来源见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)；固定版本与 SHA-256 清单见 [manifest.json](vendor/manifest.json)。此目录新增代码采用 GPL-3.0-or-later；引入 APK 时一并合入第三方说明及许可证，不能把此目录的许可证当成整个既有项目已完成许可调整。
