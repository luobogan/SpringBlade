# 非管理员账号端到端测试记录（全流程费用报销 defId=107）

- 测试日期：2026-12-17
- 环境：dev（前端 http://192.168.1.5:8000，网关 81，blade-workflow 8111，MySQL blade 库）
- 流程定义：`全流程费用报销`（defId=107，当前部署 `comprehensive_expense_approval_full:15:758123`，draft_revision=17）
- 普通账号（均非 administrator）：`yty`(袁婷煜, 申请人/部门领导/部门主管/分管领导/会签/合规/补充)、`cjy`(曹嘉岳, 财务审核)、`xjt`(熊俊涛, 财务经理)、`xke`(熊凯恩, 出纳)、`dqy`(总经理)、`mfy`(毛芳宇, 分管领导/法务/被征询人)
- 所有写操作均通过真实前端页面（Playwright 驱动真实浏览器点击），无跳过、无兜底。
- 结论：共发现并修复 **5 个缺陷**（B1~B5），全部复测通过；完整跑通并归档 **7 个实例**，覆盖全部分支与主要审批动作。

## 一、缺陷清单（现象 + 复现步骤 + 修复 + 验证）

### B1 归档日志的归档人显示为最后办理人，而非归档节点操作者（发起人）

- **现象**：实例归档后，`GET /blade-workflow/instance/{id}/logs` 最后一条「归档」记录的 `operatorName` 显示为最后一个审批节点办理人（如出纳 熊凯恩），而不是归档节点配置的操作者（创建人本人，opType=17）。
- **复现步骤**：
  1. 用 `yty` 发起 defId=107 的报销流程并走完所有节点至归档；
  2. 调用 `GET /blade-workflow/instance/{id}/logs` 查看最后一条记录。
- **根因**：`WfInstanceServiceImpl.appendArchiveRecord` 读侧合成归档日志时，直接取 `last.getOperator()`（最后一条业务日志的操作者），没有按归档节点配置的操作者解析。
- **修复**：`springBlade/blade-service/blade-workflow/src/main/java/org/springblade/workflow/service/impl/WfInstanceServiceImpl.java` 的 `appendArchiveRecord`：优先 `operatorResolver.resolve(inst.getDefId(), archiveKey, inst.getId(), starter, starter)` 取归档节点第一操作者，解析失败/为空再回退 `last.getOperator()`。
- **验证**：重启后查询已归档实例 5062 / 5071 / 5082 / 5616 / 5632 / 6690 / 6700，最后一条归档日志 `operatorName` 均为发起人「袁婷煜」。

### B2 「我的请求」页点击「终止」调用的是暂停接口（status=4），实例未真正终止

- **现象**：在「我的请求」页对运行中实例点击「终止」，后端调用的是 `POST /instance/{id}/stop`（暂停），实例状态变为 4（暂停），流程仍可继续流转，并非终止/作废。
- **复现步骤**：
  1. 用普通账号 `yty` 发起一个流程实例；
  2. 打开 `/workflow/request`，对运行中的该实例点击「终止」并确认；
  3. 抓包/查库：请求为 `/instance/{id}/stop`，`wf_instance.status=4`、`ACT_HI_PROCINST.STATE_='running'`。
- **根因**：`Request.tsx` 的 `handleStop` 误用 `stopInstance(id)`（暂停语义）。
- **修复**：`ant-design-pro/src/pages/Workflow/Request/Request.tsx` 的 `handleStop` 改为 `cancelInstance(record.id, '申请人终止')`（`POST /instance/{id}/cancel`），并调整 import。
- **验证**：对实例 5630 在 `/workflow/request` 点「终止」，请求 `POST /blade-workflow/instance/5630/cancel?opinion=申请人终止` 返回 200「已撤销」；`wf_instance.status=3`、`current_node_key=''`、`ACT_RU_TASK` 无残留、`ACT_HI_PROCINST.STATE_='cancelled'`、`DELETE_REASON_='撤销'`。

### B3 被征询人打开征询办理页看不到「征询转办」入口，且表单可编辑、宿主菜单可见

- **现象**：被征询人（如 `mfy`）通过消息中心链接 `.../workflow/create/start?defId=107&mode=instance&instanceId=<id>&nodeKey=<key>&consultId=<extId>` 打开办理页时：
  1. 页面按「宿主办理人」渲染，出现提交/退回等宿主菜单，且表单可编辑；
  2. 菜单中过滤掉了 `consultTransfer`，被征询人无法执行「征询转办」；
  3. 征询转办接口由被征询人本人调用时，前端传入的 taskId 不是宿主任务 ID，导致定位错误。
- **复现步骤**：
  1. `yty` 在 `Task_DeptLeader` 对 `mfy` 发起「意见征询（需反馈）」，记录 `wf_ext_task.id`；
  2. 用 `mfy` 打开带 `consultId=<extId>` 的办理页；
  3. 观察头部操作按钮与表单可编辑状态，尝试点击「征询转办」。
- **根因**：`InstanceFlow.tsx` 未区分征询态：`formEditable` 未排除 `consultMode`；菜单未按征询态收敛；征询态待办 taskId 未使用宿主任务 ID；`Start.tsx` 未把 `consultCtx.taskId` 传给 `InstanceFlow`。
- **修复**：
  - `ant-design-pro/src/pages/Workflow/Create/InstanceFlow.tsx`：新增 `consultHostTaskId` prop；`formEditable = !preview && !consultMode && (...)`；征询态菜单仅保留 `['print','opinion','attach','consultTransfer']`；非征询态过滤掉 `consultTransfer`；征询态待办解析优先使用 `consultHostTaskId`。
  - `ant-design-pro/src/pages/Workflow/Create/Start.tsx`：向 `InstanceFlow` 传 `consultHostTaskId={consultCtx?.taskId != null ? String(consultCtx.taskId) : undefined}`。
- **验证**：实例 5632 上对 `mfy` 发起需反馈征询（extTaskId=2133507314980847617，宿主任务 5633）：
  - `mfy` 打开征询页，页面只显示「提交征询意见」「征询转办」两个按钮，无提交/退回/转办等宿主菜单；
  - 点击「征询转办」→ 选 `cjy` → `POST /blade-workflow/consult/2133507314980847617/transfer` 返回 200「已转办征询」；`wf_ext_task.assignee=608`、`original_user=279`；
  - `cjy` 打开同一链接点击「提交征询意见」→ `POST /consult/5633/reply` 返回 200「已回复」，`status=1`；宿主 `yty` 随后可正常审批推进。

### B4 普通账号作为发起人无法终止自己的实例（接口角色限制过严）

- **现象**：`POST /blade-workflow/instance/{id}/cancel` 在控制器上有 `@PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)`，普通发起人（非流程管理员角色）调用终止会被权限拦截，与「我的请求」页发起人可终止自己流程的产品语义不符。
- **复现步骤**：
  1. 用普通账号 `yty` 发起实例；
  2. 在「我的请求」页点击「终止」。
- **根因**：`WfInstanceController.cancel` 方法上额外声明了流程管理角色校验，而服务层 `requireStarterOrAdmin` 已做「发起人本人或管理员」兜底。
- **修复**：`springBlade/blade-service/blade-workflow/src/main/java/org/springblade/workflow/controller/WfInstanceController.java`：移除 `cancel` 上的 `@PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)`，保留 `@PreAuth(WorkflowConstant.HAS_AUTH)`，由服务层 `requireStarterOrAdmin` 鉴权。
- **验证**：与 B2 同一轮验证：普通账号 `yty` 终止 5630、6709 均 200「已撤销」，实例状态 3、引擎实例 cancelled、无残留待办。

### B5 征询转办会清空原征询意见正文（新被征询人看不到原问题）

- **现象**：被征询人执行「征询转办」后，`wf_ext_task.opinion`（原征询内容）被覆盖为空字符串，转办后的新被征询人打开征询页/消息看不到原征询问题。
- **复现步骤**：
  1. `yty` 在 `Task_DeptLeader` 对 `mfy` 发起「意见征询（需反馈）」，填写征询内容「征询转办测试」；
  2. `mfy` 打开征询页点击「征询转办」转给 `cjy`；
  3. 查 `wf_ext_task`：`opinion` 由「征询转办测试」变为空串。
- **根因**：`WfConsultServiceImpl.transfer` 无条件执行 `mine.setOpinion(dto.getOpinion())`；征询转办弹窗只有目标人选择、没有说明输入框，前端传入的 `opinion` 是办理页「签字意见」的残留值（通常为空），导致原征询正文被覆盖。
- **修复**：`springBlade/blade-service/blade-workflow/src/main/java/org/springblade/workflow/service/impl/WfConsultServiceImpl.java` 的 `transfer`：仅当原 `opinion` 为空且本次显式带了非空说明时才补写，否则保留原征询内容。
- **验证**：重新打包重启后，实例 6709 上对 `mfy` 发起征询（内容「B5原征询内容保留测试」）→ `mfy` 转办给 `cjy` → `POST /consult/2133513960176029697/transfer` 200「已转办征询」，查库 `assignee=608`、`original_user=279`、`opinion='B5原征询内容保留测试'`（未被清空）。

## 二、端到端覆盖矩阵（全部真实 UI 操作、普通账号）

| 实例 | eeramt / payamt | 覆盖场景 | 结果 |
|------|-----------------|----------|------|
| 5062 | 2000 / 1500 | 小额直通财务审核；会签(cjy+yty)；催办/超时设置/意见征询+收回 | 已归档 |
| 5071 | 8000 / 5000 | 中额经分管领导(或签 yty) → Gate_Level → 财务审核 → 出纳付款 | 已归档 |
| 5082 | 30000 / 0 | 大额经分管领导(mfy) → 总经理(dqy) → 财务审核 → 无需付款跳过出纳直接归档 | 已归档 |
| 5616 | 1200 / 1000 | 财务审核「前加签」mfy、合规会签「后加签」mfy，加签人审批后流转 | 已归档 |
| 5632 | 1000 / 500 | 退回发起人、转办、传阅/抄送、意见征询（需反馈/不需反馈/收回/转办）、审批人撤回（已办页）、退回「直达本节点」重提跳过中间节点、会签加签后驳回重提保留加签人、征询转办给 cjy 并回复 | 已归档 |
| 6690 | 1500 / 1200 | 保存草稿 → 「我的请求-草稿」继续填写 → 提交（草稿原地提升为运行实例）→ 全流程至归档 | 已归档 |
| 6700 | 3000 / 1000 | 边界值 eeramt=3000（≤3000 分支，不经分管领导）→ 全流程至归档 | 已归档 |
| 5630 | 1000 / 500 | 「我的请求」页「终止」→ cancel 作废（B2/B4 验证） | 已终止(status=3) |
| 6692 | 800 / 600 | 保存草稿 → 「我的请求-草稿」删除草稿（软删实例+清理业务行） | 已删除 |
| 6709 | 1200 / 800 | 征询转办保留原征询内容（B5 验证） | 已终止(status=3) |

补充核验：
- 各归档实例：`wf_instance.status=1`、`current_node_key=''`、`ACT_RU_TASK` 无残留、`ACT_HI_PROCINST.STATE_='completed'`、最后归档日志操作者为发起人。
- 审批人撤回（5632）：`POST /instance/5632/withdraw-by-handler` 返回 200，`data='Task_DeptLeader'`，当前节点拉回 `Task_DeptLeader`，生成新任务 5635，原 `Task_DeptDirector` 待办被清除。
- 退回直达本节点（5632）：`Task_DeptDirector` 退回至 `Task_Create` 并选「直达本节点」；`yty` 在 `Task_Create` 重提后直接到达 `Task_DeptDirector`（跳过 `Task_DeptLeader`）。
- 加签后驳回重提（5632）：`Task_FinAudit` 前加签 `mfy` 后由 `cjy` 退回 `Task_Create`；重提逐级回到 `Task_FinAudit` 时任务为 3 条（`cjy`、`yty`、`mfy`），加签人保留。
- 传阅/抄送、征询（需反馈/不需反馈）、征询收回、转办均通过真实页面验证接口返回 200 且数据落库正确。

## 三、其他观察（未作为缺陷修改）

1. 设计器菜单字典 `MENUS_OPTIONS` 中的 `forwardRetract`（转发收回）在办理页无独立实现；`resolveMenuAction` 返回 `unsupported`，点击会提示「在办理页暂未接入」，不会误触发其它动作。如需该能力需单独排期。
2. 抄送（`circulate`）目前没有「抄送收回」接口/入口，与设计器菜单能力一致（仅转发/抄送写入 `wf_ext_task`）。
3. `yty` 因身兼多角色（部门领导、部门主管、分管领导、会签、合规、申请人补充），多个连续节点由其同一人办理，属测试账号角色配置导致，非缺陷。
4. 「我的请求」列表发起时间显示与 DB `start_time` 存在 1 秒差（前端格式化/时区舍入），不影响功能。
5. 已办页「撤回」操作时浏览器偶发一次 `reactName.nodeName.toLowerCase is not a function` 的页面错误（未复现于普通页面加载，撤回本身接口与状态正确），暂记为观察项。

## 四、变更文件清单

后端（已重新打包并重启 blade-workflow 验证）：
- `blade-service/blade-workflow/src/main/java/org/springblade/workflow/service/impl/WfInstanceServiceImpl.java`（B1）
- `blade-service/blade-workflow/src/main/java/org/springblade/workflow/controller/WfInstanceController.java`（B4）
- `blade-service/blade-workflow/src/main/java/org/springblade/workflow/service/impl/WfConsultServiceImpl.java`（B5）

前端（dev server 热更新生效；发布前需正式构建）：
- `ant-design-pro/src/pages/Workflow/Request/Request.tsx`（B2）
- `ant-design-pro/src/pages/Workflow/Create/InstanceFlow.tsx`（B3）
- `ant-design-pro/src/pages/Workflow/Create/Start.tsx`（B3）

测试脚本（`springBlade/log/`）：
- 新增 `run_consult_transfer.cjs`、`run_save_draft.cjs`、`run_draft_resume.cjs`、`run_draft_delete.cjs`、`run_done_withdraw.cjs`、`probe_consult_page.cjs`、`probe_consult_dom.cjs`、`probe_consult_modal.cjs`、`probe_reject_modal.cjs`、`debug_page.cjs` 等。
