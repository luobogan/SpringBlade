# E9 流程编号功能分析与 SpringBlade 落地对照

> 分析日期：2026-12-02  
> 分析对象：E9 路径设置 → 高级设置 → 流程编号  
> 页面：`http://192.168.1.5:8888/wui/engine.html#/workflowengine/path/pathSet/pathDetail/advanceSet/workflowCode?...&workflowId=384`  
> 当前页面标题：路径设置：差旅费事先申请  
> 参考资料：用户提供截图、E9 部署态 JSP/JS、E9 Java 源码、SpringBlade 当前实现

## 1. 结论摘要

E9 的「流程编号」不是“公文专用文号”，而是**流程级通用编号能力**。它由四部分组成：

1. **主页面**：启用编号、选择编号字段、选择生成编号出口、进入编号设置。
2. **规则配置**：编号组成、流水规则、起始编号、预留编号。
3. **出口触发**：编号不是进入流程就取，而是流程真正经过勾选的出口（连线）时取号。
4. **运行期取号**：按组成项顺序拼接固定串、选择框、机构、日期、流水号，跳过预留号，写入业务表字段，并记录占用保证幂等。

SpringBlade 当前已具备主链路（规则表、出口 take 触发、字段回写、幂等、年/月流水、预留号），但组成项类型、流水维度、日粒度、机构/选择框分段等尚未与 E9 完全等价。本文作为后续补齐的依据。

---

## 2. 页面主结构

E9 页面（截图与 `WFCode.jsp`）共四行：

| 配置项 | 控件 | 含义 | 存储 |
|---|---|---|---|
| 启用流程编号 | 开关 | 总开关；关闭后编号规则不生效 | `workflow_code.isUse` |
| 编号字段 | 表单字段下拉 + `+` 新增字段 | 编号最终写入哪个表单字段 | `workflow_code.codeFieldId` |
| 生成编号出口 | 多选浏览框 | 哪些出口连线在流转经过时触发取号 | `workflow_nodelink.isbulidcode` |
| 编号设置 | 四个链接：编号组成 / 流水规则 / 起始编号 / 预留编号 | 打开对应规则弹窗 | 分别见下文 |

证据：
- `D:\Weaver2020\ecology\workflow\workflow\WFCode.jsp:243`（启用开关）
- `WFCode.jsp:253-271`（编号字段下拉）
- `WFCode.jsp:270,2878-2904`（新增字段）
- `WFCode.jsp:277-299`（生成编号出口）
- `WFCode.jsp:1203-1208`（编号设置四个入口）

主页面保存提交到 `coderOperation.jsp`：
- `coderOperation.jsp:19-23`：先清空该流程所有连线的 `isbulidcode`，再把选中的出口置为 `1`。
- `coderOperation.jsp:51-75`：保存 `workflow_code` 主规则字段，并重建 `workflow_codeRegulate` 组成项。

### 2.1 编号字段的新增字段双分支

`+` 新增字段不是单一入口，而是按当前流程是否绑定单据走两个分支（`WFCode.jsp:2878-2900`）：

- 非单据流程：打开 `/workflow/field/addfield0.jsp`；
- 单据流程：打开 `/workflow/selectItem/selectItemMain.jsp`，并带 `fromWFCode=wfcode`；
- 回调 `{lableid, idcode}` 后向 `#selectField` 追加 `<option>`。

### 2.2 独立的「编号维护」入口

左侧菜单「编号维护」是独立模块，展开后有「起始编号」「预留编号」两个子入口。它不是路径设置页里的四个链接本身，而是跨流程维护编号计数器和预留号的统一入口。

源码证据：
- `GetCodeMaintenanceListCmd.java:24-28,47-64`：按 `codeType=0/1` 返回起始编号/预留编号维护列表。
- `LoadCodeMaintenanceTreeCmd.java:40-63`：加载开启编号能力的流程树。
- `GetCodeMaintenanceListCmd.java:108`：维护列表只显示满足 `isUse='1' and workflowSeqAlone='1' and struSeqAlone='1'` 的流程。

---

## 3. 核心表模型

| 表 | 作用 | 关键字段 |
|---|---|---|
| `workflow_code` | 编号规则主表 | `flowId, formId, isBill, isUse, codeFieldId, currentcode, workflowSeqAlone, dateSeqAlone, dateSeqSelect, correspondDate, fieldSequenceAlone, selectCorrespondField, struSeqAlone, struSeqSelect, correspondField` |
| `workflow_codeRegulate` | 编号组成明细 | `formid, showId, showType, codeValue, codeOrder, isBill, workflowId, concreteField, enablecode` |
| `workflow_codeSeq` | 各维度流水计数器 | `yearId, monthId, dateId, fieldId, fieldValue, supSubCompanyId, subCompanyId, departmentId, sequenceId` |
| `workflow_codeSeqReserved` | 预留号 | `codeSeqId, reservedId, reservedCode, reservedDesc, hasUsed, hasDeleted` |
| `workflow_codeSeqRecord` | 已取号记录 | `requestId, codeSeqId, sequenceId, codeSeqReservedId, workflowCode` |
| `workflow_nodelink` | 出口连线 | `isbulidcode` 表示是否生成编号 |
| `workflow_shortNameSetting` | 选择框选项简称 | 按 `fieldId + fieldValue` 配短名称 |
| `workflow_deptAbbr` | 部门简称/编码 | `abbr`、`enableDeptcode` |
| `workflow_subComAbbr` | 分部简称/编码 | `abbr`、`enableSubcode` |
| `workflow_supSubComAbbr` | 上级分部简称/编码 | `abbr`、`enableSupsubcode` |

---

## 4. 编号组成

### 4.1 页面形态

编号组成弹窗中是一张可排序明细表：

- 每行一个组成项；
- 支持勾选是否参与编号；
- 支持拖拽/上下移动调整顺序；
- 顶部有 `+` 新增组成项；
- 下方实时预览编号分段与示例值；
- 底部「保存」。

截图示例组成：`字符串1(CLSQ) + 年(当前年份) + 月(当前月份) + 流水号位数(4)`，预览为 `CLSQ / 当前年份 / 当前月份 / 4`。

### 4.2 添加字段弹窗

新增组成项时弹窗包含：

- **表现形式**：浏览按钮 / 选择框 / 年-月-日；
- **取值字段**：根据实际字段或哨兵值选择；
- 保存后回写组成项列表。

证据：
- `WFCodeAdd.jsp:104-123`：回调对象 `{manifestation, fieldType, fieldValue, fieldtext}`
- `WFCodeAdd.jsp:293-307`：表现形式与字段类型
- `WFCodeAdd.jsp:174-266`：取值字段与哨兵值

细节补充：
- `manifestation=1` 浏览按钮：`fieldType` 为部门(1)/分部(2)/上级分部(3)，`fieldValue` 可选表单字段或哨兵值 `1/4/7`（创建人部门/分部/上级分部）。
- `manifestation=2` 选择框：隐藏 `fieldType`，直接列出所有 `fieldHtmlType='5'` 的选择框字段，`fieldValue` 为字段 id。
- `manifestation=3` 日期：`fieldType` 为年(5)/月(6)/日(7)/年月日(4)，哨兵值 `10/11/12/13` 表示当前日期/年/月/日。
- 组成项查重使用 `fieldtext` 显示名，避免重复添加同一组成项。

### 4.3 组成项类型

E9 用 `concreteField` 区分组成项类型：

| 值 | 含义 | 运行期取法 |
|---|---|---|
| 0 | 选择框字段 | 取 `workflow_selectitem.selectName` 或缩写设置 |
| 1 | 部门 | 取部门缩写或部门编码 |
| 2 | 分部 | 取分部缩写或分部编码 |
| 3 | 上级分部 | 取上级分部缩写或编码 |
| 4 | 年 | 当前年或表单日期字段 |
| 5 | 月 | 当前月或表单日期字段 |
| 6 | 日 | 当前日或表单日期字段 |
| 7 | 固定字符串 | 直接取 `codeValue` |
| 8 | 流水号位数 | 取 `workflow_codeSeq.sequenceId` 并补零 |
| 9 | 字母/固定串 | 直接追加 |

`codeOrder` 决定拼接顺序，`enablecode` 决定是否用机构编码替代简称。

证据：
- `WFCode.jsp:1902-2004`
- `WorkflowCodeSeqReservedManager.java:464-470`
- `coderOperation.jsp:74`（按行下标写入 `codeOrder`）

### 4.4 组成项「更多设置」：简称与机构编码

选择框、部门、分部、上级分部组成项都有「更多设置」按钮，打开四类简称维护弹窗（`WFCode.jsp:2723-2779`）：

| 组成项 | 弹窗 | 存储表 | 取值 |
|---|---|---|---|
| 选择框字段 | `WorkflowShortNameSetting.jsp` | `workflow_shortNameSetting` | 按 `fieldId + fieldValue` 配简短名称 |
| 部门 | `WorkflowDeptAbbr.jsp` | `workflow_deptAbbr` | `abbr`，并可设 `enableDeptcode` |
| 分部 | `WorkflowSubComAbbr.jsp` | `workflow_subComAbbr` | `abbr`，并可设 `enableSubcode` |
| 上级分部 | `WorkflowSupSubComAbbr.jsp` | `workflow_supSubComAbbr` | `abbr`，并可设 `enableSupsubcode` |

组成项行的第二个下拉控制“用简称还是用编码”，写入 `workflow_codeRegulate.enablecode`。运行期：
- `enablecode=0`：取简称表 `abbr`；
- `enablecode=1`：取组织编码（如 `HrmDepartmentAllView.departmentcode`）；
- 选择框则先取 `workflow_shortNameSetting.shortNameSetting`，无配置时回退 `workflow_selectitem.selectName`。

证据：`WFCode.jsp:440,756-759,803,859,916,2723-2779`；`coderOperation.jsp:70-74,120-125,131-146`；`WorkflowCodeIframe.jsp:369-379,397-465,566-596`。

---

## 5. 流水规则

E9 新版截图中的“流水规则”主要包含：

- **流程单独流水**：开启后按流程单独计数；关闭则按表单/单据计数。
- **日期单独流水**：开启后按日期维度拆分流水。
- **年 / 月**：选择日期拆分粒度（源码还支持日）。
- **对应字段**：取当前日期/年/月，或取表单上的日期字段。

完整 E9 字段还包括：

| 字段 | 含义 |
|---|---|
| `workflowSeqAlone` | 是否按流程单独流水 |
| `dateSeqAlone` / `dateSeqSelect` / `correspondDate` | 日期单独流水、粒度、对应字段 |
| `struSeqAlone` / `struSeqSelect` / `correspondField` | 机构单独流水、机构粒度、对应字段 |
| `fieldSequenceAlone` / `selectCorrespondField` | 选择框字段单独流水及其字段 |

语义：开启“单独流水”后，同一个编号规则下会按不同维度形成多条独立计数器。例如“日期单独流水=月”时，2026-01 与 2026-02 各自从 1 开始。

证据：
- `WFCode.jsp:1125-1188`
- `GetCodeConditionInfoCmd.java:105-176`
- `DoCodeSeqSaveCmd.java:202-225`
- `GetSeqIdCmd.java:81-176`

---

## 6. 起始编号

### 6.1 页面形态

弹窗包含：

- `dateStart/dateEnd` 范围查询控件，格式随流水粒度变化：年 `yyyy`、月 `yyyy-MM`、日 `yyyy-MM-dd`，默认值为今天；
- 选择框字段值下拉（来自 `workflow_selectitem`，含空选项 `-1`）；
- 分部/部门多选浏览框（开启机构单独流水时出现）；
- 表格列由启用的维度动态生成：年/月/日、选择框字段值、分部、部门（按部门时额外显示分部）、起始编号；
- 表格是多维笛卡尔积，缺记录的行默认显示起始编号 `1`；
- 支持分页；
- 每行起始编号可编辑；
- 底部保存。

证据：`GetCodeConditionInfoCmd.java:97-201`；`GetWorkflowCodeListCmd.java:168-379,386-473,716-797`。

### 6.2 存储

起始编号实际写入 `workflow_codeSeq.sequenceId`，并且流水计数器按多维键定位：

`workflowId + formId + isBill + yearId + monthId + dateId + fieldId + fieldValue + supSubCompanyId + subCompanyId + departmentId`

开启的维度写实际值，未开启的维度写 `-1`。

保存细节：
- 支持部分成功：返回 `success / saveNotAll / failed` 及失败明细 `errorDatas`；
- 前台传来的负数起始编号被归一为 `1`；
- 选择框维度前台传的是显示名，后端需用 `getSelectValue()` 反查为 `selectvalue`，并支持多语言 `~lang名称~` 匹配。

证据：
- `WorkflowCodeSeqSet.jsp:200-239,705-751`（旧版范围查询与逐行生成）
- `GetCodeConditionInfoCmd.java:97-176`（新版 dateStart/dateEnd 与搜索字段）
- `DoCodeSeqSaveCmd.java:140-152,183-251`（保存与多维键）

---

## 7. 预留编号

### 7.1 页面形态

新建预留编号弹窗包含：

- 编号组成（只读展示）；
- 当前流水号（只读）；
- 预留流水号：支持 `5,6-10,23,34,37,45` 这类数字/区间混合输入；
- 描述；
- 保存。

列表中可查看预留号、描述，并支持释放。

### 7.2 存储与状态

- 新增：`workflow_codeSeqReserved(codeSeqId, reservedId, reservedCode, reservedDesc, hasUsed, hasDeleted)`
- 重复预留：把已软删记录 `hasDeleted` 改回 `0` 复活；
- 释放：软删 `hasDeleted=1`；
- 表单取号时跳过有效预留号，并记录占用 `hasUsed=1`；
- 表单侧改号会归还预留号占用。

证据：
- `GetReserveCodeNewInfosCmd.java:124-131,378,396`
- `GetReserveCodePreviewCmd.java:55-87`
- `WorkflowCodeBiz.java:164-220`（校验与展开）
- `DoReserveCodeSaveCmd.java:159-170`
- `DoReserveCodeDeleteCmd.java:112-117`
- `WorkflowCodeIframe.jsp:247-274,1047-1087`

### 7.3 预留编号补充细节

- **预览**：`GetReserveCodePreviewCmd` 把 `5,6-10,...` 展开后，按 8 个流水维度设置默认值，再调用 `WorkflowCodeSeqReservedManager.getReservedCode()` 生成完整编号串列表，不只是展示流水数字。
- **数字模式分叉**：未开启任何“单独流水”时走 `WFCodeReservedForDigit.jsp`，自行用组成项 + 补零 + reservedId 拼 `reservedCode`；开启任一单独流水时走新版 `WorkflowCodeSeqReservedSet.jsp`。
- **重复判定**：新建预留号时，除了查 `workflow_codeSeqReserved`，还会查 `workflow_codeSeqRecord`，已被请求占用的流水也算重复。
- **列表可见性**：维护列表只显示 `hasDeleted=0` 且 `hasUsed=0` 的记录；`operateLevel<1` 或表单来源场景不显示批量释放复选框。
- **区间输入校验**：支持 `05-06` 这类前导零；无 `-` 时要求纯数字且非 0，带 `-` 时按范围拆分，非法输入返回 `illegal`。
- **表单侧编号操作**：除改号外还有“重新取号”和“选用预留号”；选用预留号用 session key `userid_requestId+"coderemarkid"/"requestmark"` 记住上次选择，选新号前先归还旧号。
- **必填透传**：表单把字段是否必填 `ismand` 传给编号 iframe，操作完成后原样回传父页面。
- **改号写入**：同时更新业务表字段、`workflow_requestbase.requestmark`，插入 `workflow_codeSeqRecord`；按 `reservedcode` 文本匹配翻转 `hasUsed`。

证据：`GetReserveCodePreviewCmd.java:55-87`；`coderOperation.jsp:141-146`；`WFCodeReserved.jsp:217-300`；`DoReserveCodeSaveCmd.java:193-196,424-452`；`GetReserveCodeListCmd.java:231-269`；`WFCodeReserved.jsp:242-248`；`GetReserveCodeNewInfosCmd.java:624-637`；`WorkflowCodeIframe.jsp:34,969,982-1010,1091,1306-1351`。

---

## 8. 生成编号出口与取号时机

### 8.1 出口存储

生成编号出口是**连线级开关**，存在 `workflow_nodelink.isbulidcode`。主页面保存时：

```sql
update workflow_nodelink set isbulidcode = '0' where workflowid = ?;
update workflow_nodelink set isbulidcode = '1' where id in (选中连线);
```

证据：
- `WFCode.jsp:277-299`
- `coderOperation.jsp:19-23`

### 8.2 取号时机

取号发生在**流程走过勾选出口的那一刻**，不是流程发起时，也不是进入定稿节点时。

`RequestManager.java:9545-9576` 逻辑：

1. 根据当前节点、目标节点、连线规则查 `workflow_nodelink`；
2. 命中 `isBuildCode='1'`；
3. 调用 `CodeBuild.getFlowCodeStr(...)`；
4. 生成编号并回写业务表。

这保证“多出口中只有走了指定出口才编号”，退回线或未勾选出口不会误取号。

### 8.3 取号入口一览与前置条件

E9 实际有三个取号调用点，不止 `RequestManager.java`：

| 入口 | 场景 | 证据 |
|---|---|---|
| `RequestManager.java:9563-9572` | 指定流转，选中出口后取号 | 出口 SQL + `isBuildCode` 判断 |
| `RequestNodeFlow.java:2050-2063` | 常规流转设置下一节点操作者时取号 | `haveCode()` 非空才取号 |
| `OdocRequestManagerBiz.java:495-518` | 公文干预/加签类操作，直接按 linkId 读标志取号 | `select isBulidCode from workflow_nodelink where id=?` |

取号前置条件：
- 出口 SQL 排除退回线：`(isreject='' or isreject is null or isreject='0')`；
- 出口条件规则需通过 `RuleInterface.compareRuleforWF(..., RULESRC_CK)`；
- 满足 `isBuildCode='1' && requestNodeFlow.getIsGetFlowCodeStr()`；
- `CodeBuild.haveCode(workflowId, formId, isBill)` 非空，说明目标编号字段存在；
- 取号调用携带 `formLogParams = {user, nodeId, clientIp}`，写入业务日志。

证据：`RequestManager.java:9549-9571`；`RequestNodeFlow.java:2056-2062`；`OdocRequestManagerBiz.java:513-517`。

---

## 9. 运行期取号链路

1. **总开关判断**：`workflow_code.isUse=1` 才取号。
2. **幂等判断**：编号字段已有值则跳过。
3. **定位流水计数器**：按多维键查 `workflow_codeSeq`。
4. **跳过预留号**：过滤 `workflow_codeSeqReserved` 中未删除的流水。
5. **拼装编号**：按 `workflow_codeRegulate.codeOrder` 顺序拼接各组成项。
6. **写回业务表**：把编号写入 `codeFieldId` 对应字段。
7. **记录占用**：写 `workflow_codeSeqRecord`，保证同一请求不重复取号。
8. **并发控制**：`CodeBuild.getFlowCodeStr*` 使用 `synchronized`，并配合数据库计数器更新。

证据：
- `CodeBuild.java:365,614-645,1336-1378,1767-1819,2194-2781`
- `WorkflowCodeIframe.jsp:982-1090`

---

## 9.5 权限、日志与帮助

### 权限

- 路径设置主页面保存要求 `FLOWCODE:All` 或 `WorkflowManage:All`，否则跳 `noright`（`coderOperation.jsp:13-16`）。
- 编号维护按类型区分权限：`StartCode:Maintenance`（起始编号）、`ReservedCode:Maintenance`（预留编号）、`FLOWCODE:All`（完全控制）。
- `WorkflowCodeUtil.getCodeOperateLevel()` 返回 4 级操作级别：`-1` 无权限、`0` 查看、`1` 编辑、`2` 完全控制；开启分权时按分部权限计算（`WorkflowCodeUtil.java:203-232`）。
- `operateLevel<0` 时编号维护列表返回 `noright`（`GetCodeMaintenanceListCmd.java:60-64,126-135`）。

### 日志

- 起始编号保存：`DoCodeSeqSaveCmd.java:76-97`，`SimpleBizLogger` + `BizLogContext`，记录主表 SQL。
- 预留编号新增：`DoReserveCodeSaveCmd.java:42-79`，逐条记录 `BizLogOperateType.ADD`，含客户端 IP。
- 预留编号释放：`DoCodeSeqSaveCmd.java` 对应的 `DoReserveCodeDeleteCmd.java:54-72`，软删前记录原 SQL。
- 注意：部分只读接口（`GetSeqIdCmd`、`GetReserveCodePreviewCmd`）权限校验被注释，`getLogContext()` 返回 null，属于 E9 现状。

### 帮助

- 主配置页 `WFCode.jsp:92` 未启用帮助；
- 起始编号/预留编号维护页有独立帮助页 `WorkflowCodeSeqHelp.jsp` / `WorkflowCodeSeqReservedHelp.jsp`，分权/不分权两套文案，说明“组织架构树 → 流程类型树 → 流程 → 起始/预留编号信息”的操作路径。

---

## 10. SpringBlade 落地现状与差距

### 10.1 已实现

| E9 能力 | SpringBlade 现状 |
|---|---|
| 流程级启用编号 | `wf_odoc_process_set.number_field_key` 非空即启用 |
| 编号字段 | `WfOdocProcessSet.numberFieldKey` |
| 生成编号出口 | `wf_node_link.number_rule`，发布期给 sequenceFlow 注入 `WfNumberLinkTakeListener` |
| 出口触发取号 | `take` 执行监听器，与 E9 `isbulidcode` 语义一致 |
| 业务表回写与幂等 | `WfOdocNumberAssignListener.assignAndWrite()` |
| 编号规则主表 | `wf_odoc_number` |
| 组成项（固定串/年/月/流水） | `wf_odoc_number.compose_json` |
| 年/月起始流水 | `wf_odoc_number.start_serial_json` + `serial_rule_json` |
| 预留号与描述 | `wf_odoc_number_reserved(serial, description, ...)` |
| 取号记录 | `wf_odoc_number_request` |
| 并发取号 | `UPDATE serial = CASE ...` 行锁 + 跳过有效预留号 |
| 组成项完整类型 | `compose_json` 支持 `string/field/year/month/day/serial/select/dept/subCompany/supSubCompany` 与 `enableCode` |
| 多维流水计数器 | `wf_odoc_number_seq`，按流程/表单/年月日/选择框/分部/部门独立计数 |
| 简称/编码 | `wf_odoc_number_abbr`（合并 E9 四张简称表）+ `WfOdocNumberServiceImpl.resolveSegment()` |
| 预留号完整能力 | 预览（CSV/区间）、描述、过期、占用/归还、软删除复活、重复判定含取号记录 |
| 表单侧编号控件 | `ProcessNumberControl` + `/odoc/number/form/assign|change|reserved`，透传字段必填口径 |
| 编号维护入口 | `/odoc/numbermaintenance` 及两个子入口，`NumberMaintenance.tsx` |
| 权限与日志 | `StartCode:Maintenance` / `ReservedCode:Maintenance` / `FLOWCODE:All`，四级操作级别，`wf_number_biz_log` |

### 10.2 已补齐与仍 deferred 的能力

| 项目 | 状态 | 说明 |
|---|---|---|
| 组成项类型 / 日粒度 / 多维流水 / 简称编码 | 已补齐 | 迁移 `V2026.12.02_003`，引擎 `WfOdocNumberServiceImpl` + `WfOdocNumberSeqServiceImpl` |
| 起始编号区间与预留号预览 | 已补齐 | T4/T5 接口 + 前端表格/预览；范围查询以当前维度表 + 前端过滤实现，未做后端分页 |
| 表单侧重新取号 / 选用预留号 / 手工改号 | 已补齐 | T6；改号同时更新业务表、`wf_odoc_number_request`、预留号 `has_used`，必填状态由节点权限/布局属性兜底 |
| 编号维护独立入口 | 已补齐 | T7；菜单迁移 `V2026.12.02_004`，两子页签复用 T4/T5 接口 |
| 权限级别与业务日志 | 已补齐 | T8；维护接口显式 `maintenance=true` 才校验，避免影响设计器配置与普通表单取号；迁移 `V2026.12.02_005` |
| 真实外部 provider（邮件审批/SAP/文档权限/外部附件清理） | deferred | 用户明确「暂时没有可以预留在那边」，未接入；不属于流程编号主链路 |

### 10.3 关键文件

- `springBlade/blade-service/blade-workflow/src/main/java/org/springblade/workflow/odoc/entity/WfOdocNumber.java`
- `.../odoc/service/impl/WfOdocNumberServiceImpl.java`
- `.../odoc/number/WfOdocNumberAssignListener.java`
- `.../odoc/number/WfNumberLinkTakeListener.java`
- `springBlade/doc/sql/migration/V2026.12.02_002__wf_odoc_number_advanced.sql`
- `ant-design-pro/src/pages/FormMode/WorkflowDesign/settings/ProcessNumberSettings.tsx`

---

## 11. 验收口径

一个流程编号功能达到 E9 等价，应至少满足：

1. 普通流程也能启用编号，不要求必须是公文流程。
2. 编号字段来自当前流程绑定表单，可新增字段。
3. 生成编号出口按连线选择，可多选。
4. 只有流程走过勾选出口才取号；退回/未勾选出口不取号。
5. 编号组成可排序、可增删、可预览。
6. 流水规则支持流程/日期维度拆分（远期支持机构/选择框）。
7. 起始编号可按年/月设置并生效。
8. 预留号支持区间录入、描述、释放，取号时自动跳过。
9. 编号字段已有值时不重复取号。
10. 表单侧手工改号后，占用记录/预留号状态保持一致。
11. 支持重新取号、选用预留号、手工改号，并透传字段必填状态。
12. 选择框/机构组成项支持简称或编码取值。
13. 预留号新建有完整编号预览；重复判定包含已取号记录。
14. 起始编号/预留编号维护有独立入口、权限级别与业务日志。

---

## 12. 附：E9 关键源码索引

| 主题 | 文件 |
|---|---|
| 主页面 | `D:\Weaver2020\ecology\workflow\workflow\WFCode.jsp` |
| 添加组成项 | `D:\Weaver2020\ecology\workflow\workflow\WFCodeAdd.jsp` |
| 保存动作 | `D:\Weaver2020\ecology\workflow\workflow\coderOperation.jsp` |
| 起始编号 | `WorkflowCodeSeqSet.jsp` / `WorkflowCodeSeqSetList.jsp` / `DoCodeSeqSaveCmd.java` |
| 预留编号 | `WorkflowCodeSeqReservedSet.jsp` / `GetReserveCodeNewInfosCmd.java` / `DoReserveCodeSaveCmd.java` |
| 编号维护服务 | `com/engine/workflow/service/impl/WorkflowCodeMaintenanceServiceImpl.java` |
| 运行期取号 | `weaver/system/code/CodeBuild.java` |
| 出口触发 | `weaver/workflow/request/RequestManager.java` / `RequestNodeFlow.java` / `OdocRequestManagerBiz.java` |
| 表单侧编号显示/改号 | `D:\Weaver2020\ecology\workflow\request\WorkflowCodeIframe.jsp` |
| 编号维护列表 | `com/engine/workflow/cmd/codeMaintenance/GetCodeMaintenanceListCmd.java` / `LoadCodeMaintenanceTreeCmd.java` |
| 简称/编码设置 | `WorkflowShortNameSetting.jsp` / `WorkflowDeptAbbr.jsp` / `WorkflowSubComAbbr.jsp` / `WorkflowSupSubComAbbr.jsp` |
| 帮助页 | `WorkflowCodeSeqHelp.jsp` / `WorkflowCodeSeqReservedHelp.jsp` |
| 业务日志 | `DoCodeSeqSaveCmd.java` / `DoReserveCodeSaveCmd.java` / `DoReserveCodeDeleteCmd.java` |
