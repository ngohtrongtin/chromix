# 元素隐藏与手动标记：独立接口

2026-11-22：本目录提供可在文档内运行的 ES modules。当前验证环境为独立桌面 Chrome `156.0.8078.47`，0.4.2 已打包并写入 Android 隔离世界适配，尚未运行验证，详见 [Android 接入记录](../ANDROID_INTEGRATION.md)。下文描述独立接口；Android 宿主已实现原生面板、上下文校验、frame 路由和配置持久化；`test/browser-suite.mjs` 中的同页核心仅是测试夹具，不能作为生产集成方式。

## 外观核心与页面执行器

核心通过 `engine.cosmeticPlan({ url, topURL, documentId, hashes })` 返回完整 CSS 计划，复用锁定版本 uBO 的外观编译、索引和例外语义。支持站点、实体和通用隐藏规则、`#@#`、浏览器原生 `:has()`，并通过网络核心判定 `generichide`、`specifichide` 和 `elemhide`。模块的站点暂停依据顶层主机，页面专用规则按当前 frame 的 URL 查询。

计划包含 `documentId`、规范化 URL、`sessionId`、`revision`、`generation`、`enabled`、`css`、`procedural`、`proceduralOmitted` 和 `exceptions`。配置或规则替换递增 revision；引擎重建改变 sessionId。页面拒绝不同文档、旧代次、乱序返回和不同引擎会话的结果；引擎重建后宿主应销毁旧执行器并重新创建。

```js
import { CosmeticRuntime } from './cosmetic-runtime.js';

const runtime = new CosmeticRuntime({
    document,
    documentId, // 来自宿主的文档身份，每次完整导航重新分配
    query: (request, { signal }) => host.queryCosmetic(request, { signal }),
});
await runtime.start();
// 修改规则、总开关、站点例外或 SPA 导航后：
await runtime.refresh();
// 文档销毁、关闭广告运行器或引擎会话重建前：
runtime.dispose();
```

宿主在受信任的常驻 JS 环境中持有引擎。接收请求时从真实会话绑定的 frame/文档确定 URL 和 topURL，校验 documentId，不接受网页自报的站点、任意顶层 URL 或其他标签页身份。`query` 的 AbortSignal 在替代查询、暂停、销毁和超时时中止；默认超时 5 秒，可通过 `queryTimeoutMs` 调整为 1–60000 毫秒。传输层必须将取消传递给实际工作，核心及配置接口不得暴露到页面主世界。

执行器保留自己的样式引用，成功获取整套计划后同步替换；停用计划移除样式，查询/校验/安装失败保留上一套并报告 `error`。`status.state` 的 `applied` 表示样式表已安装，不是命中元素数或所有元素均已隐藏。`dispose()` 清理自己的样式、监听和观察器，不扫描删除其他样式。

通用规则通过扫描 class/id 的 uBO hash 查询。新增 DOM 和 class/id 改动触发 30 毫秒合并查询；每文档保留最多 20000 个不同 hash，单次遍历最多处理 100000 个后代，超限在 `status.truncatedSurvey` 标记，覆盖可能不完整。这不是对任意复杂页面的性能保证，移动端仍需实测。

`pagehide` 暂存页面时暂停查询与观察，`pageshow` 恢复时重新查配置；完整离开时销毁。测试使用合成生命周期事件，尚未验证 Android 真实 BFCache。SPA 的 `pushState` / `replaceState` 不由本模块改写，宿主收到同文档导航后须调用 `refresh()`；早期注入时等待文档根节点可用，再启动或重试。每个 iframe 需要独立身份和实例，跨源 frame 由宿主进入其执行上下文，不能从顶层遍历代替。

## 手动标记

```js
import { ElementPicker } from './element-picker.js';

const picker = new ElementPicker({
    document,
    documentId,
    onChange: state => host.updatePickerControls(state),
    save: payload => host.saveElementRule(payload),
});
picker.start();                  // 点击页面元素，或调用 select(element)
// 原生控制面板调用：
picker.selectParent();           // 调整到父元素
picker.preview(editedSelector);  // 编辑并预览，返回 selector / count
await picker.cancelPreview();    // 撤销临时隐藏，保留选择器和选中元素，恢复高亮
await picker.commit();          // 宿主明确确认保存后才进入 saved
// 取消时调用 picker.cancel()，移除预览与高亮，不调用 save。
```

候选选择器优先使用转义的 ID、标签加 class，再提供限定长度的 DOM 路径；不允许选择 body/html 或自身高亮容器。高亮在私有 ShadowRoot 中绘制，预览只使用临时隐藏样式，不删除节点。支持点击选择、父级调整和 Escape 取消；触摸手势、移动端控件和跨源 frame 选择尚未验收。

`save` 收到 `{ url, selector, documentId, signal }`，必须在持久化成功后返回 `{ saved: true }`。拒绝、抛错或未确认时保持可重试状态；取消会中止 signal 并忽略迟到结果。AbortSignal 不会自动撤销已完成的磁盘写入：宿主必须在提交点重新校验活动文档与取消状态。页面导航时也应由宿主及时取消标记；单靠页面事件无法覆盖所有 SPA 导航。

宿主使用 `createElementRule(url, selector)` 或 `appendElementRule(currentCustomRules, { url, selector })` 再次经过 uBO AST 校验，只接受本轮支持的声明式隐藏规则。生成 `host##selector`，遵循 uBO 域名匹配，适用于该主机及其子域；重复规则不追加，限制自定义规则为 1 MiB。该工具不保存配置。保存事务应读取最新自定义规则、追加、编译并原子保存，避免覆盖另一个编辑入口刚保存的内容；不要用打开标记器时的旧配置直接回写。

保存成功后临时预览退出，正式效果由新规则生效后的 `runtime.refresh()` 接管。删除规则需重新编译并刷新执行器。独立浏览器测试中的保存接口仅保存到内存文本并重编译，尚未证明 Android 的重启持久化。

## 过程式元素过滤（0.4.2）

[procedural-runtime.js](procedural-runtime.js) 复用固定提交 `contentscript-extra.js` 的 PSelector 算法，通过 [生成脚本](../tools/adapt_procedural.py) 抽取为每文档独立实例。编译端和页面端共用[能力校验](../core/procedural-support.js)，未支持的算子不进入执行计划。

支持 `has-text`、嵌套 `has/if/not/if-not`、`upward`、`matches-attr`、`matches-prop`、`matches-css`（含 before/after）、`matches-media`、`matches-path`、`min-text-length`、`xpath`、`others`、`spath`、`watch-attr`。隐藏及 `style/remove/remove-attr/remove-class` 动作已接入。`matches-prop` 只能读取隔离世界可见的 DOM 属性，无法读取页面主世界自定义 JS 属性。`shadow/content` 需要其他根节点和样式通道，目前跳过并诊断。无域名的通用过程式隐藏沿用 uBO 默认拒绝策略；通用例外仍可使用。

```text
example.com##.card:has-text(赞助)
example.com##.badge:has-text(广告):upward(.card)
example.com##.overlay:remove()
example.com##a:remove-attr(ping)
example.com#@#.card:has-text(赞助)
```

过程式规则按当前 frame/站点选择并应用例外，核心同时生成专用属性对应的 CSS，页面仅给命中节点设置标记，Android 仍使用 inspector CSS。DOM、文本、属性、资源加载、媒体/尺寸变化与宿主 SPA 刷新触发合并重算；不再命中的节点清除标记。关闭、规则替换和销毁清理自身标记与观察器。删除节点、属性或 class 无法还原，状态保留需刷新提示；不将匹配数量计入网络拦截。

每计划最多 1024 条过程式规则、单条 65536 字符、合计 2 Mi 字符；超出部分用 `proceduralOmitted` 报告。每次选择器求值使用约 16 毫秒/20000 步协作预算，超限或异常规则在当前计划内停用并计数；执行循环分批让出事件循环。单轮最多 20000 个标记元素、累计 40000 次规则命中，避免无限保留节点引用。预算不能中断已进入的浏览器 DOM/正则原语，不能作为硬性防卡顿保证。`status.procedural` 提供规则数、标记数、跳过数、错误及不可逆动作状态；编译和静态检查不代表实际广告过滤效果已验证。

## 当前限制

- 普通 CSS 隐藏和下述过程式过滤已接入。scriptlet、资源重定向和响应改写仍有明确诊断，未执行。
- 当前样式是页面作者级 `<style>`，不是扩展的 user-origin CSS。页面 CSP 可拒绝样式，页面内联 `!important` 可覆盖隐藏，网页也可删除样式。CSP 拒绝会报告错误。Android 0.4.1 通过可选 `styleSink` 将正式隐藏和预览接到独立 inspector CSS；原生 user-origin 通道尚未实现，不能声称已达到完整 uBO 隐藏强度。
- 不遍历 Shadow DOM 内部、不处理 opaque/about:blank 继承来源、不自动进入其他 frame；宿主需明确首批可用范围。
- Android 0.4.1 已连接原生控制页、配置存储和广告专属 CDP 会话，使用随机世界、绑定和实例标识；与用户脚本共存仍需运行验证。

测试入口为 `node --test adblock/test/*.test.mjs`。源码与适配修改记录见 [第三方说明](../THIRD_PARTY_NOTICES.md)。

## 宿主样式适配

`CosmeticRuntime` 可接收 `styleSink.replace(plan, { signal })` 与 `styleSink.clear()`；替换返回已确认的样式表数量，清理由宿主按文档串行执行。省略时保持独立 DOM 样式实现。`ElementPicker` 可接收 `styleSink.replace(selector)` / `clear()`，此模式下 `preview()` 返回 Promise，调用方必须等待预览确认后再保存。`cancelPreview()` 等待 `clear()` 完成后才恢复选中状态；失败时保留预览状态供重试，退出或导航后的迟到回调不能恢复选中状态。生命周期清理仍尽力执行。开始重选不会发出中间的取消事件。Android 页面包仅包含这些执行器，不含规则引擎或数据库操作。
