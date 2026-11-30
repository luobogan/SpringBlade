# ExcelDesign 本地预览与参考系统表单预览对比分析

- 日期：2026-11-30
- 范围：实现层对比；视觉对比未纳入结论
- 本地页面：`http://192.168.1.4:8000/formmode/exceldesign/ExcelPreviewPage?t=1796006049723`
- 参考页面：`http://192.168.1.5:8888/spa/workflow/static4form/index.html#/main/workflow/req?isPreView=1&preViewKey=exceldesign_preview_1796005676975&_key=wjxzu5`

## 1. 结论摘要

两个页面虽然都承载“表单预览”，但不是同一种入口，不能直接按 URL 对打开：

1. 本地预览页是**前端快照直读**。设计器把整份布局写入固定的 `localStorage.excelPreviewData`，预览页打开后直接读取并渲染。
2. 参考页面是**会话载荷 + 服务端重组**。设计器把一次预览的参数写入打开者标签页的 `sessionStorage`，键名由 URL 的 `preViewKey` 指定；预览页读取该载荷后调用后端，由后端重新拼装表单参数并解析布局。
3. 因此，仅复制 URL 不能复现参考页面：还需要同一个打开窗口的 `sessionStorage` 载荷和有效登录会话。
4. 本地页面也需要前置数据：有登录 token 但没有 `excelPreviewData` 时，只显示“没有可预览的数据”。

## 2. 实测状态

### 2.1 本地页面

| 场景 | 结果 |
|---|---|
| 裸开 URL，无 token | 网关 401，跳转 `/user/login` |
| 注入 token，但无 `excelPreviewData` | 页面正常打开，显示“没有可预览的数据” |
| 在同源上下文中从设计器触发预览 | 写入 `excelPreviewData`，新标签页正常渲染 |

复现方式：登录设计器 `formId=3`，执行原生 Ribbon 预览命令 `designer.cmd.tpl.preview`，得到新预览页。实际渲染包含主表字段、两张明细表、PC/手机/自动切换、提交校验、打印、导出 JSON、关闭页面。

截图产物：

- `D:/project/springbladeandreact/tmp_compare_preview_local_generated.png`
- `D:/project/springbladeandreact/tmp_compare_preview_local.png`

### 2.2 参考页面

| 场景 | 结果 |
|---|---|
| 全新浏览器上下文裸开 URL | 页面空白，无表单 DOM |
| 已登录参考系统后再次打开 URL | 仍空白 |
| 检查当前标签 `sessionStorage` | `exceldesign_preview_1796005676975` 不存在 |
| 根路径访问 | 未登录时跳转登录页；登录后进入门户 |

菜单/门户能打开说明登录态已存在；预览页空白的根因是缺少 `preViewKey` 对应的 `sessionStorage` 载荷。参考页面前端会按 `urlParams.preViewKey` 从 `sessionStorage` 读取载荷，读不到时无法进入布局初始化。

截图产物：

- 参考页面空白截图（工作区临时文件）

## 3. 数据通道对比

### 3.1 本地链路

```text
设计器 ExcelDesign
  -> buildPreviewData()
  -> univerGrid.saveLayoutData()
  -> 合并 layoutConfig.script / detailTables / tabTables
  -> localStorage.setItem('excelPreviewData', JSON)
  -> window.open('/formmode/exceldesign/ExcelPreviewPage?t=...')
  -> ExcelPreviewPage 读取 localStorage
  -> ExcelPreview 渲染
```

关键源码：

- `ant-design-pro/src/pages/FormMode/ExcelDesign/ExcelDesign.tsx:1092`：`buildPreviewData()`
- `ant-design-pro/src/pages/FormMode/ExcelDesign/ExcelDesign.tsx:1116`：`handlePreview()`
- `ant-design-pro/src/pages/FormMode/ExcelDesign/ExcelDesign.tsx:1125`：写入固定 key
- `ant-design-pro/src/pages/FormMode/ExcelDesign/ExcelPreviewPage.tsx:13`：定义 `EXCEL_PREVIEW_DATA_KEY`
- `ant-design-pro/src/pages/FormMode/ExcelDesign/ExcelPreviewPage.tsx:134`：读取本地快照

本地载荷是一份完整布局快照：

```text
{
  sheets,
  layoutConfig: { script },
  detailTables: { [idx]: layout },
  tabTables: { [tabId]: layout }
}
```

单元格元数据直接携带在 `cellData[*][*].fieldMeta` 中，预览端不再向服务端请求布局。固定 key 意味着后一次预览会覆盖前一次，适合当前用户当前浏览器，不适合分享链接。

### 3.2 参考系统链路

```text
参考系统设计器
  -> preViewLayout()
  -> 抽取 source / wfid / nodeid / formid / isbill / layoutid / layouttype /
     datajson / pluginjson / scripts / initscripts
  -> sessionStorage.setItem('exceldesign_preview_<timestamp>', JSON)
  -> window.open('/spa/workflow/static4form/index.html#/main/workflow/req?isPreView=1&preViewKey=...')
  -> static4form.loadPreViewInfo()
  -> 读取 sessionStorage[preViewKey]
  -> 后端 loadPreView()
  -> 重组 commonParam / layoutInfo
  -> FormInfoCmd 解析 datajson/styleStr
  -> layoutStore.doInitLayout()
```

关键源码：

- `spa/workflow/excelDesign/engine.js`：`preViewLayout()`
- `spa/workflow/static4form/index.js`：`loadPreViewInfo()`
- `com/engine/workflow/service/impl/RequestFormServiceImpl.java:194`：`loadPreView()`
- `com/engine/workflow/cmd/requestForm/FormInfoCmd.java:70`：识别 `isPreView`
- `com/engine/workflow/cmd/requestForm/FormInfoCmd.java:160`：`parseLayoutJson(layoutStr, styleStr)`
- `com/engine/workflow/cmd/requestForm/FormInfoCmd.java:190`：预览分支跳过明细表缓存写入

参考系统载荷是一次预览会话参数，不是完整渲染结果。后端会基于这些参数重新构造：

- `commonParam.isPreView = 1`
- `commonParam.ismode = 2`
- `commonParam.layoutversion = 2`
- `commonParam.modeid = layoutid`
- `commonParam.workflowid / nodeid / formid / isbill / layouttype`
- `layoutInfo.layoutStr = datajson`
- `layoutInfo.styleStr = scripts/initscripts` 解码拆分后的样式

所以参考页面的预览仍依赖服务端表单信息命令体系；本地设计态预览不依赖服务端布局解析。

## 4. 详细差异

| 维度 | 本地预览 | 参考系统预览 |
|---|---|---|
| 页面定位 | 独立 React 预览页，同时支持弹窗与左侧固定面板复用 | 工作流 request 静态表单页的预览模式 |
| 前置条件 | 登录 token + 同源 `localStorage.excelPreviewData` | 登录会话 + opener 的 `sessionStorage[preViewKey]` |
| 数据形式 | 完整布局 JSON 快照 | 预览参数包，后端再解析 |
| 存储生命周期 | 固定 key，覆盖式 | 每次预览生成唯一时间戳 key |
| 是否跨标签共享 | `localStorage` 同源共享 | `sessionStorage` 仅限打开者标签页 |
| 后端参与 | 设计态不参与；审批态才拉渲染包 | 必参与，重新拼参数并解析表单信息 |
| 布局来源 | `sheets.cellData` 直读 | `datajson` 字符串交给后端解析 |
| 字段元数据 | `fieldMeta` 随单元格落在本布局 JSON | 由后端表单定义与布局解析共同生成 |
| 明细表 | `detailTables[idx]` 前端合并，按 `detailTableMarker` 内联 | 后端 `tableinfomap`；预览跳过缓存写入 |
| 页签 | `tabTables[tabId]`，每页签一张独立表 | 参考系统布局模型中的独立表 |
| 样式 | `cell.s` + `styleSource`，区分用户样式与设计态样式 | 代码块拆分出的 `styleStr`，由参考系统样式体系应用 |
| 脚本 | `layoutConfig.script` 随快照传递，前端 `runLayoutScript` 执行 | `scripts/initscripts` 先解码，再拆样式并执行 |
| PC/手机 | 显式 `auto / PC / 手机`，手机端列表化 | 由参考系统表单渲染体系决定 |
| 权限 | 设计态无节点权限；审批态由 `fieldPerms` 生成解析器 | 手工构造 `commonParam`，不等同真实 request 全链路 |
| 校验提交 | 前端必填矩阵 + 可选服务端 `validateForm` | 工作流 request 运行时能力 |

## 5. 本地预览组件能力

本地 `ExcelPreview.tsx` 已形成独立渲染层，主要能力：

- `renderCellNode()` 统一处理字段格、标签格、元素格、明细表标记格。
- `FieldControl` 是字段控件唯一渲染入口，避免预览页重复 switch 字段类型。
- `ElementNodes` 运行期渲染多语言、说明、标签页、图片、链接、内嵌页、条码、门户、文本等元素。
- `useTabbedSheet()` 统一 PC/手机页签配置解析和当前页签选中态。
- `detailTables` 明细表子画布按序号升序解析，值与主表通过 `dt{idx}__` 命名空间隔离。
- `styleSource` 保留用户显式样式，避免设计态底色过滤误伤用户配置。
- 公式运行时、自定义函数、金额大写、布局级代码块均有前端实现。
- 支持 iframe 高度上报，便于嵌入其它页面。

关键源码：

- `ant-design-pro/src/pages/FormMode/ExcelDesign/components/ExcelPreview.tsx:782`：`renderCellNode()`
- `ant-design-pro/src/pages/FormMode/ExcelDesign/components/ExcelPreview.tsx:938`：`useTabbedSheet()`
- `ant-design-pro/src/pages/FormMode/ExcelDesign/components/ExcelPreview.tsx:2157`：`tabTables`
- `ant-design-pro/src/pages/FormMode/ExcelDesign/components/ExcelPreview.tsx:2164`：`detailTables`
- `ant-design-pro/src/pages/FormMode/ExcelDesign/components/ExcelPreview.tsx:2200`：PC/手机/自动模式

## 6. 参考系统预览组件能力

参考系统预览不是简单渲染器，而是工作流 request 表单页的一条特殊分支：

- 前端从 `sessionStorage` 读取一次性载荷。
- 后端 `loadPreView()` 手工模拟流程参数，而不是走真实 request 的完整权限加载。
- `FormInfoCmd` 在 `isPreView=1` 时走普通布局解析分支：直接解析 `layoutStr/styleStr`，而不是按 `modeid` 从库里取布局。
- 联动配置、右侧菜单、提示信息、密级信息仍由服务端命令体系返回。
- 明细表缓存写入被显式跳过，说明预览态不建立真实 request 的明细表上下文。
- 代码块中的脚本与初始化脚本会解码、路径修正，并把样式部分追加到 `styleStr`。

因此，参考系统预览更接近“用真实 workflow request 运行时渲染一份临时布局”；本地预览更接近“用前端快照直接渲染一份表单”。

## 7. 可视对比未能完成的原因

已在内置浏览器确认参考系统登录态，但原 URL 仍空白。原因是：

1. 该 URL 的 `preViewKey` 对应一条 `sessionStorage` 数据。
2. 这条数据由参考系统设计器打开预览窗口时写入 opener 标签页。
3. 当前内置浏览器标签是从门户跳转过来的，并没有经过那次设计器预览动作。
4. 因此 `sessionStorage['exceldesign_preview_1796005676975']` 为 `null`，前端无法初始化布局。

若要继续做视觉对比，需要在同一个已登录标签页中重新从参考系统设计器点击预览，或从原打开窗口导出该键的 JSON 后注入目标标签页。

## 8. 对齐建议

### 8.1 数据契约

优先对齐三类数据：

1. 主表布局：`datajson` ↔ `sheets.cellData`
2. 明细/页签：`tableinfomap / 独立表` ↔ `detailTables / tabTables`
3. 样式与脚本：`styleStr` ↔ `cell.s + styleSource + layoutConfig.script`

### 8.2 字段属性

保持字段属性映射一致：

- `0` 不显示
- `1` 只读
- `2` 可编辑
- `3` 必填

本地还保留 `fieldHtmlType`、`fieldTypeNum`、`browserType`、`onlyShow`，用于控件类型、浏览按钮和禁止手工编辑的细粒度控制。

### 8.3 样式来源

本地的 `styleSource` 是必要的兼容性设计：

- 用户显式设置的背景、字体、边框等标记为 `user`，预览必须保留。
- 旧布局没有 `styleSource` 时，继续沿用原有过滤行为。
- 区域样式是操作范围而非持久化字段，不新增顶层 `rangeStyles`，避免破坏单份布局快照契约。

### 8.4 URL 分享

两个实现目前都不支持把 URL 直接发给他人打开：

- 本地绑定同源 `localStorage`，且 key 固定。
- 参考系统绑定 opener 的 `sessionStorage`，且依赖登录会话。

若未来需要 URL 级分享，应改为服务端预览快照 ID：设计器保存一次快照并返回 ID，URL 只携带 ID，预览页按 ID 拉取布局与权限上下文。

## 9. 最终判断

- 本地实现已经覆盖主要表单运行能力：字段控件、元素、公式、明细表、页签、PC/手机、脚本、样式来源、权限解析和提交校验。
- 参考系统实现的优势在于完整工作流 request 运行时：联动、右菜单、密级、二次认证、提示信息等。
- 两者最大差异不在渲染控件，而在**预览数据从哪里来、由谁解析、是否带真实流程上下文**。
- 后续若要做“视觉一致性”验收，必须先解决预览载荷注入问题；仅登录不能让原 URL 渲染。
