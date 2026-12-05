# 工作流网关配置 UI 与默认分支方案

> 版本：2026-12-04  
> 适用流程定义示例：`2128150506082742273`（E2E-差旅业财联动独立流程-v4）  
> 状态：网关配置 UI、默认出口、网关体检、模拟网关语义与路由留痕均已落地；
> `wf_node_link.is_default` 迁移脚本需按各环境人工执行，dev 数据未改动。

---

## 1. 背景与结论

设计器当前把 5 类网关统一映射为 `nodeType=7`：

- 排他网关（`bpmn:ExclusiveGateway`）
- 并行网关（`bpmn:ParallelGateway`）
- 包容网关（`bpmn:InclusiveGateway`）
- 事件网关（`bpmn:EventBasedGateway`）
- 复杂网关（`bpmn:ComplexGateway`）

后端映射证据：

- `WfDefinitionServiceImpl#nodeTypeOf`：`Gateway → 7`
- `WfBpmnExtensionReader#syntheticNode`：非 UserTask 元素统一覆盖 `nodeType=7`

结论：

1. 网关由 Flowable 引擎自动流转，**不生成 Task**；
2. 运行期不读网关的操作者和 `extJson.settings`；
3. 设计期发布门禁、节点校验、模拟测试均跳过网关的操作者/表单校验；
4. 因此「操作者」「节点设置」对网关无效，已置灰；
5. 网关真正需要配置的是：
   - 排他/包容：出口条件，将来还要支持默认出口；
   - 事件网关：下游中间捕获事件定义；
   - 复杂网关：`activationCondition`（注意：当前 Flowable 版本不消费，仅作为 BPMN 扩展记录）；
   - 并行网关：无需条件，只要连线正确；
   - 所有网关：节点名称仅用于展示和日志。

---

## 2. 已落地的 UI 改动

### 2.1 操作者 / 节点设置置灰

文件：`ant-design-pro/src/pages/FormMode/WorkflowDesign/NodeDetail.tsx`

- 选中 `nodeType=7` 节点时：
  - 「操作者」页签 `disabled`
  - 「节点设置」页签 `disabled`
- 若父组件当前停留在上述页签，自动回落到「基本属性」，避免空白面板。
- 基本属性仍保留，但其中审批方式、合并类型、合并阈值、允许退回、允许转办、自动批准、启用签章对网关无业务意义；目前仍可编辑，仅作展示/落库，不影响流转。

### 2.2 节点信息表格同步收口

文件：`ant-design-pro/src/pages/FormMode/WorkflowDesign/NodeInfoTable.tsx`

网关行的以下列显示 `—` 并去掉编辑入口：

- 操作者
- 表单内容/布局
- 操作菜单
- 节点前/后附加操作
- 其余节点设置项
- 超时规则
- 自定义操作

### 2.3 出口信息锁定的网关闸门

文件：`ant-design-pro/src/pages/FormMode/WorkflowDesign/LinkDetail.tsx`

此前 `LinkDetail` 用 `nodes.every(n => n.testStatus === 1)` 判断出口是否可编辑，而网关没有操作者/表单、无法测试，导致 `allTested` 恒为 `false`，网关出口条件被锁死。

已改为与 `LinkInfoPanel.tsx` 一致：

```ts
const testableNodes = nodes.filter((n) => Number(n.nodeType) !== 7);
const allTested = testableNodes.length > 0 && testableNodes.every((n) => n.testStatus === 1);
```

### 2.4 新增「网关配置」页签

文件：`NodeDetail.tsx`

网关节点现在显示 4 个页签：

- 基本属性（可用）
- 操作者（灰）
- 节点设置（灰）
- **网关配置（新增，可用）**

#### 复杂网关

提供 `activationCondition`（UEL 表达式）输入框。

保存逻辑：

```ts
modeling.updateProperties(element, {
  activationCondition: body ? moddle.create('bpmn:Expression', { body }) : undefined,
});
```

实测结果：填入 `${amount > 500}` 并保存后，草稿 BPMN 出现：

```xml
<bpmn:activationCondition>${amount &gt; 500}</bpmn:activationCondition>
```

清空后再次保存，节点恢复原状，测试数据已还原。

> ⚠️ 重要修正：以上只证明 UI 能把表达式写进 BPMN 文本。当前仓库 Flowable 8.1.0 的
> `org.flowable.bpmn.model.ComplexGateway` **没有 `activationCondition` 字段**，引擎源码中也没有
> BPMN 网关对该属性的读取逻辑（仅 CMMN `ReactivationRule` 有同名概念）。因此该表达式目前是
> **BPMN 扩展记录，不会被 Flowable 执行**，不等同于「节点后附加操作」或出口条件。

#### 事件网关

自动读取网关下游的中间捕获事件（`bpmn:IntermediateCatchEvent`），逐个配置：

| 类型 | UI 字段 | 写入 BPMN |
|---|---|---|
| 定时器 | `timeDuration / timeDate / timeCycle` + 表达式 | `bpmn:TimerEventDefinition` + `bpmn:Expression` |
| 消息 | 消息名称 | `bpmn:MessageEventDefinition` + `bpmn:Message`（rootElements 自动创建/复用） |
| 信号 | 信号名称 | `bpmn:SignalEventDefinition` + `bpmn:Signal`（rootElements 自动创建/复用） |
| 不设置 | 无 | `eventDefinitions: []` |

保存逻辑走 `modeling.updateProperties`，触发 `commandStack.changed`，画布 700ms 自动保存到草稿 BPMN。

验证情况：

- 在 `FT-五类网关与用户任务`（defId `2127335280592584705`）上验证了事件网关/复杂网关页签识别、表达式输入和保存链路；
- 该流程没有下游中间捕获事件，因此事件网关的落库只验证了代码与 UI 提示，未做完整落库实测。

---

## 3. 各类网关当前可行配置清单

| 网关 | 节点名称 | 出口条件 | 默认分支 | 专用配置 | 备注 |
|---|---|---|---|---|---|
| 排他网关 | 需要 | 核心；决定走哪支 | 待实现 | 无 | 条件在「出口信息」配 |
| 包容网关 | 需要 | 有意义；多支可同时满足 | 待实现 | 无 | 条件在「出口信息」配 |
| 并行网关 | 需要 | 不需要 | 不适用 | 无 | 所有出口都走 |
| 事件网关 | 需要 | 一般不靠条件 | 不适用 | 网关配置页配下游中间事件 | 由 Flowable 原生事件语义决定 |
| 复杂网关 | 需要 | 可配 | 不适用 | 网关配置页配 activationCondition | 当前 Flowable 不消费该属性，仅记录到 BPMN；无实际路由效果 |

无效配置（已置灰或显示 `—`）：操作者、操作菜单、前后附加操作、字段权限、签字意见、子流程、异常处理、二次认证、字段校验、退回设置、超时、自定义操作。

---

## 4. 排他/包容网关默认分支：实现方案（已落地，迁移脚本待执行）

### 4.1 目标

为排他网关和包容网关的出口增加「默认出口」配置：

- 画布上设置 BPMN 原生 `gateway.default` 属性；
- 出口信息表格/详情能显示和维护「是否默认出口」；
- 默认出口不携带 `conditionExpression`；
- 部署、模拟运行和后端读源都按 Flowable 原生语义处理。

### 4.2 事实源

**BPMN 原生 `default` 属性是唯一事实源。**

示例：

```xml
<bpmn:exclusiveGateway id="Gateway_Amount" default="Flow_Default">
  ...
</bpmn:exclusiveGateway>
<bpmn:sequenceFlow id="Flow_Default" sourceRef="Gateway_Amount" targetRef="Task_End" />
```

`wf:link@isDefault` 只作为展示/同步字段，不参与 Flowable 路由决策。

### 4.3 现有后端基础

后端已经有默认流的兼容处理：

- `ProcessServiceImpl#sanitizeForDeploy`
  - 正则 `GATEWAY_WITH_DEFAULT` 匹配 `exclusiveGateway|inclusiveGateway` 的 `default` 属性；
  - `stripDefaultFlowCondition` 剔除默认流上的冗余 `conditionExpression`；
  - 原因：Flowable 语义校验 `flowable-exclusive-gateway-condition-on-seq-flow` 拒绝「默认流带条件」。
- `WfDefinitionServiceImpl` 部署时会注入 `conditionExpression`（约 2766-2806 行），当前没有跳过默认流，需要在新方案中补上跳过逻辑。
- `WfDefinitionServiceImpl#walkNode` 模拟运行按 `conditionExpr` 求值选分支，当前没有默认流兜底，需要补。

### 4.4 前端改动点

#### 4.4.1 扩展契约

文件：

- `bpmnExtension.ts`
- `wfModdle.json`

为 `WfLinkExt` 增加：

```ts
isDefault?: string; // '1' = 默认出口
```

并在 `wfModdle.json` 的 `WfLink` 定义中声明同名属性。

#### 4.4.2 出口信息表格

文件：`LinkInfoPanel.tsx`

- 在出口列表增加「默认出口」列；
- 仅当出口的源节点是排他/包容网关时显示可操作开关；
- 一个网关最多一个默认出口，设置新出口时自动取消其它出口的 `isDefault`。

#### 4.4.3 出口详情/条件弹窗

文件：`LinkDetail.tsx`、`useLinkActions.tsx`、`ConditionBuilder.tsx`

- 条件弹窗增加复选框「设为默认出口」；
- 勾选后：
  - 清空该流上的 `conditionExpression`；
  - `conditionCn` 显示为「默认分支」（或保留用户填写的中文说明）；
  - 调用 `modeling.updateProperties(gatewayElement, { default: flowBusinessObject })`；
  - 其它兄弟出口的 `isDefault/wf:link` 标记清除；
- 取消勾选时：
  - `gateway.default = undefined`；
  - 恢复普通条件配置。

#### 4.4.4 读取回显

`useLinkActions`/`LinkInfoPanel` 读取出口时，除 `wf:link.isDefault` 外，还应以画布上 `gateway.default?.id === flow.id` 为准校正，避免展示与 BPMN 漂移。

### 4.5 后端改动点

#### 4.5.1 读源补充默认出口标记

文件：

- `BpmnExtensionUtil`
- `WfBpmnExtensionReader`
- `WfNodeLink`（如无字段则新增 `isDefault`）

从网关的 `default` 属性派生出口的 `isDefault`，返回给出口信息表格。

#### 4.5.2 条件注入跳过默认流

文件：`WfDefinitionServiceImpl`（约 2766-2806 行）

注入 `conditionExpression` 前判断该 flow 是否为其 source gateway 的 default：

```java
if (sourceGateway != null && sourceGateway.getDefault() == flow) {
    continue;
}
```

避免发布前刚剥离、发布时又写回。

#### 4.5.3 模拟运行支持默认分支

文件：`WfDefinitionServiceImpl#walkNode`（约 3259-3267 行）

当前逻辑：按 `conditionExpr` 求值，命中则走对应分支。

补充：

1. 先求值非默认分支；
2. 全部不成立时；
3. 若网关配置了 default，走 default 分支；
4. 否则保持现有「无路」结果并给出提示。

#### 4.5.4 发布门禁

文件：`WfDefinitionServiceImpl#validateForDeploy`（约 2552-2663 行）

对排他/包容网关增加非阻断校验或硬校验：

- 多条出口且无默认出口时，非默认出口必须配置条件；
- 默认出口不应带条件（若导入的旧 XML 带条件，由 `stripDefaultFlowCondition` 自动剥离并记录 info 日志）；
- 一个网关最多一个默认出口（BPMN 属性天然保证，但需校验 `wf:link` 展示字段一致）。

### 4.6 验收标准

1. 设计器选中排他/包容网关出口，可勾选「默认出口」；
2. 勾选后画布 BPMN 生成 `gateway.default="Flow_x"`，该流无 `conditionExpression`；
3. 其它出口条件保留，默认流中文描述可回显；
4. 发布成功，不触发 Flowable `Default sequenceflow has a condition` 校验错误；
5. 模拟运行时，所有条件均不成立时走默认分支；
6. 取消默认后，网关 `default` 属性移除，出口恢复普通条件配置；
7. 导入存量带默认流的 BPMN 时，`stripDefaultFlowCondition` 仍能正确剥离冗余条件。

---

## 5. 现存流程网关使用核查与处理方案

### 5.1 核查结论（defId `2128150506082742273`）

对草稿 BPMN、已部署 BPMN 和 E2E 实例轨迹三方核对：

- **已部署模型**（`proc_def_id=tf_e2e_finance_linkage:8:555528`，deployment `555525`）：
  - `GW_PaymentMode`（办理方式判断）= **排他网关**
    - `Flow_ToFinance → Task_Deliver`，条件 `${payment_mode == 'FINANCE'}`
    - `Flow_ToSelf → Task_SelfBranch`，无条件（兜底分支）
  - `GW_NeedPay`（进入付款）= **排他网关**，仅 1 条出线，无条件。
- **实际运行轨迹**（实例 `2128486124285378562`）：
  - `act_hi_actinst` 有 `GW_PaymentMode / ACT_TYPE_=exclusiveGateway` 记录；
  - 因提交值 `payment_mode='1'`，走 `Flow_ToSelf → Task_SelfBranch`。
  - 结论：**网关确实被引擎执行并起了路由作用**，不是「光画了个元素」。
- **当前草稿模型**：
  - `GW_PaymentMode` 被改成了 **并行网关**，两条出线都没有条件；
  - `GW_NeedPay` 仍是单出线排他网关，无条件。

因此「看起来没用」的根因是：

1. 运行期读的是**已部署模型**，设计器看到的是**草稿模型**，两边网关类型不一致；
2. 兜底出口没有条件，画布上不显示分支判断，容易被当成没用；
3. 单出线网关（如 `GW_NeedPay`）天然没有分流效果；
4. 网关没有操作者/节点设置可填，设计面板显得"空"。

> ⚠️ 风险提示：当前草稿把「办理方式判断」改成了并行网关且两条出线无条件，若直接发布，会变成**两条分支同时执行**，与已验证的排他路由不一致。发布前必须先修正。

### 5.2 处理方案

| 方案 | 做法 | 适用 |
|---|---|---|
| A. 修正当前流程草稿 | 把 `GW_PaymentMode` 改回排他网关；给 `Flow_ToFinance` 配条件、给 `Flow_ToSelf` 设为默认出口（待第 4 节 UI 实现，或先保持无条件兜底）；`GW_NeedPay` 若不需要分支则删掉网关直连 | 立即可做 |
| B. 草稿/已部署差异提示 | 设计器顶部显示「存在未发布变更」；网关配置页并排显示草稿与已部署的网关类型、出口条件 | 防止再次误判/误发布 |
| C. 网关体检 | 发布前检查：排他/包容多出口缺条件或缺默认、并行 fork/join 不对称、事件网关无下游捕获事件、复杂网关不被当前 Flowable 支持 | 发布门禁 |
| D. 运行可见性 | 流程监控/节点日志展示「经过网关、命中条件、最终分支」，直接读 `act_hi_actinst` + `conditionCn` | 验证与运维 |
| E. 默认分支 UI | 按第 4 节实现 `gateway.default` 配置 | 排他/包容网关必备能力 |

### 5.3 默认分支必须显式、可解释

当前 `Flow_ToSelf` 靠「没有 conditionExpression」成为兜底分支。Flowable 排他网关在**所有条件都不成立且没有显式 default** 时会报「找不到出口」错误或导致流程中断，所以无条件出口实际上承担了兜底作用；但它是隐式的，配置人和审批人都看不出「为什么走这里」。

设计要求：

1. **显式化**：排他/包容网关的多出口场景必须有一个明确的默认出口，设置 BPMN 原生 `gateway.default`，不再依赖「某条线碰巧没写条件」。
2. **文案化**：默认出口必须填写中文说明（`conditionCn`），例如「其他情况：OA独立报销分支」；出口信息表格直接显示该文案，而不是空白条件。
3. **校验化**：发布前检查——多出口排他/包容网关若存在无条件出口但未标记为默认出口，给出警告；若既无默认出口又存在条件全部不命中的可能，硬拦截。
4. **可追溯**：流程流转时记录网关路由决策，至少包含：
   - 网关名称、节点 Key；
   - 本次参与判定的字段名和实际值（如 `payment_mode='1'`）；
   - 各出口条件的求值结果（如 `payment_mode == 'FINANCE' → false`）；
   - 最终命中的出口名称/目标节点，以及是否走默认分支。
   
   该记录写入流转日志/节点明细，供审批人和运维在「流程状态 → 流转记录」里查看。
5. **前端展示**：出口信息列增加「默认出口」标记；流程监控里网关节点显示徽标「命中默认分支」或「命中条件 X」。

按上面要求落地后，`payment_mode='1'` 的轨迹应能直接看到：

```text
办理方式判断：
  payment_mode='1'
  条件「财务付款」：${payment_mode == 'FINANCE'} → false
  未命中任何条件 → 走默认出口「OA独立报销分支」
```

这样即使是不熟悉流程配置的人，也能一眼看出走这条分支的原因。

建议顺序：**A → B → C → E → D**；先修正现有草稿避免误发布，再补设计器提示与门禁，最后做可见性和默认分支。

---

## 6. 网关说明提示的落点规划（已按本规划落地）

提示分三层：**设计期告诉用户怎么配**，**发布期拦截错误配置**，**运行/查看期解释为什么这么走**。

### 6.1 设计期：主提示位——「网关配置」页签

文件：`NodeDetail.tsx` 的 `gatewayTab`，现有 Alert 位于约 840-845 行。这是网关提示的主入口，选中任意网关都能看到。

| 网关 | 提示位置 | 提示文案要点 |
|---|---|---|
| 排他网关 | 网关配置页顶部 Alert | 「按出口条件选唯一分支；条件全部不成立时走默认出口。请在『出口信息』配条件/默认出口。网关不生成任务，无需操作者和节点设置。」 |
| 包容网关 | 同上 | 「满足条件的出口会同时执行；建议设默认出口兜底。条件在『出口信息』配置。」 |
| 并行网关 | 同上 | 「所有出口同时执行，入口会等待所有到达分支；不需要条件。请检查 fork/join 是否成对。」 |
| 事件网关 | 同上 + 下游事件区块（866-958 行） | 「由下游中间捕获事件触发（定时器/消息/信号）；请先在本画布追加中间捕获事件并连线，再在此配置事件类型。」 |
| 复杂网关 | 同上 + 激活条件区块（850-864 行） | 「当前 Flowable 8.1.0 不消费 activationCondition，本配置仅记录到 BPMN，不影响路由。如需复杂汇聚，请改用排他/包容网关组合或二开引擎。」 |

### 6.2 设计期：辅助提示位

| 位置 | 组件/行号 | 用途 |
|---|---|---|
| 节点信息表格网关行 | `NodeInfoTable.tsx` 的 `gatewayNa()`（约 410-416 行） | 每个显示 `—` 的单元格已有 `title` 悬浮说明；可再加一个「网关」标签，悬浮展示该类型的一句话说明 |
| 右侧栏头/画布区 | `WorkflowDesign.tsx` 1407-1414、画布说明文字 `BpmnDesigner.tsx` 1677-1681 | 选中网关时在画布菱形旁边或右侧栏头显示轻量徽标「网关·自动流转」，避免用户去找操作者 |
| 草稿/已部署差异横幅 | `WorkflowDesign.tsx` 1374-1400 的提示条位置 | 显示「草稿与已部署不一致：网关类型/出口条件已修改但未发布」，防止误判和误发布 |
| 出口信息表格 | `LinkInfoPanel.tsx` 381-389 的 Alert 之后 | 对排他/包容网关显示「出口条件说明 + 默认出口标记」，无条件出口显示「默认出口：其他情况」 |
| 出口详情/条件弹窗 | `LinkDetail.tsx` 149-153、`useLinkActions.tsx`、`ConditionBuilder.tsx` | 勾「默认出口」时展示解释：「所有条件都不成立时走这里；默认出口不要再配条件」 |

### 6.3 发布期：网关体检结果

发布入口：

- `WorkflowDesign.tsx` `handlePublish` 870-888（流程卡片、高级设置）
- `BpmnDesigner.tsx` `handleDeploy` 1472-1484（画布工具栏）

现状：只有 `message.success/error/warning` toast，没有结构化结果容器。

建议：复用 `SimulateModal.tsx` 142-197 的 `Alert + Table` 结构，或 `InstanceFlow.tsx` 1058-1096 的 `modal.confirm` 列表式弹窗，在发布前显示网关体检结果：

| 级别 | 检查项 | 提示示例 |
|---|---|---|
| 阻断 | 排他网关多出口、条件全空、无默认出口 | 「网关『办理方式判断』有 2 条出口但都没有条件，也没有默认出口，发布后会找不到路径」 |
| 阻断 | 默认出口带条件 | 「默认出口『Flow_ToSelf』带了条件，Flowable 会拒绝部署」 |
| 警告 | 无条件出口未标默认 | 「出口『Flow_ToSelf』没有条件，将被当作隐式兜底；建议显式设为默认出口」 |
| 警告 | 并行网关 fork/join 不对称 | 「并行网关『XXX』分叉 2 条但找不到汇聚点，流程可能悬挂」 |
| 警告 | 事件网关无下游捕获事件 | 「事件网关『XXX』后面没有中间捕获事件，无法确定触发条件」 |
| 警告 | 复杂网关 | 「复杂网关的 activationCondition 当前引擎不消费，不会生效」 |

### 6.4 运行/查看期：解释「为什么走这条分支」

三处入口共用 `InstanceFlow.tsx`（`ApprovalPage.tsx` 120-133、`MonitorDetailDrawer.tsx` 245-255 都是壳）：

| 位置 | 组件/行号 | 展示方式 |
|---|---|---|
| 流转意见 Timeline（首选） | `InstanceFlow.tsx` 1523-1593，接收人行 1581-1589 之后 | 网关节点增加一行路由说明：`payment_mode='1' → 条件『财务付款』false → 走默认出口『OA独立报销分支』` |
| 流程状态 Timeline | `InstanceFlow.tsx` 1647-1662 | 同上，作为只读记录展示 |
| 流程图节点悬浮面板 | `FlowDiagram.tsx` 406-434 / 487-503 | 悬浮网关菱形时显示「本次命中条件/默认分支」 |
| 流程状态表格 | `InstanceFlow.tsx` 1269-1292 `statusColumns` | 增加「路由决策」列，摘要展示命中出口 |

若后端把路由决策作为日志行下发，可直接复用 `WfLogTimeline.tsx` 62-87 的 Timeline 渲染和 14-35 的着色规则。

### 6.5 五类网关的推荐提示文案（统一口径）

- **排他网关**：满足条件的第一条出口被选中；都不满足时走默认出口。
- **包容网关**：所有满足条件的出口同时执行；都不满足时走默认出口。
- **并行网关**：所有出口同时执行，入口等待所有到达分支；不需要条件。
- **事件网关**：由下游中间捕获事件触发；请配置定时器/消息/信号。
- **复杂网关**：当前 Flowable 不消费 `activationCondition`，该配置仅作记录，不产生路由效果。

---

## 7. 已知限制

1. 自有 UI 尚未暴露五类网关类型下拉，网关差异只来自 BPMN `$type`；网关配置页通过读取画布元素的 `$type` 区分。
2. 事件网关的事件定义配置的是网关**下游中间捕获事件**，不是网关本身；画布上必须先有中间捕获事件并连线。
3. 复杂网关 `activationCondition`：本 UI 已能把表达式写入 BPMN XML，但当前 Flowable 8.1.0 的 BPMN 模型与引擎均不读取该属性，运行时不会生效。该字段目前只是 BPMN 扩展记录；若要真正生效，需要二开 Flowable 解析与行为（或在平台侧自行实现复杂网关汇聚判断）。
4. 默认分支 UI 尚未实现，当前排他/包容网关只能配置普通出口条件。
5. `NodeDetail` 基本属性中除节点名称外，其余字段对网关无业务意义，仍保留可编辑仅为兼容存量配置，后续可进一步置灰。

---

## 8. 交叉排查补充遗漏（执行记录）

> 本节为 2026-12-04 二次交叉排查结果。H1-H3、M1-M10、L1-L7 已按计划修复；
> 下表保留为修复清单与回归基线，便于后续核对。迁移脚本与 dev 数据均未执行/未改动。

### 8.1 高优先级

| # | 问题 | 位置 | 影响 | 建议 |
|---|---|---|---|---|
| H1 | 网关节点的「节点类型」仍可改成审批/提交 | `NodeDetail.tsx` 基本属性 `nodeType` Select；`NodeInfoTable.tsx` 节点类型列 | 后端仍按 BPMN 元素强制 `nodeType=7` 忽略该值，但前端 `onPatch` 会把本地 `nodes` 改成 1 → 网关配置页签消失、该节点被计入 `testableNodes` → 出口信息重新锁死 | 网关的节点类型控件改为只读 Tag，`saveBase`/表格保存跳过该字段 |
| H2 | `stripDefaultFlowCondition` 正则不认 `bpmn:` 前缀 | `ProcessServiceImpl.java:248-249,277-281` | 设计器导出的草稿带 `<bpmn:exclusiveGateway>` / `<bpmn:conditionExpression>`，正式发布消毒会静默跳过，默认流条件不会被剥离，Flowable 校验仍可能失败 | 正则加可选 `(?:bpmn:)?` 前缀，单引号也兼容 |
| H3 | 网关配置 state 可能跨节点串写 | `NodeDetail.tsx:169-210` effect | modeler 未就绪或切换节点取不到元素时提前 return，保留上一个网关的 `gatewayCfg`；保存时会拿 A 的配置写 B 的兄弟事件并提示成功 | `!bo` 时清空 state；保存前按当前 bo 再校验一次类型；监听 `commandStack.changed` 重读 |

### 8.2 中优先级

| # | 问题 | 位置 | 建议 |
|---|---|---|---|
| M1 | 复杂网关 UI 仍可能误导 | `NodeDetail.tsx:850-864` 仅有「留空由 Flowable 原生语义处理」 | 加 warning：当前 Flowable 不消费 `activationCondition`，仅记录到 BPMN，不影响路由 |
| M2 | 网关配置草稿切换时静默丢失，画布新增事件不刷新列表 | `NodeDetail.tsx:157-161,960-962` 手动保存 + effect 依赖 | 加 dirty 提示；与 H3 一起订阅 `commandStack.changed` 重读 |
| M3 | 下游中间捕获事件识别只覆盖直接 `IntermediateCatchEvent` | `NodeDetail.tsx:180-182` | 兼容 `ReceiveTask`；不认识的事件类型显示「保留原定义」并跳过保存，不要清空 |
| M4 | 消息/信号 `rootElements.push` 绕过命令栈 | `NodeDetail.tsx:808-820` | 改 `modeling.updateModdleProperties`；按 id 复用/改名，避免孤儿元素；0 命中时报错而非成功 |
| M5 | 注入 `conditionExpression` 未跳过默认流 | `WfDefinitionServiceImpl.java:2766-2806` | 发布注入前判断 `gateway.default == flow` 则跳过；测试部署也要同步消毒或至少提示 |
| M6 | 模拟运行未建模网关语义 | `WfDefinitionServiceImpl.java:3211-3300,3254-3268` | 排他取第一条命中、包容取全部、并行 fork/join、事件/复杂分别处理；补默认分支；网关日志去掉「操作者/提交/通过」 |
| M7 | 发布门禁无网关体检 | `WfDefinitionServiceImpl.java:2566-2663` | 按第 6.3 节补齐 4 类检查 |
| M8 | 条件中文说明打开即丢、自定义表达式被截断 | `useLinkActions.tsx:71-104,146-162` | 打开时读取 `wf:link.conditionCn`；弹窗保留中文说明输入；无法解析的表达式只读展示并禁止覆盖保存 |
| M9 | 网关入线也开放条件编辑 | `LinkInfoPanel.tsx:94-96,307` | 入网关的线显示「不参与条件判断」，只允许配网关出线 |
| M10 | 运行期无网关路由决策留痕 | `WfTaskServiceImpl.java:2295-2344`、`WfInstanceServiceImpl.java:3262-3334` | 记录「字段值 → 条件求值 → 命中出口/默认分支」并下发到流转意见/流程状态 |

### 8.3 低优先级 / 展示一致性

| # | 问题 | 位置 | 建议 |
|---|---|---|---|
| L1 | `WorkflowTestModal.tsx:40` 的 `NODE_TYPE` 数组缺 `6/7`，网关显示空白 | `WorkflowTestModal.tsx:40,354` | 改成 `Record<number,string>`，补 `6:'自动处理'、7:'网关'` |
| L2 | 网关测试状态永远「未测试」，但后端 `validateNode` 对网关直接放行 | `NodeInfoTable.tsx:566-578` | 显示 `—（自动流转）` |
| L3 | 网关行仍可拖拽排序 | `NodeInfoTable.tsx:462-499` | 禁用拖拽或注明网关排序无业务意义 |
| L4 | 删除网关确认文案提到操作者/字段权限/布局，对网关不准确 | `NodeInfoTable.tsx:783` | 按网关显示「将同时删除两侧出口连线」 |
| L5 | 取消态置灰跳过名单不含 `eventBasedGateway/complexGateway` | `WfInstanceServiceImpl.java:4354-4357` | 补齐两类网关 |
| L6 | 三条读源路径 `ext_json` 漂移；网关专用配置不进 `ext_json` 契约 | `WfDefinitionServiceImpl.java:728-730`、`WfBpmnExtensionReader.java:309,397` | 明确网关配置是否进入 `WfNodeExt/WfLinkExt`，统一回写规则 |
| L7 | 折叠连线代码与新物理线模型并存 | `bpmnExtension.ts:400-435,683-739`、`LinkInfoPanel.tsx:170` | 明确只维护物理线，历史折叠线只读兼容 |

### 8.4 建议执行顺序

1. **先修 H1/H2/H3**：避免误发布和错误配置。
2. **再补 M5/M7/M1/M8**：默认流、发布门禁、误导文案、条件说明。
3. **再做 M6/M10 + 第 6 节提示落点**：让网关行为和原因可见。
4. **最后处理 L1-L7**：一致性收口。

---

## 9. 相关文件索引

### 前端

- `ant-design-pro/src/pages/FormMode/WorkflowDesign/NodeDetail.tsx`
- `ant-design-pro/src/pages/FormMode/WorkflowDesign/NodeInfoTable.tsx`
- `ant-design-pro/src/pages/FormMode/WorkflowDesign/LinkDetail.tsx`
- `ant-design-pro/src/pages/FormMode/WorkflowDesign/LinkInfoPanel.tsx`
- `ant-design-pro/src/pages/FormMode/WorkflowDesign/useLinkActions.tsx`
- `ant-design-pro/src/pages/FormMode/WorkflowDesign/ConditionBuilder.tsx`
- `ant-design-pro/src/pages/FormMode/WorkflowDesign/bpmnExtension.ts`
- `ant-design-pro/src/pages/FormMode/WorkflowDesign/wfModdle.json`

### 后端

- `springBlade/blade-service/blade-workflow/src/main/java/org/springblade/workflow/service/impl/WfDefinitionServiceImpl.java`
- `springBlade/blade-service/blade-workflow/src/main/java/org/springblade/workflow/service/impl/ProcessServiceImpl.java`
- `springBlade/blade-service/blade-workflow/src/main/java/org/springblade/workflow/resolver/WfBpmnExtensionReader.java`
- `springBlade/blade-service/blade-workflow/src/main/java/org/springblade/workflow/util/BpmnExtensionUtil.java`
- `springBlade/blade-service/blade-workflow/src/main/java/org/springblade/workflow/executor/NodeActionExecutor.java`
