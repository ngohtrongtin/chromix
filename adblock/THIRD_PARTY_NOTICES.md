# 第三方源码与许可证

本目录的核心封装以 GPL-3.0-or-later 发布，完整文本见 [LICENSE.txt](LICENSE.txt)。以下依赖是明确采用的源代码，不是下载缓存；完整 uBO 源码 checkout 保留在仓库外。

## uBlock Origin

- 来源：[gorhill/uBlock](https://github.com/gorhill/uBlock/tree/5934db2a0437a50182c4a8f3da2e0941cf806253)。
- 固定提交：`5934db2a0437a50182c4a8f3da2e0941cf806253`。
- Copyright 2014–present Raymond Hill，逐文件保留原版权头及适用年份。
- 许可：主要为 GPL-3.0-or-later，个别资源按文件头标记的许可证使用；见 [上游许可证](vendor/ublock/LICENSE.txt)。
- `vendor/ublock` 内的本地修改：无。选入静态网络引擎、规则 AST 解析器、编译读写、上下文、Trie、域名处理，以及 `cosmetic-filtering.js`、`static-ext-filtering-db.js`、`mrucache.js`、`contentscript-extra.js`、`redirect-resources.js` 、`make-scriptlets.js`、三份 scriptlet 模板及 `resources/scriptlets.js` 的完整源码依赖闭包，以及 46 个选定的重定向资源原件；未选入完整扩展 UI、后台、主内容脚本或完整资源库。
- [core](core) 为本项目适配代码，接口组织参考同一提交的 [Node 核心入口](https://github.com/gorhill/uBlock/blob/5934db2a0437a50182c4a8f3da2e0941cf806253/platform/nodejs/index.js)。
- [core/generated](core/generated) 的外观查询文件从未改动的上游原件生成，保留原版权头；仅调整依赖导入，将后台设置、日志、计时和样式注入接到 [cosmetic-platform.js](core/cosmetic-platform.js)。后者不向浏览器注入样式，实际 CSS 作为计划交给页面执行器。使用 [adapt_cosmetic.py](tools/adapt_cosmetic.py) 重建，`--verify` 校验生成结果；业务适配写在生成目录之外。
- [page/generated/procedural-selectors.js](page/generated/procedural-selectors.js) 从上述原件的 PSelector 部分生成，保留版权头；局部适配文档/窗口引用、监听和观察器清理、循环预算及错误上报。生成过程见 [adapt_procedural.py](tools/adapt_procedural.py)，上游原件未改动；调度、动作和样式标记由本项目页面适配实现。
- [page/tokens.js](page/tokens.js) 的 `cosmeticHash` 来自同一固定提交的 `hashFromStr`，版权归 Raymond Hill，按 GPL-3.0-or-later 使用。其余页面执行器和标记器为本项目适配实现，并未复制上游完整元素选择 UI。
- [redirect-selection.json](core/redirect-selection.json) 选择 46 种兼容脚本、空媒体、HTML/XML 和透明图像资源；正文和别名来自上述提交的 `web_accessible_resources/` 与 `redirect-resources.js`，不改原件。[adapt_redirects.mjs](tools/adapt_redirects.mjs) 将其编码为 JS 与 Android 共用的资源目录；MIME、请求类型限制、命令构造及 CORS 响应由本项目适配，不包含上游完整重定向引擎。

[adapt_scriptlets.mjs](tools/adapt_scriptlets.mjs) 将上游资源函数正文按原名提取为字符串，避免打包压缩改写依赖名。生成的编译器仅调整 import 路径；匹配模板仅增加同步调用/异常计数，资源正文不修改。MAIN/ISOLATED 模板来自同一提交的 uBO Lite 编译路径，并非移植完整扩展后台。原生注册、站点开关、观察状态和生命周期由本项目实现。

## uBO 携带的库

| 库 | 版本/来源 | 许可记录 |
| --- | --- | --- |
| css-tree | uBO 固定提交的 `src/lib/csstree` | [MIT](vendor/ublock/src/lib/csstree/LICENSE) |
| RegexAnalyzer | uBO 固定提交中的 1.2.0，作者 foo123 | 保留[上游许可说明](vendor/ublock/src/lib/regexanalyzer/README.md)与源码归属 |
| Punycode.js | uBO 中标明的 1.3.2，作者 Mathias Bynens | [MIT 全文](vendor/PUNYCODE-LICENSE.txt)，取自[对应固定提交](https://github.com/mathiasbynens/punycode.js/blob/38c8d3131a82567bfef18da09f7f4db68c84f8a3/LICENSE-MIT.txt) |
| publicsuffixlist.js | uBO 固定提交，作者 Raymond Hill | 源码头提供 GPL v3 / Apache v2 双重许可，本目录按 GPL v3 使用 |

## Public Suffix List 数据

[public_suffix_list.dat](vendor/public_suffix_list.dat) 为项目已有 PSL 数据的独立副本，ICANN 与 PRIVATE 部分均保留。来源提交为 [`87a2c1b8de5886a133ff4da21b2aa6fec88d8739`](https://github.com/publicsuffix/list/tree/87a2c1b8de5886a133ff4da21b2aa6fec88d8739)，许可为 [MPL-2.0](vendor/PSL-LICENSE.txt)。未修改应用目录内的原件。

## 完整性与更新

所有依赖正文和额外许可文件均记录在 [manifest.json](vendor/manifest.json)，包含 SHA-256、版本和来源。执行 `python3 adblock/tools/vendor.py --verify` 、`python3 adblock/tools/adapt_cosmetic.py --verify` 、`python3 adblock/tools/adapt_procedural.py --verify` 与 `node adblock/tools/adapt_redirects.mjs --verify` 以及 `node adblock/tools/adapt_scriptlets.mjs --verify` 校验原件及生成适配文件。

初始复制工具接受仓库外的固定提交 checkout 与 Punycode 许可文件，递归复制入口依赖，默认拒绝覆盖已存在的 vendor 目录。更新时先核对上游版本与变更，再显式审查依赖清单和测试结果；仅重新计算摘要不能证明新文件仍来自原固定提交。

## Android 打包依赖

`android/` 适配同样采用 GPL-3.0-or-later。打包使用锁定的 esbuild 0.27.0（仅构建）、core-js 3.47.0（MIT）和 fast-text-encoding 1.0.6（Apache-2.0）；版本与下载完整性见 `package-lock.json`。`bundle_android.mjs` 保留源码许可注释，并将第三方许可证复制到 APK 资产。AndroidX JavaScriptEngine 1.0.0 使用 Apache-2.0，负责绑定系统 WebView 提供的独立 JS sandbox；未复制或修改 Chromium/V8 二进制。

## 0.4.65 新增资源归属

所有资源原件与固定 uBO 提交逐文件核对，版权头保留。google-ima.js 基于 Mozilla webcompat shim，采用 MPL-2.0，原始 Mozilla 固定版本链接保留在文件头；[许可证全文](vendor/MPL-2.0.txt) 同时打包为 assets/licenses/adblock-mpl.txt。optimizely.js 的版权归属为 Fanboynz，采用 GPL-3.0-or-later；其他文件按各自原版权头执行。资源正文以原字节 Base64 打包，无压缩或修改。
