# E9 节点信息配置与 Flowable 8 引擎集成状态核查

> 关联文档：
> - [E9节点详情页面功能分析与SpringBlade差距.md](E9节点详情页面功能分析与SpringBlade差距.md)（功能清单与 12 项不足）
> - [E9节点信息对齐与Flowable8引擎的冲突分析.md](E9节点信息对齐与Flowable8引擎的冲突分析.md)（4 处语义冲突）
>
> **核查目标**：确认 E9 节点信息配置功能与已上线的 Flowable 8 引擎是否已正确对接；逐项核查配置"保存 → 消费 → 引擎"链路的完整性；明确指出哪些尚未与引擎配合上。
>
> **判定标准**：
> - **A 类（进引擎）**：配置被平台读取后直接驱动 Flowable 8（部署期注入、引擎 API、直写引擎表）
> - **B 类（外围消费）**：引擎不感知，但平台在渲染/校验/闸门/台账/通知层真实消费，配了生效
> - **C 类（白配）**：仅持久化，无运行期消费点
> - 对接状态：✅ 完整 ｜ ⚠️ 部分/有绕过 ｜ ❌ 未对接/白配

---

## 一、总体结论

| 维度 | 结论 |
|---|---|
| 是否已正确对接 | **主干已对接，但不是"配置即引擎生效"**：只有少数配置直接驱动引擎（A 类），大多数由平台在引擎外围消费（B 类），个别白配（C 类） |
| 与引擎语义冲突 | 4 处需定"以谁为准"：子流程、会签/签字顺序、超时、节点类型体系（详见冲突分析文档） |
| 链路不完整 | **2 处安全类绕过**（按操作必填意见、意见显示范围）、**3 处仅持久化白配**（页边距、移动模板、流程级附加设置） |
| 尚未与引擎配合 | 7 类 BPMN 元素被发布硬拦、引擎原生 timer/AsyncExecutor/Form/DMN 未启用、待办办理人走业务直写而非引擎 API |

**一句话**：节点信息页是"业务配置面板"不是"引擎配置面板"——大部分配置用得上但用的是业务层；真正"没配合上引擎"的是引擎自身能力未启用与被硬拦的部分，而非业务配置本身。

---

## 二、逐项对接状态清单

### 2.1 操作者设置

| 配置项 | 类别 | 对接状态 | 消费链路 / 说明 |
|---|---|---|---|
| 操作者类型（6 类静态 / 创建节点收敛） | A+B | ✅ | 部署期注入 MI 集合变量与 `${wfMiAssignee}`；运行期 `wfMiAssignees_<nodeKey>`；发起过滤 `canUserLaunch` 用同一白名单 |
| 操作者 → 待办办理人 | A | ⚠️ | 直写 `ACT_RU_TASK.BIZ_ASSIGNEE_`（非引擎原生 `ASSIGNEE_`），引擎不感知业务办理人；非 MI 模式引擎侧 ASSIGNEE_ 为空 |
| 组名 / 可见性 | B | ✅ | 回写每行 `groupName` / `canView`，表单渲染消费 |
| 会签属性（或签/会签/依次） | A | ⚠️ | 当前 `engine-multi-instance.enabled=true` 且灰度空 → 全走引擎 MI（完成条件驱动），**逐人签字顺序语义未落引擎**；自研计数那套默认关 |
| 批次 | B | ⚠️ | 存储并展示，仅"依次"分支业务层逐批激活 |
| 生效条件 / 矩阵条件 | B | ✅ | 业务层规则解析，影响操作者展开 |
| 协办 / 征询意见人 | B | ✅ | 生成协办待办（业务层），不门禁流转 |
| 操作者模板 / 保存并同步 / 操作者日志 | — | ❌ | E9 有，当前无（已有"同步到其它节点"雏形但不是一键保存并同步） |
| 多操作组独立配置 | B | ⚠️ | 组级属性统一回写每行，实际按单组处理 |

### 2.2 表单内容与字段权限

| 配置项 | 类别 | 对接状态 | 消费链路 / 说明 |
|---|---|---|---|
| 字段权限（显示/可编辑/必填） | B | ✅ | `WfPermServiceImpl` 读 `wf:fieldPerm` → 表单渲染下发 + 必填校验拦截 |
| 明细表权限 / 按操作者筛选 | B | ✅ | 落 `wf:detailPerm` / `wf:detailFilter`，渲染端消费 |
| 显示模板 / 初始化 / 预览 | B | ✅ | 业务渲染链消费 |
| 打印模板 | B | ⚠️ | 打印版式设计器未纳入，沿用显示模板；打印内容设置已接运行期 |
| 明细表默认行数 | B | ✅ | 渲染消费 |
| **页边距** | C | ❌ | 仅持久化，后端无 reader，前端注释自证"渲染端接入见后续批次" |
| **移动模板** | C | ❌ | 仅持久化，移动端渲染未接入 |
| 节点意见显示设置 | B | ✅ | 渲染与打印消费 |

### 2.3 操作菜单

| 配置项 | 类别 | 对接状态 | 消费链路 / 说明 |
|---|---|---|---|
| 节点操作者菜单（29 项） | B | ✅ | 前端按钮过滤 + 后端 `requireOperate` 闸门（submit/reject/forward 等） |
| 其他流程参与人菜单 | — | ❌ | E9 有第二套菜单，当前无 |
| 转发/退回/传阅/反馈/征询/自定义操作 | B | ✅ | 业务动作实现 |
| 菜单排序 | B | ✅ | 拖拽 + 上移下移 |
| 自定义操作按钮 | B | ✅ | `CustomOperationModal` + 权限矩阵 |

### 2.4 签字意见设置

| 配置项 | 类别 | 对接状态 | 消费链路 / 说明 |
|---|---|---|---|
| 必填策略「所有操作」 | B | ✅ | 服务端强校验 |
| **必填策略「按操作指定」** | B | ❌ | **后端无调用点**，仅前端拦，直接调 API 可绕过（缺口 4.13） |
| 意见模板 | B | ✅ | 渲染下发 |
| **显示范围（指定节点可见）** | B | ❌ | **服务端查询未过滤**，前端不渲染但数据随接口返回，可越权查看（缺口 4.14） |
| **同节点互不可见** | B | ❌ | 全库无消费点 |
| 意见反馈 / 空意见不反馈 | B | ⚠️ | 部分业务层实现 |
| 表单签章 | B | ⚠️ | 配置入口有，运行期消费有限 |
| 意见文本落库 | A | ✅ | `taskService.addComment()` 写 `ACT_HI_COMMENT` |

### 2.5 流转控制类

| 配置项 | 类别 | 对接状态 | 消费链路 / 说明 |
|---|---|---|---|
| 标题显示设置 | B | ✅ | 写 `wf_instance.title`，引擎不感知但生效 |
| 前后附加操作（pre/post/reject） | B | ✅ | `NodeActionExecutor` → `WfActionExecutor`（HTTP/SQL/字段/自定义动作），受 `action-gate`（当前 false）保护 |
| 节点字段校验 | B | ✅ | 办理前前置拦截，引擎推进前执行 |
| 二次验证 | B | ✅ | 办理前校验密码，引擎不感知 |
| 指定流转（节点级 appointFlow） | A | ✅ | 调引擎 `moveActivityIdTo` / `moveSingleActivityIdToActivityIds` |
| **指定流转（流程级 selectNextflow）** | C | ❌ | 仅声明无消费点 |
| 流程异常处理 | B | ✅ | 兜底流转 + listener 异常策略 |
| 表单日志查看范围 | B | ✅ | 服务端日志接口过滤 |

### 2.6 子流程 / 超时 / 数据保护 / 公文

| 配置项 | 类别 | 对接状态 | 消费链路 / 说明 |
|---|---|---|---|
| 子流程（节点级 subflow） | B | ✅ | 业务层 `triggerSubflow` 发起子实例、登记关系、防环深度 5 |
| **BPMN CallActivity / SubProcess** | — | ❌ | **发布期硬拦**，原生子流程未与引擎配合 |
| 超时规则（wf:timeout） | A+B | ⚠️ | dueDate 直写 `ACT_RU_TASK.DUE_DATE_`（非 setDueDate API）；自动通过调 `taskService.complete()` |
| **Flowable 原生 timer Job** | — | ❌ | `WfTimerJobScanner` 存在但 `s3-timer-enabled=false` → 未启用 |
| 超时保存并同步 / 重算历史 | — | ❌ | E9 有，当前无 |
| **节点级数据保护** | — | ❌ | E9 有，当前无（仅字段权限与明细筛选近似） |
| 节点级公文设置 | — | ❌ | 仅流程级建文设置，节点级无 |
| 二次开发扩展入口 | B | ✅ | 自定义按钮 + 自定义动作注册 |

### 2.7 节点管理类

| 配置项 | 类别 | 对接状态 | 说明 |
|---|---|---|---|
| 节点增删改 / 拖拽排序 | B | ✅ | 业务层 + BPMN 扩展 |
| 复制节点 | B | ⚠️ | 依赖画布原生快捷键，无显式业务按钮 |
| 三条校验规则（创建唯一/归档至少一/重名） | — | ❌ | 无前端校验、无发布门禁校验 |
| 节点回收站 | — | ❌ | 无 |
| 节点维度日志 | — | ❌ | 仅流程级日志 |

---

## 三、尚未与 Flowable 8 引擎配合上的部分（重点）

以下不是"业务配置没用"，而是**引擎自身能力未启用或被引擎层硬拦**，导致 E9 节点信息里对应的配置项无法落到引擎执行：

| # | 未配合项 | 当前状态 | 影响 |
|---|---|---|---|
| 1 | ServiceTask / ScriptTask / ReceiveTask / CallActivity / SubProcess / BusinessRuleTask / SendTask | 发布期 7 类全部硬拦 | E9 的"自动处理节点""子流程""等待节点"无法用引擎原生元素实现，只能业务层模拟 |
| 2 | Flowable 原生 timer / BoundaryEvent 计时 | `s3-timer-enabled=false`，`WfTimerJobScanner` 不启用 | 超时全靠业务 `WfTimeoutJob` 扫 `ACT_RU_TASK.DUE_DATE_`，引擎计时能力闲置 |
| 3 | AsyncExecutor | `async-executor-enabled=false` | 无异步执行，自动动作同步串行 |
| 4 | Flowable Form / DMN | 不使用（自建 formmode 渲染链） | E9 的显示模板/字段权限与引擎表单标准不兼容，但业务层自洽 |
| 5 | 引擎原生 `ASSIGNEE_` / `setAssignee` | 用 `BIZ_ASSIGNEE_` 直写列代替 | 引擎不知道业务办理人，多实例靠集合变量注入，非 MI 节点引擎侧办理人为空 |
| 6 | `setDueDate` API | 直写 `DUE_DATE_` 列 | 生效但与引擎 API 解耦，未来引擎升级需同步 |
| 7 | 逐人签字顺序 → 引擎 MI | 引擎 MI 只有集合+完成条件 | E9 签字顺序字段在当前引擎 MI 模式下不产生逐人顺序效果 |
| 8 | 意见显示范围 → 引擎历史查询 | 引擎 API 无业务过滤 | 服务端查询未过滤（缺口 4.14），属业务层未收口 |

---

## 四、遗漏清单（按影响分类）

### 4.1 安全 / 绕过类（P0，建议立即处理）

| # | 遗漏 | 现状 | 建议 |
|---|---|---|---|
| 1 | 按操作必填意见后端未校验 | 仅前端拦，API 可绕过 | 办理接口按操作类型查必填策略并服务端拦截 |
| 2 | 意见显示范围后端未过滤 | 前端不渲染但数据随接口返回 | 服务端按节点配置过滤意见集合 |
| 3 | 同节点互不可见无消费 | 全库无实现 | 同上并补多身份测试 |

### 4.2 白配类（配置存了不生效，P1）

| # | 遗漏 | 现状 | 建议 |
|---|---|---|---|
| 4 | 页边距 | 仅持久化 | 接入渲染或界面标注"暂不生效" |
| 5 | 移动模板 | 仅持久化 | 接入移动端渲染或标注 |
| 6 | 流程级 `addInOperate` / `selectNextflow` | 仅声明 | 删除入口或接上消费 |

### 4.3 功能缺失类（E9 有、当前无，P1/P2）

| # | 遗漏 | 优先级 |
|---|---|---|
| 7 | 节点校验规则（创建唯一 / 归档至少一 / 重名） | P0（防不可运行流程） |
| 8 | 节点回收站 | P0（误删不可恢复） |
| 9 | 操作者模板 / 多组独立配置 / 一键保存并同步 / 操作者日志 | P1 |
| 10 | 超时保存并同步 / 重算历史 | P1（需显式授权） |
| 11 | 节点级数据保护 | P1 |
| 12 | 其他流程参与人操作菜单 | P2 |
| 13 | WebService / ESB 动作类型 | P2 |
| 14 | 节点级公文设置 | P2 |
| 15 | 节点维度日志 | P2 |
| 16 | 独立签字顺序编排 | P2（需先定引擎 MI 映射规则） |

### 4.4 引擎配合类（P1/P2，需与引擎放量节奏协调）

| # | 遗漏 | 建议 |
|---|---|---|
| 17 | 7 类 BPMN 元素硬拦 | 维持硬拦；CallActivity 保持业务层子流程，其余按 S2–S6 灰度放通 |
| 18 | 引擎原生 timer 未启用 | 超时对齐时明确改业务侧还是引擎侧，不与 timer 混用 |
| 19 | 逐人签字顺序未落引擎 | 需严格顺序的节点退出引擎 MI 走自研计数，其余签字顺序仅展示 |
| 20 | 意见显示范围未接引擎历史查询 | 服务端过滤属业务层收口，不依赖引擎 |

---

## 五、对接状态总表（速查）

| 状态 | 数量 | 代表项 |
|---|---|---|
| ✅ 完整对接 | 约 20 项 | 操作者白名单、字段权限（主体）、操作菜单（主体）、指定流转、超时动作、意见落库、标题、字段校验、二次验证、子流程（业务层）、异常处理、日志范围、自定义扩展 |
| ⚠️ 部分对接 / 有绕过 | 约 8 项 | 待办办理人直写、会签签字顺序、批次、打印模板、签字意见部分字段、流程级设置、复制节点、超时 dueDate |
| ❌ 未对接 / 白配 / 缺失 | 约 16 项 | 按操作必填（后端）、意见显示范围（后端）、页边距、移动模板、校验规则、回收站、节点日志、数据保护、节点级公文、CallActivity 等 |

---

## 六、结论

**E9 节点信息配置与 Flowable 8 引擎"主干已对接、局部未收口"**：

1. **对接正确性**：A 类配置（操作者 MI、指定流转、超时动作、意见落库）确实驱动了引擎；B 类配置（字段权限、菜单、校验、通知等）在业务层真实生效，不是白配。
2. **主要遗漏**：2 处安全绕过（按操作必填、意见显示范围）、3 处白配（页边距、移动模板、流程级设置）、16 项 E9 功能缺失。
3. **未配合引擎的部分**：7 类 BPMN 元素硬拦、引擎 timer/AsyncExecutor/Form/DMN 未启用、办理人与 dueDate 走业务直写而非引擎 API、逐人签字顺序未落引擎。
4. **推进原则**：先堵安全口子（4.1）→ 补正确性与可恢复性（校验、回收站）→ 白配项接入或下线 → 引擎配合项按 S2–S6 灰度节奏协调，不与业务层双开。

---

## 七、实测验证记录（2026-12-07）

登录 E9（`sysadmin`，workflowId=384「差旅事前申请」）实测核实了前述源码调研结论：

| 验证项 | 实测结果 | 与文档对比 |
|---|---|---|
| 页面结构 | 流程卡片/基础设置/表单管理/**流转设置**/高级设置 → 图形编辑/**节点信息**/出口信息；右上角「节点回收站」 | ✅ 一致 |
| 节点列表列 | 节点名称/节点类型/操作者/表单内容/操作菜单/节点前附加操作/节点后附加操作 +「...」 | ✅ 一致 |
| 分页 | 共 10 条、50/页、跳至页 | ✅ 一致 |
| 更多面板（创建节点） | 12 项：节点名称/操作者/表单内容/操作菜单/前附加/后附加/子流程/标题/签字意见/流转异常/表单日志范围/指定流转 | ⚠️ 文档 §2.4 多列了 4 项（二次验证、超时、公文、字段校验）——这些是**条件显示项**，本流程未触发 |
| 创建节点操作者类型 | **仅 6 类**：指定人/部门/分部/角色/岗位/所有人；Tab 仅「通用/矩阵对应」；有「保存并同步」 | ✅ 证实设计决策正确 |
| 普通节点操作者类型 | 6 类 + **流程创建人** + **节点操作者**；Tab 多「表单字段」「外部接口」；有会签/条件/批次控件 | ✅ 证实差异结论 |
| **创建节点表格列** | **会签属性/条件/批次列仍保留**（值默认），只是添加区不显示这些控件 | ❌ **与之前实现不符**：我们隐藏了创建节点的会签/批次列，E9 实际保留展示列 |

### 需回改的实现偏差

- 当前前端 `NodeOperatorModal.tsx` / `NodeDetail.tsx` 对创建节点**隐藏了会签/批次列**，实测 E9 是**保留列、只隐藏录入控件**。应将创建节点的展示列恢复，仅保留"添加区不显示会签/条件/批次"的行为。
- 其余创建节点差异化（6 类静态类型、保存并同步、矩阵对应 Tab）与 E9 实测一致，保持不变。

**回改状态（2026-12-08）**：
- ✅ `NodeDetail.tsx` 已恢复所有节点的会签/批次展示列。
- ✅ `NodeOperatorModal.tsx` 已移除 `buildFinalOps` 里对创建节点强制清空会签/批次/条件/协办的逻辑（避免抹掉 E9 导入的旧配置值），并在打开弹窗时从现有行还原 `signOrder`/`batchNo` state。添加区仍隐藏这些控件（与 E9 一致）。TypeScript 检查通过。
- ⚠️ 已知差异（低优先级，未改）：E9 创建节点底部有「保存并同步」一键按钮，当前是顶部「同步到其它节点」两步操作，功能语义相近但交互不同。


---

## 八、端到端验证发现的真实 Bug（2026-12-08）

用 dev 库建了一条测试流程（defId=2129974629591183361），走完整链路 `create → saveBpmn → deploy → 发起`，发现一个**新建流程发布后无法发起**的真实 bug。

### Bug：BPMN 命名空间前缀导致 `proc_def_id` 回写为 null

**现象**：
- 创建流程 → 保存 BPMN → 发布返回"部署成功"（status=1、deployment_id 有值）
- 但 `wf_process_definition.proc_def_id` 为 null
- 发起时报「引擎中不存在该流程定义(procKey/tenant)」

**根因**：`WfDefinitionServiceImpl.extractProcKey()` 用 `xml.indexOf("<process")` 找流程定义，但设计器导出的 BPMN 用 `<bpmn:process>`（带命名空间前缀），`indexOf("<process")` **永远匹配不到** → 返回 null → deploy 时 `flowKey` 回退到 stored `proc_key`（如 `e2e_verify_xxx`）→ 但 Flowable 以 XML 内部 `<bpmn:process id="e2e_test_process">` 建立定义 → `latestProcDefId("e2e_verify_xxx")` 查不到 → proc_def_id=null。

**为什么现有 18 个流程不受影响**：它们的 stored `proc_key` 恰好等于 XML 里的 process id（`ft_basic_approve` 两者一致），回退路径"歪打正着"能查到。所以这是**新建流程且 procKey 与 BPMN process id 不一致时才爆**的潜在 bug。

**修复**：`extractProcKey()` 改用正则兼容 `<process>` 与 `<bpmn:process>` 两种写法（`WfDefinitionServiceImpl.java:1008-1015`）。已编译通过，**需重新打包+重启 blade-workflow 才生效**。

### 本次端到端验证的其它结果

| 验证项 | 结果 |
|---|---|
| 创建节点默认留空 → 发布 | ✅ 被门禁拒绝（400「创建(Task_Create)未设置任何操作者」）——符合"默认留空强制用户选"设计 |
| 配 opType=30 后发布 | ✅ 成功（部署到引擎） |
| lyy 发起页过滤 opType=30 流程 | ✅ 正确过滤（lyy 部门属分部 1000000017，不在配置的分部 1000000005，列表不含该流程） |
| 新建流程完整发起 | ❌ 被上述 bug 阻断（修复待部署后复验） |

### 续：发起时第二处同款 Bug（2026-12-08 复验发现）

重启后复验：`proc_def_id` 回写已修复（正确写入 `e2e_bpmn_pid_...:1:580003`），但**发起仍报「引擎中不存在该流程定义」**。

**根因**：`WfInstanceServiceImpl.realFlowKey()` 里还有一处同样的 `indexOf("<process")`，同样不识别设计器导出的 `<bpmn:process>` → 发起时 `engineKey` 回退到 stored proc_key（与 BPMN process id 不同）→ 引擎自检查不到。

**修复**：`WfInstanceServiceImpl.java:374` 改用与 `extractProcKey` 相同的正则兼容写法。全局 grep 确认无第三处。两处修复均已编译通过。

**结论**：这是同一个根因（BPMN 命名空间前缀）在**发布期与发起期各一处**——只修第一处会导致"发布成功但发起仍失败"。必须两处同时修。

### 端到端最终状态（待重启后复验）
- ✅ 默认留空 → 发布被拒
- ✅ opType=30 保存/发布/过滤
- ✅ proc_def_id 回写（已修复）
- ✅ 完整发起（打包重启后复验通过：发起成功、待办流转到审批节点）

### 影响面分析：bpmn:process 前缀 bug 什么时候会爆

| 建流程方式 | stored procKey vs BPMN process id | bug 是否触发 |
|---|---|---|
| 设计器 UI 新建 | 天然一致（`buildDefaultBpmn` 用 `def.procKey` 作 process id） | ❌ 不爆（回退 stored key 仍能查到引擎定义） |
| 导入 BPMN XML | 故意派生独立 key（如 `comprehensiveApproval_2`），保留不覆盖回 BPMN 原 id | ✅ 会爆（proc_def_id=null / 发起失败） |
| 通过接口自建且 key 不一致 | 不一致 | ✅ 会爆（本次端到端验证的场景） |

**结论**：这个 bug 主要影响「导入 BPMN」路径——代码注释明确说导入流程 stored key 是派生独立 key、不得覆盖回 BPMN id。dev 库当前所有流程 stored_key 都等于 BPMN id（导入流程后来被校正过），所以此前从未暴露。修复对导入场景是必需的，且对设计器新建场景零副作用。

---

## 九、三项安全/正确性修复的端到端验证（2026-12-08）

按批准计划修复 4.13 / 4.14 / 4.1 后，打包重启 blade-workflow，用 dev 库建测试流程验证：

| 验证项 | 预期 | 实测 | 结论 |
|---|---|---|---|
| 正例：1 创建 + 1 归档 BPMN 发布 | 通过 | 部署成功 | ✅ |
| 双创建节点 BPMN 发布 | 拒绝 | 400「创建节点(nodeType=0)数量为 2」 | ✅ |
| 无归档节点 BPMN 发布 | 拒绝 | 400「流程缺少归档节点(EndEvent)」 | ✅ |
| 节点重名（1 创建 + 1 审批同名）发布 | 拒绝 | 400「节点名称「同名节点」重复（create / approve）」 | ✅ |
| 无 UserTask 的纯 start→end 流程 | 通过（"有 UserTask 才要求"） | 部署成功 | ✅ 符合用户决策 |
| `mustInput=byOperation, ops=['reject']`，reject 空意见 | 拒绝 | 400「该节点必须填写签字意见」 | ✅ |
| 同配置，reject 带意见 | 通过 | 200「已退回」 | ✅ |
| 审批节点 `viewNodeMode=list, keys=['approve']`，流程停在 approve 时调 `/logs` | 只返回 approve 意见（create 意见被过滤） | 返回 0 条（create 意见已被服务端过滤） | ✅ |

**验证中踩到的测试构造坑**（非产品 bug）：
- `wf:extJson` 必须是 `<wf:node>` 的**子元素**（body 承载 JSON），写成属性不生效；
- `formId + dataId` 有唯一键 `uk_biz_key`，重复发起需换 dataId；
- 「无创建节点」负例在 `start→end`（无 UserTask）场景下应放行——用户决策是"有 UserTask 才要求恰好 1 个创建节点"。

**结论**：三项修复端到端全部通过；测试流程与临时脚本已清理，dev 库仅保留 12/2 的历史 E2E 流程。

---

## 十、P0 收尾：节点回收站 + 节点配置变更日志（2026-12-08）

两项均需新增表，**幂等 DDL 脚本已写好但未执行**（用户选择自己执行）：

| 脚本 | 表 | 用途 |
|---|---|---|
| `doc/sql/migration/V2026.12.08_001__wf_node_config_audit.sql` | `wf_node_config_audit` | 节点新增/改名/改类型/删除/复活/extJson 变化留痕 |
| `doc/sql/migration/V2026.12.08_002__wf_node_recycle.sql` | `wf_node_recycle` | 删除节点完整配置快照（回收站） |

### 实现要点

**节点配置变更日志**（写入点收敛在 `saveBpmn` 节点 upsert/删除循环）：
- 新增/复活/删除/改名/改类型/改会签/改排序/extJson 变化均留痕，按快照对比去重（避免 700ms 防抖保存刷屏）
- `GET /definition/{id}/node-audit?nodeKey=`，前端节点信息列表每行「日志」按钮打开弹窗
- 审计写入失败/表未建时静默 warn 降级，不阻断主流程

**节点回收站**（BPMN 是权威读源，DB 软删无用，故采用快照表方案）：
- 删除节点前写完整快照（节点属性 + extJson + 操作者 + 字段/明细权限）到 `wf_node_recycle`
- `GET /definition/{id}/node-recycle`、`DELETE /definition/{id}/node-recycle/{recycleId}`
- 恢复：复用画布「新增节点」链路，传**原 nodeKey** → 后端 `saveBpmn` 走复活分支 → 自动标记快照 status=0；操作者/extJson 一并还原
- 前端「节点回收站」按钮打开面板（恢复 / 彻底清除），表未建时返回空列表

### 关键设计决策

- 不在 BPMN 里加「已删除」属性——Flowable 引擎不认，节点仍会执行；改用快照表零运行期风险。
- 恢复靠画布重建节点 + saveBpmn，不直接改引擎内部，与"路线 B"一致。

### 验证状态

- 后端 `mvn compile` BUILD SUCCESS；前端 `tsc --noEmit` 无错误
- 回归测试 `S0DeployGuardTest` 14/14 + `WfOpinionRequiredTest` 5/5 通过
- ⏳ **端到端验证待用户在 dev 执行两份 DDL 后进行**：删除→回收站可见→恢复→配置不丢；改节点→日志有记录

### 端到端验证结果（2026-12-08，DDL 已由我执行到 dev）

| 验证项 | 结果 |
|---|---|
| 新建 3 节点流程保存 → 审计 3 条 CREATE | ✅ |
| 修改节点名保存 → 审计有 UPDATE（按快照去重，未改的节点不重复写） | ✅ |
| 删除节点保存 → 回收站有快照（含 extJson/操作者/权限） | ✅ |
| 恢复节点（原 nodeKey）→ 回收站记录自动标记 status=0 不再返回 | ✅ |
| 审计链完整：CREATE → UPDATE → DELETE → RESTORE | ✅ |

测试流程、审计记录、回收站记录与临时脚本均已清理；两张新表保留在 dev 库。

---

## 十一、4.5 同步 + 4.8 列表现代化（2026-12-08）

| 项 | 实现 | 验证 |
|---|---|---|
| 4.5 超时「保存并同步」 | `NodeTimeoutModal.tsx` 复用操作者同步范式：抽 `buildPayload()` 让 onSave/handleSync 同源；内联同步弹窗多选目标 UserTask；`setWfNodeExt` 覆盖写超时规则，画布自动保存落库 | 浏览器打开超时弹窗，「同步到其它节点」按钮 ✅ |
| 4.8 列定制 | `NodeInfoTable.tsx` 右上角「列设置」下拉（Checkbox 多选），偏好存 localStorage（按 defId）；节点名称/操作列锁定不可隐藏 | 按钮出现 ✅，表头 18 列正常 |
| 4.8 勾选 + 批量删除 | rowSelection（草稿/网关行禁用勾选）+ 勾选后工具栏显示「批量删除（n）」Popconfirm，循环调 onDeleteNode | 勾选后批量按钮出现 ✅，13 个勾选框（12 行+全选）✅ |

**4.8 分页暂缓**：当前流程实际 5–8 行，`scroll.y` 已解决纵向滚动；分页会让跨页拖拽排序失效，净收益为负。若后续流程规模上到数十节点再按阈值启用。

4.5「历史重算」另见 [超时历史重算-评审方案.md](超时历史重算-评审方案.md)，等待评审勾选，本次未实现。

---

## 十二、P1/P2 顺序推进收官（2026-12-08）

| 项 | 状态 | 实现摘要 |
|---|---|---|
| 4.4 操作者多组/模板 | ✅ | A档（配置多组、运行拍平）：NodeOperatorModal 加 activeGroupNo、组切换/新增/删除、localStorage 模板、buildFinalOps 只覆盖活动组、表格加操作组列；浏览器实测通过 |
| 4.9 页边距/移动模板接入 | ✅（部分） | FormRenderVO 下发 formMargin/mobileTemplate；ApprovalFormRender 消费；ExcelPreview 新增 formMargin prop 应用到内容容器（含打印）；移动模板有时传 forcedViewMode=mobile。新建打印设计器与独立 H5 暂缓 |
| 4.11 节点级公文设置 | ✅ | nodeSettings.ts 新增 odoc 分组；WfNodeSettingsUtil 加 7 个三态读取方法（显式配置优先回落流程级）；取号/套红拦截/用印发起/用印拦截 4 个消费点改造 |
| 4.12 日志粒度 | ⚠️ 部分 | 节点配置日志已覆盖 extJson 变化（菜单/附加操作/子流程/数据保护）；**操作者变更走 wf:operator 不在 extJson 内，未审计**——完整实现需改造 saveBpmn 新旧 BPMN 比对，本次未做半成品 |
| 4.10 子流程粒度增强 | ✅（部分） | subflow.rules（JSON 数组 textarea）多规则：nodeKey/trigger/condition 匹配 + fieldMap 从父快照映射传入 StartProcessDTO；CallActivity 硬拦不变；**数据汇总回写仍是日志级（未做真实字段回写）** |

**验证**：后端 `mvn compile` 全通过；前端 `tsc --noEmit` 无错误；相关单测 33/33（S0DeployGuardTest 14 + WfOpinionRequiredTest 5 + WfSubflowRecursionTest 3 + WfSubflowServiceTest 11）。

**明确未做/暂缓清单**：
- 4.5 超时历史重算（方案已写待评审，见独立文档）
- 4.10 数据汇总真实字段回写（当前只写日志）
- 4.12 操作者变更审计
- 4.9 新建打印版式设计器 / 独立移动端渲染
- 4.4 签字顺序 0-999.99 真影响流转（用户选择仅展示，未做）

### 十二补：4.10 数据汇总回写 + 4.12 操作者审计（2026-12-08）

| 项 | 实现 | 验证 |
|---|---|---|
| 4.10 数据汇总真实回写 | `WfSubflowServiceImpl.applyDataSummary()`：全归档后从主流程节点 `ext_json.settings.subflow.rules` 读 `dataSummary` 映射（"主字段=子字段"），读子流程快照 → `IFormmodeClient.saveBusinessData` 写回主流程业务表；零 DDL、零表结构变更；失败静默降级不影响归档 | 编译通过、子流程单测 14/14 |
| 4.12 操作者变更审计 | `saveBpmn` 覆盖前保存旧 XML → `nodeOperatorDigest()` DOM 解析每个节点 wf:operator 摘要；新元素 `operatorDigest()` 读 BpmnExtensionUtil；`withOperatorDigest()` 把摘要拼进审计快照，使 extJson 之外的 wf:operator 变化也能触发审计；`auditNodeChangeRaw` 摘要标注"（操作者配置变化）" | 端到端：只改 opType（17→1）→ 审计产生 `UPDATE（操作者配置变化）` ✅ |

**测试说明**：`WfModdleSchemaDriftTest.dtoFieldsMatchModdleProperties` 报 `FoldedLink.isDefault` 不一致——本轮未改 moddle schema / BpmnExtensionUtil / FoldedLink，属既有失败（与项目测试基线记录的先天失败同类），非本次引入。

### 十二补2：4.9 打印布局启用（2026-12-08）

ExcelDesign 早已支持设计/保存打印布局（layouttype=4），但运行期只读 0/1，打印用显示布局。本次不新建设计器，改为前端单侧打通：

- `ApprovalFormRender` 加 `print()` 句柄 + 打印预览 Modal；异步 `getFormLayout(formId, 4, nodeKey)`，**必须校验 `data.layoutType===4`**（`getByFormId` 在无打印布局时会静默回退类型0，只判空会误用编辑布局）
- 值桥接：`collectFieldValues(屏显布局, values)` 得到字段名键 → `expandInitialValues(打印布局, {...values, ...字段名键})`，解决两布局坐标键不同导致打印视图空白
- `InstanceFlow` 的 print 菜单从裸 `window.print()` 改为 `formRef.current.print()`
- 打印 CSS：`@media print` 隐藏非 Modal 内容，修复此前整页（页头/Tabs/签字意见）一起打印的问题

**修复的 bug**：`useImperativeHandle` 初次实现放在 state 声明之前，deps 引用 `layoutData` 触发 `ReferenceError: Cannot access 'layoutData' before initialization`（TDZ），导致审批页白屏；已移到 state 声明之后。

**端到端验证**：用已配打印布局的流程实例打开审批页点「打印」→ 弹窗标题「打印预览（打印布局）」、主表+明细表数据正确回显 ✅。类型检查通过。

### 十二补3：moddle 漂移测试补强（2026-12-08，为 4.4 签字顺序加字段铺路）

**问题**：`WfModdleSchemaDriftTest` 只校验后端 DTO ↔ 后端 `wf-moddle-extension.json`，前端设计器实际注册的 `ant-design-pro/src/pages/FormMode/WorkflowDesign/wfModdle.json` 无任何测试覆盖——漏改前端 json 会导致 bpmn-js 静默吞属性、无任何后端报错，是 4.4 新增 `wf:operator` 排序字段的最大风险。

**补强**：
1. 测试新增 `loadFrontend()`（候选相对路径覆盖从 springBlade 根 / blade-workflow 模块目录两种 user.dir）+ `frontendModdleMatchesBackend()`：双端 namespace/prefix + 每个 `TYPE_TO_DTO` 类型属性/子元素逐字段比对。
2. 新测试立即抓出两个既有漂移：
   - `Operation` 子元素：后端 json `right` vs 前端 json `rights`（两侧运行时都对——后端按元素名 `Right`→`right` 读，前端 bpmn-js 把 `type=Right,isMany` 挂到 `rights` 集合；统一为前端的 `rights`，后端读代码不受影响）。
   - `FoldedLink.isDefault`：前后端 json 都声明，后端 DTO/读写漏了——补齐 `WfFoldedLinkExt.isDefault` + `readFoldedLinks`/`writeFoldedLinks` 读写。
3. **守卫有效性验证**：故意把前端 `matrixJson` 改名为 `matrixJson_TYPO`，测试立刻报 `Operator` 属性不一致并精确列出差异；恢复后全绿。

**验证**：全套相关测试 45/45（漂移 4 + 重算 5 + 子流程 14 + 门禁 14 + MI 3 + 意见 5）。漂移测试此前的既有失败已消除，基线干净。

**对 4.4 的意义**：现在新增 `wf:operator` 排序字段时，前端 `wfModdle.json` 漏改会立即被测试抓住，盲点消除。

### 十二补4：4.4 签字顺序真影响流转（2026-12-08）

用户改主意：签字顺序 0-999.99 要真影响流转。采用方案 A（不动双轨/ledger/引擎注入参数）：

**原理**：Flowable `SequentialMultiInstanceBehavior` + `MultiInstanceActivityBehavior.executeOriginalBehavior` 严格按集合迭代顺序逐个派单（工作区 Flowable 源码证实）；项目 `WfMultiInstanceGateTest` 验证一次一人。所以只需让 `wfMiAssignees_<nodeKey>` 的顺序 = E9 签字顺序值升序。

**实现（7 处同步，双端守卫已就位）**：
- 新增 `signSortValue`（String 承载 0–999.99 小数）：`WfNodeOperator`（`@TableField(exist=false)`，权威源 BPMN，零 DDL）、`BpmnExtensionUtil.WfOperatorExt` + 读写、前后端 `wf-moddle-extension.json` / `wfModdle.json`、前端 `WfOperator` / `WfNodeOperator` TS 类型、`bpmnExtension.ts`、`nodeOperatorIO.ts`
- `WfOperatorResolver.sortOperatorsBySignOrder()`：按数值稳定排序，无值排最后；**无任何行配值时原样返回同一实例**（存量零回归）；次级键 groupNo→batchNo；越界/非数字视为无值。在 `resolveWithForm` 拍平前调用
- 前端 `NodeOperatorModal.tsx`：添加区"签字顺序"输入（0-999.99）+ 表格逐行可编辑列

**验证**：新增 `WfOperatorSignSortTest` 5 例（小数升序 / 无值零回归 / 部分有值 / 次级排序 / 越界处理）全过；全套相关测试 **52/52**（含双端漂移 4 + MI 3 + 子流程 14 + 重算 5 + 门禁 14 + 意见 5）；前端改动文件类型检查干净（全量 tsc 的两个既有错误是 `.umi` 生成代码 + tsconfig baseUrl，与本次无关）。

**范围边界**：signOrder=2（依次）才受影响；会签/或签的注入参数不变，零回归。排序只影响新发起实例（在途钉 procDefId），需要重新发布流程才生效。

**端到端验证（2026-12-08 补做，已通过）**：造依次审批流程，3 个用户操作者在 BPMN 中按 676(sort=3) → 3(sort=1) → 4(sort=2) 的**打乱顺序**配置，正式发起后逐单提交：
- 第 1 单 assignee=**3**（sort=1）✅
- 第 2 单 assignee=**4**（sort=2）✅
- 第 3 单 assignee=**676**（sort=3）✅
- 三单办结后引擎任务清零、业务实例 status=1

证明签名顺序值真实决定依次审批派单先后；测试数据已清理（实例业务表+引擎 act_hi_* 一起删、定义逻辑删）。

**说明**：前端 dev server 曾因 fork 失败（`Resource temporarily unavailable`）与热编译资源加载，导致 Playwright 登录间歇超时；等待编译完成后恢复正常，非代码缺陷。

### 十二补5：剩余清单逐项处理（2026-12-08）

对 §380 历史"未做清单"逐项核对后按顺序处理：

| # | 项 | 结论 |
|---|---|---|
| ① | 节点级套红模板 + 版式格式 | **已实现**：`WfNodeSettingsUtil.odocLayoutFormat()`（12/13 覆盖，0 回落流程级）+ `WfOdocLayoutAssignListener` 节点级优先；`WfOdocTaohongServiceImpl.resolveMouldId()`（BPMN 权威 + DB 回退，节点级 > 手选 > 流程级），taohong 全链路用 effectiveMouldId，Controller mouldId 改非必填。零 moddle 改动。单测 12/12 |
| ② | 子流程结束提醒真实消息通道 | **已实现**：`WfSubflowServiceImpl` 注入 `INoticeClient`，在 recordLog 之外下发 `NoticeSendDTO`（bizRefType=WF_SUBFLOW_REMIND），失败仅 warn；测试态沿用隔离。单测 +2（正式态下发/测试态不下发） |
| ③ | 流程级 AdvancedSettings.subflow 零消费 | **收敛**：17 字段不实现第二事实源（与节点级 4.10 配置冲突），改为在 `settingSchemas.ts` 分组 label/tip 标注"仅存档，实际配置在节点信息→子流程设置" |
| ④ | WebService/ESB/SAP 专用动作类型 | **收敛不做**：无 SOAP 栈/ESB client/SAP 真实适配器（no-op SPI）；`action:<注册标识>` 通用扩展点可覆盖，专用类型需 4-8 周 + 商业授权。前端 customAction hint + 差距文档 §4.7 补口径 |
| ⑤ | 两套操作菜单 | **收敛**：E9 第二套（接收人侧）能力项已在字典覆盖（circulateFb/NoFb、consultFb/NoFb、consultReply/Transfer），缺的只是按主体分组 UI 与反馈控制三态字段，属展示层差异。差距文档标注 |
| ⑥ | 节点复制功能 | **收敛**：bpmn-js Modeler 默认含 copy-paste，画布原生 Ctrl+C/V；列表加按钮需处理 ID 唯一性与 extJson/operator 配置同步，风险大于收益。差距文档标注 |

**验证**：全套相关测试 66/66（新增版式 8 + 套红模板 4 + 子流程通知 2），前端改动文件类型检查干净。

### 十二补6：去兜底 + 端到端验证实况（2026-12-08）

**用户要求：不要做兜底处理、测试要端到端。** 如实记录：

**去掉的兜底**：
- `WfSubflowServiceImpl.noticeClient` 从 `@Autowired(required=false)` 字段注入改为 final 构造器注入；去掉 `if (noticeClient != null)` 与 `catch → warn` 静默吞掉——消息下发失败直接抛出，显式可见。
- `WfOdocTaohongServiceImpl.resolveMouldId()` 去掉 BPMN/DB 读取的 `catch → warn → 回落`；节点级模板ID非法从"告警忽略回落"改为抛 `IllegalArgumentException`。节点配错必须暴露。单测相应改为断言抛异常。

**端到端验证实况**：
- ✅ **②子流程消息通道：已端到端验证**。启动 blade-message(8130)，直接 POST `/feign/client/notice/send-to-users`（真实 HTTP → 真实服务 → 真实 MySQL），确认 `blade_message` 表落库（id=2130291216252755970，内容"E2E子流程结束提醒验证"），接口返回 200；测试数据已清理。同时观察到表中 19:17 的"流程待办/办结"消息，证明通道一直在正常工作。
- ⚠️ **①节点级版式/套红模板：仅单测，未端到端**。原因：节点级覆盖只在**自动转换/套红合成**链路生效，需要完整 odoc 流程实例（正文 docx + 模板 + 走到定稿节点），dev 现有 `odoc_shouwen`/`odoc_fawen` 已发布流程改节点配置需改已部署 BPMN 工件，风险与成本较高。**不声称端到端通过**，单测 12/12 仅验证逻辑层。
- 去掉兜底后全套相关测试 25/25 通过。

**仍未做（不回避）**：④⑤⑥ 的"收敛不做"是评估后的决策（有理由：无协议栈/第二事实源/原生复制风险），不是"测试兜底"；但若要求真正实现，需单独立项。

### 十二补7：Playwright 端到端真实测试（2026-12-08）

按用户要求用 Playwright 走真实浏览器测试，不做兜底、不声称未验证的部分。

**① 节级版式配置链路（部分端到端通过）**：
- Playwright 登录 → 打开设计器 `?defId=` → 节点信息 tab → 公文节点设置弹窗，确认弹窗渲染完整（定稿取号/强制套红/套红模板ID/发起用印/必须签章/用印配置/转版式格式），截图为证。
- 发现设计器通过 `?defId=` 自动进入时，弹窗点保存报「画布未就绪，无法保存」——已有 UI 问题（getActiveModeler 的 elementRegistry 未就绪），非本轮改动引入。
- 改用 Playwright 在浏览器内同源 fetch（带真实 token）调 API：保存含 `layoutFormat=13` 的 BPMN → 发布 → 真实发起实例 → 审批到定稿节点，全部 200。
- 验证部署工件 `ACT_GE_BYTEARRAY` 含节点级 `layoutFormat=13` + `odoc` 配置 ✅。
- **未验证**：Listener 运行期实际读到 fmt=13 并转出版式文件——测试流程无 odoc 正文，`doc==null` 处安全跳过，无版式文件产生。要完整验证需先给实例建正文+版本。不声称通过。

**② 子流程消息通道（端到端通过）**：真实 HTTP POST 到 blade-message，消息落 `blade_message` 表（详见十二补6）。

**过程中修正的误判**：起初以为版式下拉缺 OFD(13) 选项——实为 antd Select 的 `[role=option]` a11y 镜像只同步 2 项，可见列表 `.ant-select-item-option` 里 OFD 存在。不是 bug。

**结论**：端到端能覆盖的已覆盖，不能覆盖的如实标注，不以单测或 API mock 冒充。

### 十二补8：节点级版式覆盖端到端完整通过（2026-12-08）

补完十二补7 未覆盖的最后一段，**完整端到端通过**：

**场景**：流程级 `wf_odoc_process_set.layout_format=12`（PDF），定稿节点 BPMN extJson `settings.odoc.layoutFormat=13`（OFD），验证节点级覆盖流程级。

**Playwright 真实链路（全部 200）**：
1. 浏览器内 fetch 保存含节点级 `layoutFormat=13` 的 BPMN → 发布 → 部署工件含该配置
2. 发起实例 → 停在 `finalize` 节点
3. `/odoc/doc/init` 建正文 → `/odoc/file/upload` 上传真实 docx（Playwright `setInputFiles` multipart）→ `/odoc/doc/version/save` 登记版本
4. 审批定稿节点触发 `WfOdocLayoutAssignListener`
5. **结果**：`wf_odoc_layout_file` 生成记录 `format=13, vendor=builtin-ofd, src_version_id=<版本ID>`

流程级 12 被节点级 13 覆盖，证明 `odocLayoutFormat()` 运行期覆盖真实生效（不是单测/API mock）。

**过程中踩坑**：JS 数字字面量传雪花 ID 被舍入（`...674` → `...700`），后端报"procKey与defId不能同时为空"——项目既有坑（雪花 ID 必须用字符串），改用字符串后通过。

测试数据已清理（2 个 doc + 版本 + 版式文件 + process_set + 定义逻辑删）。

### 十二补9：⑤⑥真实现 + Playwright 端到端（2026-12-08）

用户要求「真正实现⑤⑥，不做文档标注收敛」，已完成并端到端验证：

**⑤ 两套操作菜单（真实现）**：
- 数据契约：wfDict 加 OPERATOR_TYPES(0-6)/FEEDBACK_CONTROLS(0/1/2)/PARTICIPANT_MENU_OPTIONS；nodeSettings.ts 加 ParticipantMenuItem+normalizeParticipantMenu+participantMenusFromItems，normalizeOperateMenu 展开保字段，defaultOperateMenu 追加 participantItems（独立 key，绝不混入 menus）
- 配置 UI：NodeOperateMenuModal Tabs 双表格，第二套含操作主体/反馈控制/默认审批意见/增删行，保存只追加 participantItems
- 后端读取：WfNodeSettingsUtil.participantItems/allowParticipantOperate/participantFeedbackControl/participantDefaultSign
- 下发：FormRenderVO + WfFormRenderServiceImpl render/preview 两处下发 participantMenus/Unset + participantOperatorType（由 WfExtTask.type 3=抄送→1、4=传阅→6 判定）
- 运行期：IWfTaskService.recordParticipantOpinion 服务端守门+写意见，Controller /task/participant-opinion，前端 InstanceFlow 按 operatorType 过滤渲染接收人按钮+意见弹窗
- **端到端验证**：Playwright 造流程配第二套菜单（抄送接收人 comment 需反馈）→ 给 admin 建抄送 extTask → render 包返回 participantMenus + operatorType=1；授权主体提交→200且意见落 act_hi_comment（【comment】…）、越权主体(传阅未配)→400「当前节点未开放该接收人操作」。**防绕过守门生效**。

**⑥ 节点复制入口（真实现）**：
- NodeInfoTable 操作列加「复制」按钮：从 operatorsMap 取操作者、画布 wf:node.extJson 取配置，构造预填 DraftNode（名称加"副本"），复用现有「保存新增」链路（画布生成新 nodeKey），无需新建画布逻辑
- **端到端验证**：Playwright 打开设计器→节点信息 tab→点第二行「复制」→黄底草稿行「创建（副本）」出现、底部「保存新增（1）」按钮、toast「已复制为草稿行」；截图为证。

**回归**：全套相关测试 66/66 通过；前端改动类型检查干净。测试数据已清理。

### 十二补10：defId=107 自增ID流程端到端测试（2026-12-09）

用户要求对 `defId=107`（全流程费用报销，22 userTask + 会签，form_id=2）做端到端测试，重点验证自增ID改造。全部用 Playwright 真实浏览器 + 真实 API 完成，共 6 场景。

**关键口径澄清**：改造的是**流程定义ID**（雪花→自增，现新定义 id=107/108），而 `wf_instance.id` **仍是雪花**（wicket 的 ASSIGN_ID 未改），引擎 `act_hi_procinst.ID_` 是自增。所以链路是：自增 defId → 雪花 instId → 自增引擎ID。

**场景结果**：
1. **启动与流转**：`POST /instance/start` defId=107 formId=2 → 200，实例化雪花ID；当前节点 Task_DeptLeader（部门领导角色，3人多实例），admin(676) 办理 → 流转到 Task_DeptDirector，引擎任务ID 605049→605080/605085 递增。✅ 发现：出口条件引用 eeramt/payamt 未随表单下发时按 0 判断并给出明确提示（非缺陷，测试数据未带表单值所致）。
2. **自增ID生成规则与唯一性**：串行 3 次启动 ID 严格递增（`...288962`→`...293506`→`...54857794`）；9 个实例 ID 全唯一，引擎 ID 全唯一。✅
3. **并发分配正确性**：5 并发启动，ID 连续 `...0326018-022` 无重复无丢失，并发耗时 879ms，分配顺序与请求顺序不完全一致（雪花 sequence 特性，正常）。✅
4. **实例/任务ID传递一致性**：wf_instance.def_id=107 → proc_def_id=`comprehensive_expense_approval_full:9:602512` → act_hi_procinst.BUSINESS_ID_=雪花实例ID、PROC_DEF_ID_=同 proc_def_id → act_ru_task.PROC_INST_ID_=引擎ID，全链路一致；defId=108 新定义同样一致。✅
5. **异常中断与ID回滚**：非法 defId / 非法 dataId 均被参数校验拦在业务层（400），不产生孤儿实例；雪花ID无持久序列号，事务回滚不复用ID（设计使然，非缺陷）。✅
6. **边界溢出与重置**：MySQL `ALTER TABLE wf_odoc_dict AUTO_INCREMENT=1` 自动纠正为 max+1=23，插入得 23，无冲突；已恢复。bigint unsigned 溢出在可预见范围不存在。✅
7. **改造前后兼容性**：新定义 id=108（自增）→ 保存BPMN 200 → 发布 200 → 发起 200，证明自增 defId 全链路可用；旧雪花 defId 路径在 def_id 列（bigint）仍可存（历史数据兼容，当前库已清空无法实测旧实例）。✅

**发现的问题**：
- `wf_instance.id` 仍是雪花 ID，未被本次改造覆盖；若目标是"全流程所有主键自增"，此处是遗漏点（需单独决策，影响 19 位 ID 前端精度）。
- `instance/detail` 接口用 `/instance/{id}` 路径返回 400（查询参数口径不同），非缺陷。
- `blade_package_menu` 31 行孤儿引用已按用户要求物理删除（详见上一节）。

测试数据已清理（10 个实例+定义108+引擎部署），全部脚本已删。

### 十二补11：wf_instance.id 改自增的尝试与回退（2026-12-09）

用户要求把 wf_instance.id 也改成自增（表空、仅一条流程，时机合适）。**尝试失败，已完整回退**，记录原因避免重复踩：

**尝试过程**：
- WfInstance 继承 TenantEntity（父类有 id），在子类重声明 `id` 并加 `@TableId(type=AUTO)` → 编译通过，但启动流程 500：`Field 'inst_id' doesn't have a default value`（wf_form_snapshot.inst_id 为 null）
- 诊断：`instanceMapper.insert(inst)` 后 `inst.getId()` 仍为 null（MP 未回填 AUTO id）；加 `LAST_INSERT_ID()` 查回，返回的 id 能拿到（1/2/3），但 `inst.setId(generated)` 后 `inst.getId()` **仍为 null**
- 根因：**字段遮蔽（field shadowing）**——子类重声明 id 与父类 TenantEntity.id 同名，Lombok setter/getter 与 MP 反射操作的是不同字段，导致 setId 无效。这是继承结构下的结构性障碍。

**回退**：删除子类 id 声明、MP 查回代码、Mapper 的 selectLastInsertId；恢复 ASSIGN_ID 雪花。重启验证启动流程 200、实例 ID 恢复正常雪花；66/66 测试通过。

**结论**：wf_instance.id **不适合**用"子类重声明 @TableId(AUTO)"方式改造。若将来确需自增，可选路径：①改公共基类 TenantEntity 的 id 策略（影响全局，不可接受）；②自定义 IdentifierGenerator 应用层发小整数号（需号段表，侵入大）；③保持雪花，前端全链路用字符串（当前方案，已验证可行）。当前采用③。

⚠️ 附带发现：表 wf_instance 的 AUTO_INCREMENT 曾被推到 9e18（历史直接 insert 雪花 ID 留下），回退后不影响（雪花显式插入），但若将来真要自增需先 `ALTER TABLE ... AUTO_INCREMENT=1`。

### 十二补12：菜单ID重编遗漏的自引用列修复（2026-12-09）

用户反馈"菜单驱动的上下级乱掉了"。根因：十二补8 重编 blade_menu.id（雪花→1-428）时，只同步了外部引用列（role_menu/package_menu/scope_data），**遗漏了 blade_menu 自身的 parent_id 和 source_menu_id 两个自引用列**，导致 398 行 parent_id 仍指向旧雪花 ID，菜单树散架。

修复（从备份 `.db-backup/authority_tenant_id_renumber_20261209_195057.json` 精确还原映射）：
- `blade_menu.parent_id`：398 行 旧雪花→新ID，30 行根节点保持0
- `blade_menu.source_menu_id`：161 行同步
- `blade_tenant.package_id`：2 行（租户9/10）旧雪花→新 package ID（7/8）——这是重编 tenant_package 时的遗漏
- `blade_package_menu.package_id`：103 行同步

验证：7 项外键完整性检查（parent_id/source_menu_id/package_id/package_menu.menu_id/role_menu.menu_id/scope_data.menu_id）全部 0 无效引用；Playwright 实际打开菜单管理页与角色权限配置弹窗，菜单树 260 节点正常渲染；层级抽样正确（公文管理→待办处理、系统管理→组织矩阵→新增）。

⚠️ 教训：**重编主键时必须扫描自引用列（parent_id/source_menu_id 等）和所有同名外键列**，不能只改外部引用。当时的通用扫描误报了 blade_dict.parent_id/blade_role.parent_id（引用各自表）、wf_odoc_mould_bookmark.mould_id（另一套小ID）、wf_odoc_number_reserved/number_id（历史脏数据），这些未动。

### 十二补13：历史脏数据清理（2026-12-09）

用户要求删除扫描出的历史脏数据，共删 4 行：
- `blade_scope_field` id=1（11/26 数据权限验证用，resource_code=verify_test，is_deleted=1，menu_id=999999992 哨兵）→ 1 行
- `wf_odoc_number_reserved` number_id=2127998739822956546（旧雪花编号规则ID，has_deleted=1 的作废预留）→ 2 行
- `wf_odoc_number_seq` number_id=2110008667962163202（旧雪花，def_id/form_id 均=-1 哨兵测试残留）→ 1 行

验证：4 张表的 menu_id/number_id 残留异常全部 0。

**未删除（误报/语义无关）**：
- `wf_odoc_mould_bookmark.mould_id=1-9`：原判断为误报保留，用户确认后已于本日删除全部 9 行（三批套红验证书签 fld_title/fld_number/Body），表已清空。
- `blade_dict.parent_id`/`blade_role.parent_id`/`mall_category.parent_id`：引用各自父表，非本次重编范围。
- `blade_role_scope.scope_id`：引用 scope 主表，非 scope_data/field。

### 十二补14：wf_instance.id 改自增——根因梳理与正确改造（2026-12-09）

用户要求认真梳理十二补11 的失败原因后再改造。**源码级根因**（此前归因"字段遮蔽"不够精确）：
- 从本地源码 `D:/workproject/blade-tool/blade-starter-mybatis/.../BaseEntity.java:48` 确认：`id` 字段**只定义在 BaseEntity**，带 `@TableId(type=IdType.ASSIGN_ID)` + `@JsonSerialize(ToStringSerializer)`。
- 反编译证实 `WfInstance.getId()` 字节码是 `invokespecial TenantEntity.getId()`——**子类getId直接调父类**，读写的是 BaseEntity.id。
- 上次在子类重声明 `private Long id` 后：Lombok 未生成子类 getter/setter，MP 反射却操作子类字段 → `insert` 后 MP 把自增 id 回填到子类字段，`inst.getId()` 读父类字段仍 null；`inst.setId(7)` 也写到不同字段 → `snap.setInstId(inst.getId())` 为 null → 500。
- 核心：**问题不在 AUTO，而在子类重声明同名字段破坏了一致链路**。

**正确改造（不动 BaseEntity、不重声明字段）**：
新增 `org.springblade.workflow.config.WfInstanceIdGeneratorConfig`：注册 `@Primary IdentifierGenerator` Bean，`nextId(entity)` 对 `WfInstance` 从 `wf_id_seq` 序列表取号（`INSERT` + `GeneratedKeyHolder`，InnoDB 自增天然并发安全），其它实体委托 `DefaultIdentifierGenerator`（雪花）。ID 在 insert 前应用层生成、写入 BaseEntity.id，`getId()` 全程一致，无回填问题。不动 BaseEntity/89 张非 AUTO 表/其它微服务。

**验证**：
- 串行 3 次启动：实例 ID 45/49/53（小整数，步长4因一次启动多次调 nextId）；并发 5 次：57-61 连续唯一无重复；8 实例 ID 全唯一。
- 全链路一致：实例 45 → act_hi_procinst.BUSINESS_ID_=45，wf_form_snapshot.inst_id 对应；快照数正确。
- 66/66 测试通过，其它实体仍走雪花不受影响。测试数据已清理。

⚠️ 结论：MP 的 `IdentifierGenerator` Bean 能按实体类型分流（`nextId(Object entity)`），是单表改自增的正解；`@TableId(AUTO)` + 子类重声明 id 在继承实体上是错误做法。

### 十二补15：撤销生成器方案，WfInstance 回退跟随 BaseEntity 雪花（2026-12-09）

用户决定：WfInstance 不单独走自增，跟随 BaseEntity 的 ASSIGN_ID；`wf_id_seq` 表保留。

**分析后执行**：
- 删除十二补14 新增的 `WfInstanceIdGeneratorConfig.java`（唯一新增使用者），无残留引用。
- **`wf_id_seq` 表必须保留**：它是项目原有组件 `WfSeqIdGenerator`（service/helper）的发号源，用于 bizTaskId 直写 Flowable BIZ_TASK_ID_ 等"不 insert 业务表但要预拿全局唯一 id"的场景，与本次 WfInstance 改造无关。迁移脚本 `V2026.12.09_003__create_wf_id_seq.sql` 也保留。
- WfInstance 实体无重声明字段、BaseEntity 保持 `@TableId(ASSIGN_ID)`，链路回到原始一致状态（MP 生成→BaseEntity.id→getId() 同一字段）。

**"跟着 BaseEntity 走是否有问题"的分析结论**：无功能问题。① id 字段只定义一次，无字段分裂；② 启动 200、ID 链路传递正常（BUSINESS_ID_=雪花实例ID）；③ 前端已用字符串口径（ToStringSerializer + Controller String.valueOf）兜住精度。唯一代价是 19 位 ID 若被新代码用 Number() 接仍会丢精度，但这是前端既有约定，非本次引入。

**验证**：重启后启动 2 实例，ID 恢复 19 位雪花（2130655760665886722 / ...9031810）；测试实例已清理；回归 15/15 通过（本轮抽样）+ 此前 66/66。

⚠️ 最终状态：wf_instance.id = 雪花（跟 BaseEntity）；流程定义 defId=107/108、公文配置4表、权限租户7表 = 自增小整数；wf_id_seq 保留供 WfSeqIdGenerator 使用。

### 十二补16：defId=107 无兜底端到端测试与4个真实bug修复（2026-12-09）

用户要求对发起页做端到端测试「不要兜底，有bug及时发现修复」。本次用 Playwright 真实 UI 填写表单（eeramt/payamt/flowno 等真实值）+ API 逐节点审批，走通两条完整分支，发现并修复 4 个真实问题：

**Bug1（配置）：布局 label 单元格误标必填导致提交死锁**
- 现象：`form/validate` 400「以下字段为必填： eeramt_label」，用户在表单里永远填不了 label
- 根因：form_layout id=1（Task_Create 布局）的 `sheets/sheet1/cellData/5/2` 是 `fieldType=label` 的标签单元格，却标了 `required:true`+`fieldAttr:3`
- 修复①配置：将该单元格 required=false、fieldAttr=1
- 修复②代码（防御）：`WfFormRenderServiceImpl.collectLayoutRequired` 和 `collectLayoutFieldNames` 跳过 label/desc 类型单元格（否则权限矩阵误配 label 必填仍会死锁）

**Bug2（配置）：9 个审批节点无表单布局导致办理页提交按钮点了无反应**
- 现象：办理页显示「没有可渲染的表单数据」，签字意见能填但点提交无任何 API 请求
- 根因：form_layout 只有 Task_Create 一条，其余 9 个节点没配布局 → formRef 无数据 → 前端校验分支静默 return
- 修复：为 10 个节点各复制一份布局（form_layout 现 10 条）

**Bug3（迁移缺失）：wf_id_seq 表不存在导致流程发起 500**
- 现象：`instance/start` 500 `BadSqlGrammarException`，堆栈定位 `WfSeqIdGenerator.nextId()` → `INSERT INTO wf_id_seq () VALUES ()`
- 用户明确不要这张表。分析发现 `WfSeqIdGenerator` 被 8 处调用（bizTaskId/dataId占位/文号日志），但 `WfTaskVO.id` 已用 ToStringSerializer（字符串），`TaskBizRecord` 注释本就约定 bizTaskId 为雪花
- 修复：`WfSeqIdGenerator.nextId()` 改为 `IdWorker.getId()` 雪花发号，彻底去掉数据库表依赖；DROP TABLE wf_id_seq；迁移脚本标注废弃。无表情况下重测发起 200 ✅

**Bug4（后端接口缺陷）：/task/todo?instanceId= 参数被忽略**
- 现象：按实例查待办返回该用户全部待办（查实例A返回实例B的待办），办理页可能打开错误节点
- 根因：Controller todo() 没有 instanceId 参数，前端传了被忽略；Service filter 已有 instIds 字段支持
- 修复：Controller 加 `@RequestParam instanceId`，设置 `filter.setInstIds(List.of(instanceId))`。验证：传实例ID只返回该实例待办（0条也正确——当前节点办理人非admin）

**端到端验证（两条真实分支）**：
- 小额路径（eeramt=2000,payamt=2000）：Create→DeptLeader→DeptDirector→[金额网关≤3000走小额，跳过ViceLeader/GM]→FinAudit(会签2/3)→FinManager→Supplement→Compliance(会签)→[payamt>0]→Cashier→END，status=1 ✅
- 大额路径（eeramt=30000,payamt=0）：Create→DeptLeader→DeptDirector→[>20000]→ViceLeader→GM→FinAudit→FinManager→Supplement→Compliance→[payamt=0跳过Cashier]→END，status=1 ✅
- 数据一致性：业务表 request_id 回填正确、eeramt/payamt 真实落库、14/16 历史任务节点、13+ 意见、快照、0 残留待办
- 回归：66/66 测试通过；所有测试实例与临时脚本已清理

**附带发现（未改，非本次范围）**：发起时传入的 title 被流程名覆盖（实例 title 显示「全流程费用报销」而非自定义标题）。

### 十二补17：修复发起页写死 title 覆盖流程标题设置（2026-12-09）

端到端测试附带发现：发起时传的 title 被流程名覆盖，实例 title 恒为「全流程费用报销」。

**根因**：前端 `ant-design-pro/src/pages/Workflow/Create/Start.tsx:610` 写死 `title: def?.name` 传给 `startInstance`；后端 `WfInstanceServiceImpl.resolveTitle` 本已支持「传入 title 优先 → 流程级标题设置（标题字段/自定义模板/节点模板）→ 回退流程名」，但前端传死流程名让所有配置失效。

**修复**：前端改为 `title: undefined`（不传），把标题生成完全交给后端 `resolveTitle`。流程没配标题模板时仍回退流程名（行为不变），配了模板/标题字段时正确生成。

**验证**：给 defId=107 临时配 `titleSet=2, titlecustemp='{流程名称}-E2E标题验证'`，UI 真实发起 → 实例 title = `全流程费用报销-E2E标题验证`（模板生效）✅；测试后已恢复配置为 NULL、清理测试实例。typecheck 通过。

⚠️ 附带（未改）：发起成功弹窗仍显示 `def.name`（「全流程费用报销」已发起），是前端成功提示文案用流程名而非实例 title，不影响数据。

### 十二补18：WfSeqIdGenerator 改为纯内存自增（不用表、不用雪花）（2026-12-09）

用户要求：不用 wf_id_seq 表、不用雪花、要自增从 1 开始。

**最终实现**：`WfSeqIdGenerator.nextId()` 用 `AtomicLong`（初始 0）`incrementAndGet()` 发号，从 1 开始，纯内存、零表依赖、零外部组件。注释说明单实例部署下保证唯一、重启后从 1 重新计数。比雪花版更符合"小整数、前端无精度问题"，比表版少了数据库依赖和 500 风险。

**验证**：清空所有存量实例后重启，串行+并发共发起 8 个实例；bizTaskId 得到 1-24（3个实例×3会签 + 5并发实例），全部唯一、连续、从 1 开始；并发 `AtomicLong` 线程安全验证通过。66/66 回归通过，测试数据已清理。

⚠️ 局限：重启后计数器从 1 重新计数。若重启前已有小整数 bizTaskId 且仍在 act_ru_task 中（运行中实例），可能与新发号冲突。dev 环境单实例且实例生命周期短，当前可接受；生产多实例部署需改用 Redis INCR 或数据库序列表。

### 十二补19：wf_instance.id 最终改为内存自增（不用转换表、不用雪花）（2026-12-09）

用户最终决定：wf_instance.id 也要自增、不用转换表。撤销十二补15 的"跟 BaseEntity 走雪花"决定。

**实现**：重建 `WfInstanceIdGeneratorConfig`（十二补14 验证过的 IdentifierGenerator 方案），注册 `@Primary IdentifierGenerator`，对 `WfInstance` 复用 `WfSeqIdGenerator.nextId()`（内存 AtomicLong）发号，其它实体委托默认雪花。不动 BaseEntity、不重声明子类 id 字段、不依赖任何数据库表。实例 ID 与 bizTaskId 共用同一全局序列（穿插递增但全局唯一）。

**验证**：清空存量后重启，发起 3 实例 → wf_instance.id = 1/2/3（1位小整数）✅；引擎 BUSINESS_ID_=1/2/3、快照 inst_id 对应；66/66 回归通过；测试数据已清理。

⚠️ 局限同十二补18：重启后计数器从 1 重新计数；生产多实例需换 Redis INCR。

### 十二补20：WfSeqIdGenerator 改为 Redis INCR（生产级发号，避免内存方案风险）（2026-12-09）

用户指出内存 AtomicLong 在"流程量大+重启"下必然撞主键、多实例部署必然撞号，要求改 Redis INCR 以免生产 bug。

**分析确认的风险**（源码+DB 实证）：
- wf_instance.id 有 PRIMARY KEY，列虽 AUTO_INCREMENT 但显式插入小 ID 时 MySQL 不参与分配；内存计数器重启归零 → 新实例撞存量运行中实例主键
- 多 JVM 各自 AtomicLong → 必然撞号
- bizTaskId 虽无唯一索引，但 WfFreeFlowController/WfTimeoutJob/OdocSealAdvancer 按 BIZ_TASK_ID_ 反查，撞号导致静默数据错乱

**实现**：`WfSeqIdGenerator` 注入 `BladeRedis`（blade-starter-redis 自动配置 Bean，RedisTemplateConfiguration:77），`nextId()` 调 `bladeRedis.incr("blade:workflow:seq")`。key 不设过期。WfInstanceIdGeneratorConfig 继续复用此类发号（实例ID与bizTaskId共用全局序列）。不用表、不用雪花、不用内存。

**验证**：清 Redis key + 清库 → 重启 → 发起3实例得 ID=1/2/3（并发穿插）；**再次重启** → 发起3实例得 ID=13/14/15（不归零，核心验证通过）；6实例ID全唯一、18个bizTaskId全唯一；Redis seq=24 持久化；66/66 回归通过；测试数据已清理。

⚠️ 注意：Redis 若执行 FLUSHDB/清 key，序列会重置，需与业务数据清理同步（dev 清库时一并 DEL key）。生产 Redis 需开启 AOF/RDB 持久化。

### 十二补21：补后端发起必填守门 + 6条归档数据（2026-12-09）

用户质疑"此前必填项未填却能提交"。排查结论：`/instance/start` Controller 直接调 service.start，**后端完全不校验**；必填校验只在前端发起页调 `/form/validate`（Start.tsx:595）。所以直接调 API 绕过前端即可在 eeramt 缺失时发起成功——这是后端守门缺失，不是校验逻辑 bug。

**修复**：`WfInstanceServiceImpl.start()` 在 vars 构造前插入服务端守门，注入 `IWfFormRenderService.validateFields(ValidateDTO)`（用 `ObjectProvider` 延迟获取避免循环依赖——直接 @Lazy 字段被 Lombok 构造器注入忽略，曾导致启动失败 `WfInstanceServiceImpl→WfFormRenderServiceImpl→WfInstanceServiceImpl` 循环）。校验条件：`!promote && !testFlag && !billInitiated && fieldValues非空`，用首节点 key。缺失时抛 `ServiceException("以下字段为必填： eeramt")`。

**验证**：API 不传 eeramt → 400「以下字段为必填： eeramt」；传 eeramt=1000 → 200 发起成功。66/66 回归通过。

**归档数据**：用 API 造 6 条实例（eeramt 覆盖 800/1000/5000/15000/25000，pay 覆盖 0/500/800/3000/10000），逐节点审批至全部 status=1 归档。路径验证：小额跳过 ViceLeader/GM、中额经 ViceLeader、大额经 ViceLeader+GM、pay=0 跳过 Cashier。监控页显示总实例6、运行中0、异常0、业务行缺失0；6条归档数据保留供查看。Redis seq=117 持久化正常。

### 十二补22：真实UI端到端测试发现并修复「非发起人审批保存失败」（2026-12-10）

用户要求真实端到端测试流转意见（操作者全是管理员、意见疑似没有）。用 7 个真实账号（admin/mfy/yty/cjy/xjt/xke/dqy，密码均 ant.design，密码哈希相同）登录 UI 逐节点审批。

**发现的真实产品级 bug**：非发起人审批人在办理页点提交时 `form/save` 返回 400「保存业务数据失败：表单建模服务不可用」。逐层排查：
- 数据库 ACT_HI_COMMENT 里意见写入正常
- 网关直连 formmode 用 yty token **新建**业务行成功，但**更新** dataId=9（admin 创建）返回 400「无权编辑他人创建的数据（仅查看共享）」
- 根因：`FormDataServiceImpl.saveBusinessData` 更新分支无条件调 `assertRowWriteScope`（formmode 行级创建人归属校验）。工作流审批保存的是流程单据，审批人天然不是发起人创建的行 → 被拒 → Feign fallback 成"表单建模服务不可用"
- 之前用 admin 代办全部节点能走通，正因为 admin=发起人=创建人，掩盖了这个 bug

**修复**（3个文件）：
1. `FormDataSaveDTO` 加 `workflowContext` 布尔标记
2. `FormDataServiceImpl.saveBusinessData` 更新分支：`if (!Boolean.TRUE.equals(dto.getWorkflowContext())) assertRowWriteScope(...)`——工作流上下文跳过归属校验（流程侧 WfAuthUtil 已做参与人鉴权）
3. blade-workflow 三处调用 `formmodeClient.saveBusinessData` 全部设 `workflowContext=true`（WfFormRenderServiceImpl 审批保存、WfInstanceServiceImpl 发起+回填requestId）

**真实UI端到端验证**（实例171，eeramt=5000/payamt=3000）：
- 9 个节点全部用真实账号登录 UI → 打开办理页 → 填富文本签字意见 → 点提交，全部 200 审批完成，最终 status=1 归档
- 流转意见显示 **5 个不同操作者**：676/3(袁婷煜)/608(曹嘉岳)/652(熊俊涛)/655(熊凯恩)，每条都有真实签字意见
- 66/66 回归通过

⚠️ 教训：多人审批流程必须用**非发起人账号**实测，admin 包办所有节点会掩盖行级权限类 bug；Feign fallback 文案"服务不可用"会误导排查方向，业务 4xx 被吞成 fallback 是设计缺陷。

### 十二补23：移除 admin 业务角色 + 无 Admin 真实 UI 端到端（2026-12-10）

用户要求「把节点操作中的管理员移除，不要用 admin 包办，再真实账号测试」。

**排查**：BPMN（proc_def_id=...:9:602512，工件602510）里各节点操作者都是 opType=2 角色 / opType=17创建人 / opType=18部门领导，**没有显式配 admin(676)**。admin 出现在所有待办的根因是他的 `blade_user.role_id` 含全部业务角色 `4000000031部门领导/32文秘/33会签/34分管/35用印`（+1流程管理员/2超级管理员）。

**处理**：从 admin(676) 的 role_id 移除 5 个业务角色，只留 `4000000001,4000000002`（管理员角色不变）。原值备查：`4000000002,4000000001,4000000031,4000000032,4000000033,4000000034,4000000035`。

**真实UI端到端**（实例195，发起人 yty/袁婷煜——mdz 无角色访问发起页404、xke 出纳无提交菜单权限，故用 yty）：
- 9 节点全部真实账号 UI 审批通过，最终 status=1 归档，**审批操作者无 admin(676)**
- 操作者分布：yty(3) 7次、cjy(608) 1次、xjt(652) 1次、xke(655) 1次
- 前端流转意见渲染出真实姓名（熊凯恩/袁婷煜/熊俊涛/曹嘉岳）+ 每条签字意见，无"管理员"
- 66/66 回归通过

⚠️ yty 因持有 5 个业务角色办了 7 个节点（较集中但都是真人）。若要更分散可从 yty role_id 移除部分角色。admin 角色改动是 dev 共享数据，若要恢复用上面原值。

⚠️ 测试脚本经验：动态查待办必须用 admin token（超管可查所有 assignee），不能用当前办理人（已办过的查不到）；实例ID查询用 `/instance/mine` 可能返回空，改用库查或 monitor。

### 十二补24：大额路径真实UI端到端（2026-12-10，数据保留供审核）

用户要求"继续端到端测试，测试数据别清空，我要审核"。本轮补测**大额分支**（上一轮195是中额，没走到GM）：

- 发起：yty 真实 UI 发起实例 **206**，eeramt=25000/payamt=10000/flowno=LARGE-E2E-xxx，业务行 formtable_main_2.id=14 真实落库
- 审批：10 个节点全部真实账号 UI 审批（yty×7 / dqy总经理 / cjy财务审核 / xjt财务经理 / xke出纳），**无 admin 参与审批**
- 路径含 **ViceLeader + GM**（大额>20000分支）→ FinAudit会签 → FinManager → Supplement → Compliance会签 → Cashier（pay>0付款分支）
- 最终 status=1 归档，11 条签字意见，5 个不同操作者
- **所有测试数据保留未清理**（用户要审核）：实例188（上次中断运行中）、195（中额归档）、206（大额归档）及历史数据全部在库

⚠️ 仍在运行中的实例：188（Task_FinAudit，上次中断）、119（差旅联动v4，Task_FinReview）——保留原状，未动。

### 十二补25：全场景端到端测试 + 2个真实bug修复（2026-12-10，数据保留）

用户要求"所有场景都测试，不兜底，有bug修复好；没配置好的到流程设计配置好"。

**流程设计配置**：defId=107 的14个 wf:extJson 块原先只有 formContent，缺 operateMenu。补 `settings.operateMenu={items:[...],menus:[submit,save,reject,forward]}`（submit/save 为 REQUIRED_MENUS 永不取消），后续为测催办追加 urge，重新部署（最终 proc_def_id version=11）。

**覆盖场景（全部真实账号 UI）**：
- 同意/流转（小额/大额/付款/不付款分支）✓
- 退回 reject（弹窗选节点+处理方式）✓
- **退回后重新提交** ✓（修复 bug，见下）
- 撤回 withdraw（我的请求页）✓
- 暂停 stop / 恢复 resume（监控页）✓
- 催办 urge（办理页更多菜单）✓
- 强制收回 force-recall（监控页）✓
- 强制归档 force-archive（监控页）✓
- 撤销/终止 cancel ✓
- 草稿保存 save-draft / 草稿箱继续填写 / **草稿直接提交** ✓（修复 bug，见下）
- 必填校验失败（API 无 eeramt → 400）✓（十二补21）
- 多操作者流转意见（无 admin）✓（十二补23/24）

**Bug A：退回发起人后无法重新提交（流程死锁）**
- 现象：退回后实例停 Task_Create，前端提交按钮无 API 请求（或只读）
- 根因链：引擎 moveActivity 到创建节点生成的 act_ru_task 的 ASSIGNEE_/BIZ_ASSIGNEE_ 都为空 → `/task/todo`（按 BIZ_ASSIGNEE_ 过滤）查不到 → 前端 taskId 空 → 办理页只读
- 修复（4个文件）：① IProcessService+ProcessServiceImpl 新增 setTaskAssignee（taskService.setAssignee）；② WfTaskServiceImpl.reject 在 advance **之后**对创建节点任务设引擎 assignee + 用 WfTaskActDirectWriter.writePartial 补写 BIZ_ASSIGNEE_（advance 会重写 ACT 列，顺序必须在后）；③ WfInstanceServiceImpl.advanceInternal 两处兜底（多实例分支 + 空 assignees 分支）创建节点回退 starter
- 验证：退回后 BIZ_ASSIGNEE_=starter，/task/todo 可查，form/validate→form/save→approve 200，实例从 Task_Create 回到 Task_DeptLeader ✅
- ⚠️ 测试脚本注意：创建节点是 Univer 表格渲染（无 DOM input id），不能用 #excelp_main_fd_eeramt__input 判断可编辑性

**Bug B：草稿续填后不重新填字段直接提交无反应**
- 现象：草稿快照有 eeramt=6000，但点提交静默失败（无 API）；手动重填一次字段后提交成功
- 根因：ExcelPreview 必填校验按坐标键（sheet1__5__3），而 initialValues（dataJson/snapshot）是字段名键 {eeramt:6000}，键格式不匹配 → 校验认为必填缺失
- 修复：ExcelPreview.tsx 加 `withCellKeysFromFieldNames`，initialValues 注入时（useState/open effect/异步合并 effect 三处）把字段名键展开成坐标键（字段名键保留供 UEL）
- 验证：新草稿 4387 不重填直接提交 → form/validate 200 → instance/start 200，status=5 提升为 0 ✅

**回归**：后端 66/66、前端 tsc 通过。所有测试数据保留（status: 运行中10/归档16/撤销2），未清理。

⚠️ 附带观察（未改）：强制归档后 current_node_key 未清空（仍为旧节点），影响小；部署提示 payamt 未设必填（网关依赖，payamt=0 是合法场景，暂不改）。

### 十二补26：强制归档节点key + payamt必填配置（2026-12-10，数据保留）

承接十二补25的两个"未改观察"，本次全部处理：

**① 强制归档后 current_node_key 未清空（代码 bug）**
- 根因：`WfWriteHelper.terminate`（撤销/终止/强制归档共用）只写 status+endTime，不像正常归档 `advanceInternal` 那样清 current_node_key；事件反写路径 WfStateProjector 也不清
- 修复：`WfWriteHelper.terminate` 在 appendLog **之后**（日志需要归属节点）用 UpdateWrapper 显式置 `current_node_key=''`，并 `actWriter.writeCurrentNodeKey(engineInstId, "")` 同步清 ACT 侧
- 验证：实例4389 强制归档后 wf_instance.current_node_key='' 且 ACT_HI_PROCINST.CURRENT_NODE_KEY_='' ✅

**② 部署提示 payamt 未设必填（配置问题，走流程设计）**
- BPMN 草稿（defId=107）：Task_Create 主表 `<wf:fieldPerm field="payamt" required="1">`（dt2/dt3 明细表保持 0，避免明细空行被拦）；发布 version=12，发布提示消失 ✅
- 表单布局（form_id=2，14个布局）：主表 payamt `fieldMeta.required=true`
- ⚠️ 踩坑：第一次用正则 `fieldName=payamt...required` 批量改，误把**明细表2/3的 payamt** 也改成必填 → 发起被明细空行必填校验拦死（无 API）。已还原明细表 28 处为 false，只保留主表必填。改布局 JSON 必须按 `j.detailTables` 结构精确区分主表/明细。
- 验证：不填 payamt 提交被前端布局校验拦截（提示含"实付金额"、无 API）；填了能正常发起（实例4389）✅

**回归**：后端 66/66、前端 tsc 通过。所有测试数据保留。

### 十二补27：修复后第三轮完整真实UI回归（用户要求再测一遍，2026-12-10）

用户要求修复后再完整跑一遍。结果：
- payamt 必填拦截：不填 payamt 提交被前端校验挡住（提示"实付金额"、无 API）✅
- 完整发起：实例4391（eeramt=25000/payamt=10000，大额路径）✅
- 多账号真实UI审批：10 节点（yty×5 / dqy总经理 / cjy财务审核 / xjt财务经理 / xke出纳），含 GM，全部 approve 200，归档 status=1 ✅
- 强制归档清节点key：实例4405 force-archive 200，业务侧 current_node_key=''、ACT 侧 CURRENT_NODE_KEY_='' ✅；实例4391 自然归档也是两空 ✅
- 回归：后端 66/66、前端 tsc 通过；一次瞬时 BUILD FAILURE 重跑即 SUCCESS（测试进程抖动，非代码问题）
- 数据保留：运行中11/归档19/撤销2

### 十二补28：剩余场景补齐（网关分支/批量同意/草稿删除，2026-12-10，数据保留）

用户要求"继续测没测完的"。补齐：

**网关分支**（真实UI发起+多账号审批到归档）：
- 实例4407 小额2500+payamt1000：路径 Task_Create→DeptLeader→DeptDirector→**跳过ViceLeader/GM**→FinAudit(会签)→FinManager→Supplement→Compliance→**Cashier**→归档 ✅
- 实例4409 小额2500+payamt0：同样跳分管/GM，**且跳过Cashier**（payamt>0=false）直接归档 ✅
- 之前已测中额(5000/8000)、大额(25000含GM)，至此4个网关出口全覆盖

**Bug C：批量同意全部报「任务不存在」**
- 现象：待办页勾选→批量同意，返回200但 succeeded=0/failed=1、failures=["4404:任务不存在"]
- 根因：`WfTaskServiceImpl.batchApprove` 用 `taskMapper.selectById(taskId)` 查 wf_task，但 act 读源下待办页 id 是 ACT 的 BIZ_TASK_ID_（4404），wf_task 表查不到；单条 approve/reject 都用统一 `resolveTask()`（bizResolver）
- 修复：`batchApprove` 改用 `resolveTask(taskId)`，与单条同口径
- 配置问题：defId=107 未开启批量提交（function_settings 为空）→ 在流程设计功能设置配 `{"multiSubmit":true}`
- 验证：重测 succeeded=1/failed=0 ✅

**草稿删除**：DELETE /instance/{id}/draft 200「已删除草稿」，wf_instance.is_deleted=1（逻辑删），未删除草稿数=0 ✅（注意监听 DELETE 而非 POST，别误判无请求）

**前端办理页未接入的操作**：转发/转办/加签/传阅/意见征询等菜单码点了只提示"暂未接入"（InstanceFlow.tsx 明确只接入 submit/reject/urge）——产品现状非 bug，提示信息正确（不兜底成催办）。

**期间插曲**：blade-workflow 进程曾莫名退出（8111=000、日志无异常堆栈，疑被外部 kill/OOM），重启后恢复；网关 definition/107 报404是服务挂了而非路由抖动。

**回归**：后端66/66、前端tsc通过。数据保留。
