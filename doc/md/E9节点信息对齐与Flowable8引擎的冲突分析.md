# E9 节点信息对齐与 Flowable 8 引擎的冲突分析

> 关联文档：[E9节点详情页面功能分析与SpringBlade差距.md](E9节点详情页面功能分析与SpringBlade差距.md)
>
> **背景澄清**：本项目 SpringBlade 已上线 **Flowable 8 流程引擎**（内部称 flowtable8），"节点信息"页面只是 **UI/交互参考 E9**。因此本文分析的不是"两个工程项目的冲突"，而是：**E9 节点信息页面开放的功能项，与 Flowable 8 引擎原生语义及本项目当前用法之间，哪些对不上、哪些必须二选一。**
>
> 结论先行：**节点信息页的配置绝大多数都用得上，但"用在哪一层"不同——少数直接驱动 Flowable 8（A 类），多数由平台在渲染/校验/闸门/台账层消费（B 类），个别确实只持久化未接入（C 类）。真正与引擎语义冲突、必须定"以谁为准"的只有 4 处：子流程、会签/签字顺序、超时、节点类型体系。**

---

## 一、两层能力边界（先分清谁管什么）

### 1.1 Flowable 8 引擎管什么

引擎只负责：流程定义部署、流程实例生命周期、任务生成与完成、网关路由、多实例、计时器 Job、变量与历史。

项目当前实际启用的引擎能力（仓库内 `application.yml` 可验证值）：

| 引擎能力 | 当前状态 |
|---|---|
| UserTask / Gateway / StartEvent / EndEvent | 正常使用（主干流程） |
| 引擎多实例 MI | `engine-multi-instance.enabled=true`，灰度名单为空 → 全部节点走引擎 MI |
| AsyncExecutor | `async-executor-enabled=false` |
| ServiceTask / ScriptTask / ReceiveTask / CallActivity / SubProcess / BusinessRuleTask / SendTask | **发布期全部硬拦**（7 类，见 `validateForDeploy`） |
| Flowable 原生 timer Job | 有 `WfTimerJobScanner`，但 `s3-timer-enabled=false` → 不启用 |
| Flowable Form / DMN | 不使用（自建 formmode 渲染链） |

### 1.2 配置到底"用不用得上"——三分类

节点信息页的配置**不是"与 Flowable 8 无关 = 没用"**，而是用在不同层。按消费路径分三类：

#### A 类：平台读取后**直接驱动 Flowable 8 引擎**（配置真的进引擎）

| 配置项 | 如何驱动引擎 |
|---|---|
| 操作者 → 多实例 | 部署期读 `wf:operator`，注入 `multiInstanceLoopCharacteristics` 与 `assignee=${wfMiAssignee}`；运行期注入 `wfMiAssignees_<nodeKey>` 集合变量，引擎据此生成多实例任务 |
| 操作者 → 待办 | 直写引擎原生表的 `BIZ_ASSIGNEE_`（非 MI 模式的办理人）与 `DUE_DATE_` 列 |
| 指定流转 | 调引擎 `moveActivityIdTo` / `moveSingleActivityIdToActivityIds`，真实改变 token 位置 |
| 超时自动通过/流转 | 调 `taskService.complete()` 完成任务 |
| 签字意见文本 | 调 `taskService.addComment()` 写入 `ACT_HI_COMMENT` |

#### B 类：引擎不感知，但**由平台在引擎外围真实消费**（配了确实生效，不是白配）

| 配置项 | 消费层 |
|---|---|
| 发起权限（创建节点 6 类操作者） | 引擎启动前的列表过滤 |
| 字段权限 / 明细权限与筛选 | 表单渲染 + 必填校验 |
| 操作菜单 | 前端按钮渲染 + 后端动作闸门 |
| 签字意见必填/模板/显示范围 | 渲染下发 + 前置校验（部分仅前端） |
| 前后附加操作 | HTTP / SQL / 表单快照 / 自定义动作执行 |
| 节点字段校验 / 二次验证 | 办理前拦截 |
| 标题显示 / 表单日志范围 / 子流程 / 异常处理兜底 / 打印与意见显示 | 业务台账与通知 |

#### C 类：确实**只持久化、没有运行期消费点**（配了暂时不生效）

- 页边距 `formContent.margin`、移动模板 `formContent.mobile`——前端注释已自证"存得住、改得了，渲染端接入见后续批次"，后端无 reader。
- 流程级 `AdvancedSettings.addInOperate` / `selectNextflow`——仅声明，真正生效的是节点级配置。
- 节点回收站 / 节点维度日志——当前尚未实现，属待对齐能力。

### 1.3 关键结论

**绝大多数配置都用得上**：A 类翻译成引擎动作/数据，B 类在业务层生效，只有 C 类暂时白配。分析与冲突聚焦应在 A 类以及与 A/B 语义重叠的概念上。

---

## 二、4 处实质性冲突（E9 要求 vs Flowable 8 语义）

### 2.1 子流程：E9「节点级子流程设置 + 放开 CallActivity」 vs Flowable 8「CallActivity 硬拦、走业务层 triggerSubflow」

**冲突性质**：同一件事两种实现，不能并存。

| E9 侧 | Flowable 8 / 项目当前 |
|---|---|
| 节点详情有「子流程设置」面板，支持触发方式、子流程范围、数据汇总、结束提醒；文档建议"评估放开 CallActivity" | CallActivity / SubProcess **无条件硬拦**（`validateForDeploy:2640-2643`，文案"BPMN 子流程语义未归一，请用平台业务层子流程"）；实际走业务层 `triggerSubflow`（`NodeActionExecutor.doTriggerSubflow`，按 `flowKey` 查最新已发布定义、调 `instanceService.start()` 发起子实例、回填 parentId，防环深度 5） |

**为什么不能并存**：两套语义不同——CallActivity 是引擎级变量传递与生命周期联动，triggerSubflow 是业务动作触发 + 关系登记。若放开 CallActivity，同一节点的两套子流程会双发。

**结论**：**维持 CallActivity 硬拦**。E9 的子流程设置只对齐"业务层能表达"的部分（多触发规则、字段映射、数据汇总、结束提醒），不碰 BPMN 原生子流程。这是已拍板决定，不要反复。

### 2.2 会签/签字顺序：E9「签字顺序 0–999.99 + 会签属性 + 批次」 vs Flowable 8 引擎 MI

**冲突性质**：字段能对齐，语义需映射，不能直接照搬。

| E9 侧 | Flowable 8 / 项目当前 |
|---|---|
| 操作者表格有「签字顺序」独立字段（0–999.99），会签属性、批次；E9 对齐文档建议"独立签字顺序编排" | 当前 `engine-multi-instance.enabled=true` 且灰度名单空 → **全部走引擎 MI**；部署期对 `nodeType∈{1,2}` 的 UserTask 注入 `multiInstanceLoopCharacteristics`，运行期注入 `wfMiAssignees_<nodeKey>` 集合变量；放行由引擎完成条件驱动；`combineSignOrder` 取"节点级 + 操作组级更严格者" |

**冲突点**：
1. E9 的"签字顺序"是**每个操作者/组的排序值**，引擎 MI 是**集合 + 完成条件**，没有"逐人顺序"概念；
2. 自研计数那套（`signOrder==SIGN_ALL` 用 `countPending`、`SIGN_SEQUENCE` 用 `nextPending`、或签 `closeSiblings`）才是顺序语义，但当前默认关；
3. 批次（`batchNo`）只在"依次"分支逐批激活，是业务层语义。

**结论**：E9 的"签字顺序"可**保留为业务字段**，但必须映射为两种语义之一：要么走引擎 MI（忽略逐人顺序，只作为完成条件输入），要么走自研计数（顺序真正生效）。**不要在同一节点上同时启用两套**。建议：需要严格顺序的节点通过灰度名单退出引擎 MI（自研计数），其余节点签字顺序字段仅作展示/排序参考。

### 2.3 超时：E9「超时设置 + 重算历史」 vs Flowable 8 双计时器路径

**冲突性质**：两套计时机制并存，"重算"会踩在途实例不变量。

| E9 侧 | Flowable 8 / 项目当前 |
|---|---|
| 超时列表支持提醒时间、处理动作、保存并同步、**重算流程超时情况** | 业务层 `WfTimeoutJob` 扫 `ACT_RU_TASK.DUE_DATE_`（10 分钟一轮，MySQL GET_LOCK 选主），命中后按 `wf_node_timeout` 规则执行；另有 Flowable 原生 `WfTimerJobScanner` 扫 `ACT_RU_TIMER_JOB`，但 `s3-timer-enabled=false` 未启用 |

**冲突点**：
1. 两套计时源（业务 `ACT_RU_TASK.DUE_DATE_` vs 引擎 `ACT_RU_TIMER_JOB`）同时存在时，"重算历史"必须明确改哪一侧，否则业务规则改了但引擎 timer 没变（或反之）；
2. "重算"直接改在途实例的超时状态，撞项目不变量——**在途实例钉版本不放宽，任何迁移在途实例能力必须显式授权**。

**结论**：E9 超时面板的**配置项可对齐**（提醒、动作、多条规则），但"保存并同步"与"重算历史"需加约束：重算必须拿到显式授权、按 defId 灰度、明确只改业务侧 `ACT_RU_TASK.DUE_DATE_`，不与引擎 timer 混用。

### 2.4 节点类型体系：E9「7 种节点类型 + 节点属性」 vs Flowable 8 元素类型

**冲突性质**：名字相似但映射不同，"创建节点唯一"校验会误伤自动流程。

| E9 侧 | Flowable 8 / 项目当前 |
|---|---|
| 节点类型：创建(0)/批准(1)/提交(2)/等待(5)/自动处理(6)/归档(3)；节点属性：分叉起始/分叉中间/通过分支数合并/指定分支合并/按比例合并 | `nodeTypeOf` 按元素映射：UserTask+`wf:node.nodeType=0`→0，其他 UserTask→1，EndEvent→3，Gateway→7，ServiceTask/CallActivity/ScriptTask/BusinessRuleTask→6，ReceiveTask/事件→5，StartEvent→null；**nodeType=2（提交）不来自元素映射，只来自 UserTask 的 `wf:node` 扩展**；E9 的"节点属性（分叉/合并）"在 Flowable 8 里对应网关 + 多实例完成条件，项目未做同名字段映射 |

**冲突点**：
1. E9 的"节点属性"是节点上的枚举字段，Flowable 8 的分叉/合流是**独立网关元素**，不是节点属性——照搬 E9 字段会与引擎路由语义重复甚至矛盾；
2. E9 校验"创建节点有且仅有一个"，但纯自动流程（start→ServiceTask→end）没有创建 UserTask，若按"恰好 1"落发布门禁会被拒；
3. E9 的"归档节点至少一个"在 Flowable 8 里天然满足（EndEvent→nodeType=3），不构成冲突；但 E9 的"等待节点(5)"与 Flowable 的 ReceiveTask/事件映射语义不完全一致。

**结论**：节点类型**只对齐展示与编辑**，不照搬 E9 的"节点属性"字段（Flowable 8 用网关表达）。"创建唯一"校验改为**流程类型感知**：含人工发起的流程要求恰好 1 个创建 UserTask，纯自动/定时流程允许 0 个并声明发起入口。

---

## 三、可安全对齐的部分（无引擎冲突）

| E9 对齐项 | 为什么安全 |
|---|---|
| 节点回收站 | 业务层快照 + 恢复；注意快照要存**已部署 BPMN 工件**的 `wf:` 扩展（读源已全切 BPMN），不能只存业务表 |
| 操作者保存并同步 + 节点日志 | 已有"同步到其它节点"雏形（写目标节点 BPMN 扩展）；日志是新增审计维度，需覆盖引擎驱动流转 |
| 操作者多组 / 模板 / 签字顺序字段 | 只要签字顺序按 §2.2 映射清楚，数据模型与引擎解耦 |
| 列表分页 / 勾选 / 列定制 | 纯前端体验 |
| 打印版式 / 移动模板运行期接入 | 不切 Flowable Form 渲染内核即可（自建 formmode 保持） |
| 节点级数据保护 / 二次验证 | 业务层字段权限与办理前校验，引擎不感知 |
| 节点级公文设置 | 业务层 odoc，引擎不感知 |
| 节点维度日志 | 新增审计维度，覆盖 E7 桥经 `advance()` 的引擎驱动流转 |

---

## 四、总判断与落地建议

| 优先级 | 事项 | 建议 |
|---|---|---|
| P0 | 子流程 | 维持 CallActivity 硬拦，E9 子流程设置只对齐业务层可表达部分 |
| P0 | 创建唯一校验 | 改为流程类型感知，避免误伤纯自动流程 |
| P1 | 签字顺序 | 明确映射：引擎 MI 或自研计数二选一，同节点不双开 |
| P1 | 超时重算 | 显式授权 + 灰度 + 只改业务侧计时字段 |
| P2 | 其余 E9 对齐项 | 可并行推进，遵守 wf: schema 双改 + 漂移测试 + 重新发布纪律 |

**一句话**：E9 节点信息页面是"业务配置面板"，Flowable 8 是"执行引擎"——两者大部分不在一个层面，谈不上冲突；真正需要小心的是**那些同时被业务配置和引擎语义覆盖的概念**（子流程、会签、超时、节点类型），对这四类必须先定"以谁为准"，再对齐 UI。
