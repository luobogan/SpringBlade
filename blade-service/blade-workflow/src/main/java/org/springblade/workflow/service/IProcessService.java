package org.springblade.workflow.service;

import org.flowable.engine.history.HistoricActivityInstance;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.engine.repository.ProcessDefinition;
import org.springblade.workflow.vo.TaskVO;

import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * 流程<b>引擎适配</b>服务（Flowable）
 *
 * <p>职责边界：只做「引擎层面」的原子操作（发起、查任务、完成），
 * <b>不</b>涉及 wf_* 业务语义表。业务语义（实例/任务/日志/权限）由
 * {@link IWfInstanceService}、{@link IWfTaskService} 负责，
 * 以此保证 wf_* 与引擎表解耦，保留替换引擎的演进位。</p>
 */
public interface IProcessService {

    /**
     * 发起引擎流程实例
     *
     * @param procKey   流程定义Key（BPMN process id）
     * @param bizKey    业务主键（formId:dataId）
     * @param variables 流程变量
     * @return 引擎实例ID（PROC_INST_ID_）
     */
    String startInstance(String procKey, String bizKey, Map<String, Object> variables);

    /**
     * 按租户发起引擎流程实例（P1-T1-4）。
     *
     * <p>共享引擎下同一 procKey 可部署多个租户的定义；必须按 tenantId 解析，
     * 否则会跨租户跑错定义。等价于 Flowable
     * {@code runtimeService.startProcessInstanceByKeyAndTenantId()}。</p>
     */
    String startInstance(String procKey, String bizKey, String tenantId, Map<String, Object> variables);

    /**
     * 按**流程定义ID**发起引擎流程实例（方案 §3 —— 定义级隔离的技术根）。
     *
     * <p>与 {@link #startInstance} 的区别：后者由引擎解析「该 key 的<b>最新部署</b>」，
     * 版本取决于部署时序（任何一次重新部署都会改变"最新"）；本方法精确绑定
     * {@code ACT_RE_PROCDEF.ID_}，与部署时序彻底解耦 ——
     * 这是「绝对不会跑错版本」的根，也是灰度路由与秒级回滚的基础。</p>
     *
     * @param processDefinitionId 流程定义ID（{@code ACT_RE_PROCDEF.ID_}）
     * @param bizKey              业务主键（formId:dataId）
     * @param variables           流程变量
     * @return 引擎实例ID（PROC_INST_ID_）
     */
    String startInstanceById(String processDefinitionId, String bizKey, Map<String, Object> variables);

    /**
     * 按**流程定义ID**启动流程，并把 token 移到<b>指定节点</b>后等待（用于「归档实例复活」）。
     *
     * <p><b>为什么需要这个能力</b>：归档走 {@code deleteProcessInstance} 已把运行态销毁，
     * Flowable 无法 resume 一个已结束的流程实例（{@code ProcessInstanceModification} 只能作用于
     * <b>活</b>运行态），故归档实例回退的唯一可行路径是「新建运行态并把 token 停在目标节点」，
     * 再由业务侧把 {@code wf_instance.engine_inst_id} 重定向到新运行态。</p>
     *
     * <p><b>实现口径（Flowable 无「从任意节点启动」API）</b>：
     * {@code ProcessInstanceBuilder} 只提供 {@code startEventId}（仅能指定开始事件），
     * 故本方法分两步：</p>
     * <ol>
     *   <li>按正常流程发起新实例 → token 落在流程的<b>首个等待节点</b>（通常是「创建」节点）；</li>
     *   <li>用引擎状态变更（{@code moveActivityIdTo}）把 token 移到目标节点。</li>
     * </ol>
     *
     * <p>收益：走的是与「强制收回」完全同源的引擎跳转机制（{@link #moveActivity}），
     * 目标节点上的任务由引擎正常创建（任务监听器照常触发 → 操作者照常解析）。</p>
     *
     * <p><b>边界（务必知悉）</b>：第 2 步是<b>状态变更跳转</b>，不按 BPMN 顺序流转 ——
     * 首个等待节点与目标节点之间的网关条件判定与执行监听器<b>不会执行</b>。</p>
     *
     * @param processDefinitionId 流程定义ID（{@code ACT_RE_PROCDEF.ID_}）
     * @param bizKey              业务主键（沿用原实例 bizKey，使同一请求的审计链连续）
     * @param activityId          目标节点Key（= BPMN 元素 id），流程将在该节点等待
     * @param variables           流程变量（可为 null）
     * @return 新建的引擎实例ID（PROC_INST_ID_）
     */
    String startInstanceAtActivity(String processDefinitionId, String bizKey, String activityId,
                                    Map<String, Object> variables);

    /**
     * 查询指定引擎实例的当前活动任务
     */
    List<TaskVO> currentTasks(String engineInstId);

    /**
     * 按办理人查询引擎任务
     */
    List<TaskVO> queryTasks(String assignee);

    /**
     * 完成引擎任务
     */
    void completeTask(String taskId, Map<String, Object> variables);

    /**
     * 读取引擎流程变量（不存在返回 {@code null}）
     */
    Object getVariable(String engineInstId, String name);

    /**
     * 删除引擎流程变量（忽略不存在的变量，绝不抛异常）
     */
    void removeVariables(String engineInstId, List<String> names);

    /**
     * 写入单个引擎流程变量（迁移构建块：多实例集合变量 {@code wfMiAssignees_<nodeKey>} 等）。
     *
     * <p>下沉迁移方案 §1.1 A 档：会签多实例节点的集合变量须在进入该节点前写入，
     * 引擎据此展开并行/串行循环。engineInstId / name 为空时静默跳过。</p>
     *
     * @param engineInstId 引擎实例ID（PROC_INST_ID_）
     * @param name         变量名
     * @param value        变量值（集合类型如 {@code List<Long>}）
     */
    void setProcessVariable(String engineInstId, String name, Object value);

    /**
     * 引擎原生审批/流转意见（下沉迁移方案 §1.1 A 档 + 既有规范 对比 §4.1）。
     *
     * <p>替代 / 并行补充 {@code wf_approval_log} 的重复存储：Flowable 落 {@code ACT_HI_COMMENT}。
     * 需 history level ≥ activity（本工程已在 FlowableConfig 显式设为 audit）。</p>
     *
     * @param taskId      引擎任务ID（TASK_ID_，可空：开始/系统动作无 task 时传 null）
     * @param procInstId  引擎实例ID（PROC_INST_ID_）
     * @param type        意见类型（建议复用 {@code WfApprovalLog.LOG_*} 常量文本）
     * @param message     意见/说明内容
     */
    void addComment(String taskId, String procInstId, String type, String message);

    /**
     * 引擎原生身份关联（下沉迁移方案 §1.1 A 档 + 既有规范 对比 §4.1）。
     *
     * <p>用于抄送(cc)/传阅(circulate)：复用同一 engineTaskId 添加身份关联，
     * <b>不会产生新的可办任务行</b>（区别于 insertTask）。需 history level ≥ activity。
     * 类型建议自定义为 {@code "cc"} / {@code "circulate"}（Flowable 内置类型含 assignee/candidate/participant 等）。</p>
     *
     * @param taskId             引擎任务ID（TASK_ID_）
     * @param userId             关联用户ID（字符串）
     * @param identityLinkType   身份关联类型（"cc" / "circulate" 等）
     */
    void addUserIdentityLink(String taskId, String userId, String identityLinkType);

    /**
     * 部署 BPMN 2.0 定义到引擎（默认租户；供测试 / 兼容路径使用）。
     *
     * @param procKey  流程定义Key（BPMN process id，作为部署资源名前缀）
     * @param bpmnXml  BPMN 2.0 XML 文本（bpmn-js 画布产出）
     * @return 引擎部署ID
     */
    String deployProcess(String procKey, String bpmnXml);

    /**
     * 部署 BPMN 2.0 定义到引擎，并写入租户（ACT_RE_PROCDEF / ACT_RE_DEPLOYMENT 的 TENANT_ID_）。
     *
     * <p>「以 Flowable 为唯一事实源」改造（P0 前置）：部署必须带租户，否则多租户同 procKey
     * 会在引擎侧串版本。租户取自 {@code wf_process_definition.tenant_id}（定义实体继承 TenantEntity）。</p>
     *
     * @param procKey   流程定义Key（BPMN process id）
     * @param tenantId  租户ID（对应 wf_process_definition.tenant_id；为 null/空时退化为默认租户）
     * @param bpmnXml   BPMN 2.0 XML 文本
     * @return 引擎部署ID
     */
    String deployProcess(String procKey, String tenantId, String bpmnXml);

    /**
     * 部署 BPMN 2.0 定义到引擎（测试专用：关闭 BPMN 语义校验）。
     *
     * <p>草稿流程在画布中保存时可能含未配置完整的元素（如未配时间的定时事件、
     * 未关联 messageRef 的抛出事件、空 executionListener 等），Flowable 默认语义校验会拒绝部署。
     * 测试态仅需「能跑通主干路径」，故关闭 BPMN 语义校验与 XML Schema 校验，
     * 让草稿可被部署；与 {@link #deployProcess}（生产发布，保留完整校验）区分。</p>
     *
     * @param procKey  流程定义Key（BPMN process id）
     * @param bpmnXml  BPMN 2.0 XML 文本
     * @return 引擎部署ID
     */
    String deployProcessForTest(String procKey, String bpmnXml);

    /**
     * 部署 BPMN 2.0 定义到引擎（测试专用 + 带租户，写入 ACT_RE_PROCDEF / ACT_RE_DEPLOYMENT 的 TENANT_ID_）。
     *
     * <p>见 {@link #deployProcess(String, String, String)} 的租户说明：测试部署走
     * {@code procKey + "__test"} 独立 key，同样必须带租户，避免与正式部署在默认租户下混排。</p>
     *
     * @param procKey   流程定义Key（BPMN process id）
     * @param tenantId  租户ID（对应 wf_process_definition.tenant_id）
     * @param bpmnXml   BPMN 2.0 XML 文本
     * @return 引擎部署ID
     */
    String deployProcessForTest(String procKey, String tenantId, String bpmnXml);

    /**
     * 将引擎实例的当前活动节点跳转到指定节点（「节点信息 → 指定流转」的运行期消费）。
     *
     * <p>用于处理人手动指定下一节点：不按 BPMN 默认流向，直接 move 到 {@code toActivityKey}。
     * 若 {@code variables} 非空，先写入流程变量再跳转。</p>
     *
     * @param engineInstId    引擎实例ID（PROC_INST_ID_）
     * @param fromActivityKey 当前活动节点Key（= BPMN 元素 id）
     * @param toActivityKey   目标活动节点Key
     * @param variables       跳转前写入的流程变量（可为 null）
     */
    void moveActivity(String engineInstId, String fromActivityKey, String toActivityKey, Map<String, Object> variables);

    /**
     * 将引擎实例的当前活动节点<b>并行跳转</b>到多个目标节点（「指定流转·多目标」的运行期消费）。
     *
     * <p>单目标退化为 {@link #moveActivity}；多目标用 {@code moveActivityIdToActivityIds}
     * 一次扇出多组 token（每个目标节点一条并行分支）。</p>
     *
     * @param engineInstId    引擎实例ID
     * @param fromActivityKey 当前活动节点Key
     * @param toActivityKeys  目标活动节点Key 列表（≥1）
     * @param variables       跳转前写入的流程变量（可为 null）
     */
    void moveActivityToActivities(String engineInstId, String fromActivityKey,
                                 List<String> toActivityKeys, Map<String, Object> variables);

    /**
     * 查询引擎实例经历过的<b>历史活动实例</b>（节点 + 流转），按开始时间升序。
     *
     * <p>用于「真实引擎假数据测试」的<b>覆盖率采集</b>：把引擎实际经过的节点集合，
     * 与 {@code wf_process_node} / {@code wf_node_link} 全量集合比对，识别死节点与未验证分支。
     * 排他网关走了哪条分支，由下游被激活的节点反推（无需 history=full 记录 sequenceFlow）。</p>
     *
     * @param engineInstId 引擎实例ID
     * @return 历史活动实例列表（含 startEvent / userTask / endEvent / 网关等）
     */
    List<HistoricActivityInstance> historicActivities(String engineInstId);

    /**
     * 查询引擎实例的历史流程实例（含结束状态、开始/结束时间）。
     *
     * @param engineInstId 引擎实例ID
     * @return 历史流程实例（未结束返回 null）
     */
    HistoricProcessInstance historicProcess(String engineInstId);

    /**
     * 查询引擎中该 procKey 的<b>最新版本</b>所属的部署ID（{@code ACT_RE_DEPLOYMENT.ID_}）。
     *
     * <p>用途：「流程定义 deployment_id 落库」之后的<b>精确比对</b>——把引擎 latest 与
     * {@code wf_process_definition.deployment_id} 对比，判断是否被测试部署（或手工部署）
     * 顶替。引擎里没有该 key 的部署时返回 null（未部署 / 已卸载）。</p>
     *
     * @param procKey 流程定义Key（BPMN process id）
     * @return latest 版本的部署ID；无部署返回 null
     */
    String latestDeploymentId(String procKey);

    /**
     * 查询引擎中该 procKey 的<b>最新版本</b>对应的流程定义ID（{@code ACT_RE_PROCDEF.ID_}）。
     *
     * <p>用途：部署后把「激活的那一版定义ID」回写 {@code wf_process_definition.proc_def_id}，
     * 供发起时按 {@link #startInstanceById} 精确启动（方案 §3）；也可用于测试态部署后
     * 取「测试版本的定义ID」，与正式版本物理隔离。</p>
     *
     * @param procKey 流程定义Key（BPMN process id）
     * @return latest 版本的 processDefinitionId；无部署返回 null
     */
    String latestProcDefId(String procKey);

    /**
     * 查询引擎中该 (procKey, tenantId) 的<b>最新版本</b>对应的流程定义ID（ACT_RE_PROCDEF.ID_）。
     *
     * <p>租户感知版：按 KEY_ + TENANT_ID_ 唯一定位「该租户最新版本」，彻底避免多租户同 procKey
     * 跨租户串版本（无租户版的 {@link #latestProcDefId(String)} 仅用于测试 / 兼容）。</p>
     *
     * @param procKey   流程定义Key（BPMN process id）
     * @param tenantId  租户ID；为空时退化为无租户过滤（与 {@link #latestProcDefId(String)} 同义）
     * @return 最新版本的 processDefinitionId；无部署返回 null
     */
    String latestProcDefId(String procKey, String tenantId);

    /**
     * 租户感知：取该 (procKey, tenantId) 的最新版本流程定义元信息（含挂起态 / 版本）。
     *
     * <p>权威源为 ACT_RE_PROCDEF；不存在返回 null（调用方据此抛「引擎中不存在该流程定义」）。
     * 用于「以 Flowable 为唯一事实源」改造：版本与「可否发起」均由引擎裁定，而非 wf_process_definition 快照。</p>
     *
     * @param procKey   流程定义Key（BPMN process id）
     * @param tenantId  租户ID；为空时退化为无租户过滤
     * @return Flowable ProcessDefinition（含 getId / getVersion / isSuspended）；无则返回 null
     */
    ProcessDefinition latestProcessDefinition(String procKey, String tenantId);

    /**
     * 删除引擎部署（级联清理流程定义与历史数据）。
     *
     * <p>用于「真实引擎假数据测试」的<b>测试态清理</b>：测试部署走 {@code test_<procKey>} 独立 key，
     * 跑完即卸载，不污染生产定义。</p>
     *
     * @param deploymentId 部署ID
     */
    void deleteDeployment(String deploymentId);

    /**
     * 挂起（暂停）指定流程定义：挂起后该定义不可再发起新实例（Flowable 直接拒绝）。
     *
     * <p>用于「撤回」动作的可控下线：发布/测试态的流程定义被撤回为草稿时，
     * 把其在引擎中的最新部署挂起，避免「状态已是草稿但引擎还能发起」的撕裂。</p>
     *
     * @param procDefId 引擎流程定义ID（ACT_RE_PROCDEF.ID_）；为空则跳过
     */
    void suspendProcessDefinition(String procDefId);

    /**
     * 删除（终结）指定<b>运行态</b>引擎流程实例。
     *
     * <p>用于「撤销 / 撤回」动作的引擎收尾：业务把 {@code wf_instance} 置终态、
     * 关闭全部待办后，必须把引擎里仍运行着的 {@code ACT_RU_EXECUTION/ACT_RU_TASK}
     * 一并删除，否则会出现「业务已结束、引擎却还挂着运行中任务」的持久漂移。</p>
     *
     * <p>本方法是<b>尽力而为</b>：实例在引擎中已不存在（已结束 / 弱关联实例已清理）时
     * 捕获 {@code FlowableException} 忽略，不让引擎异常把业务事务一起回滚。</p>
     *
     * @param engineInstId 引擎实例ID（PROC_INST_ID_）；为空则跳过
     * @param reason       终结原因（写入 ACT_HI_PROCINST.DELETE_REASON_）
     */
    void deleteProcessInstance(String engineInstId, String reason);

    /**
     * 挂起（暂停）指定<b>运行态</b>引擎流程实例：实例及其任务一并暂停，不能再流转。
     *
     * <p>用于「终止（暂停流程）」动作的引擎收尾，使引擎与 {@code wf_instance.status=已暂停}
     * 按。尽力而为：实例缺失或已挂起时捕获 {@code FlowableException} 忽略。</p>
     *
     * @param engineInstId 引擎实例ID；为空则跳过
     */
    void suspendProcessInstance(String engineInstId);

    /**
     * 激活（恢复）指定引擎流程实例：与 {@link #suspendProcessInstance} 配对，
     * 用于「恢复流程」动作的引擎收尾，使引擎与 {@code wf_instance.status=运行中} 按。
     *
     * @param engineInstId 引擎实例ID；为空则跳过
     */
    void activateProcessInstance(String engineInstId);

    /**
     * 列出引擎中 <b>procKey 匹配给定模式</b> 的所有部署ID（去重）。
     *
     * <p>用途：清理「孤儿测试部署」（方案 §6.4 C9/C10 / S12）。测试部署走
     * {@code procKey__test} 独立 key，正常由 {@link #deleteDeployment} 卸载；但若实例被手工删除、
     * 或清理时卸载失败，这些 {@code __test} 部署会长期留在引擎库中 —— 既白占空间，
     * 又会让巡检 ⑥ 误报「latest 部署被测试顶替」。清理测试数据时用它扫出全部测试部署，
     * 再对照 {@code wf_instance.test_deployment_id} 判定哪些已无人引用（= 孤儿）后卸载。</p>
     *
     * @param keyLike 引擎 key 匹配模式（SQL LIKE 语义，如 {@code %__test}）
     * @return 部署ID列表（去重）；无匹配返回空列表
     */
    List<String> deploymentIdsByKeyLike(String keyLike);

    /**
     * 统计引擎当前待执行作业数（普通作业 + 定时作业）。
     *
     * <p>用于断言一次正常流转后<b>没有残留引擎作业</b>（验证异步/定时未被意外触发）。
     * 定时器边界事件（节点类型 5）等高级场景的覆盖将借助此方法驱动 {@code ManagementService} 执行作业。</p>
     *
     * @return 待执行作业总数
     */
    long pendingJobCount();

    /**
     * S5 前置兜底：列出引擎死信作业（{@code ACT_RU_DEADLETTER_JOB}）摘要。
     *
     * <p>死信非空 = 作业执行失败且重试耗尽 = 台账可能已漏更新，需人工介入（方案C §3.4）。</p>
     *
     * @return 死信作业摘要列表（id / 流程实例ID / 作业类型 / 异常消息），空列表表示无死信
     */
    List<org.springblade.workflow.vo.DeadLetterJobVO> listDeadLetterJobs();

    /**
     * 重投死信作业：把死信迁回可执行作业队列并重置重试次数。
     *
     * @param jobId   死信作业ID
     * @param retries 重投后的重试次数（&gt;=0；通常用 3）
     * @return 重投后可执行作业ID
     */
    String retryDeadLetterJob(String jobId, int retries);

    /**
     * 删除死信作业（确认无需重投、或已人工修复台账后清理）。
     *
     * @param jobId 死信作业ID
     */
    void deleteDeadLetterJob(String jobId);

    /**
     * 引擎流程实例是否「已结束」（只读）。
     *
     * <p>用于归档判定双轨（{@code blade.workflow.compat.archive-signal}）：
     * 与「ACT_RU_TASK 为空」不同，ReceiveTask/Timer 等待态下无 UserTask 但实例仍 active，
     * 此时本方法返回 false，避免被误判归档。</p>
     *
     * @param engineInstId 引擎实例ID
     * @return true=引擎中已无 active 实例（真正结束）；false=实例仍 active 或入参为空
     */
    boolean isProcessInstanceEnded(String engineInstId);

    /**
     * 取引擎实例当前「等待态活动ID」（只读，可能多个取第一个）。
     *
     * <p>当 {@link #currentTasks(String)} 为空但实例仍 active 时（ReceiveTask / 中间捕获事件等），
     * 用本方法定位 token 停留的活动，供归档新轨写回 {@code current_node_key}。</p>
     *
     * @param engineInstId 引擎实例ID
     * @return 等待态活动ID；无活动或入参为空时返回 null
     */
    String activeWaitActivityId(String engineInstId);

    /**
     * 手动驱动指定实例的可执行作业（含 timer 迁移到 executable 后执行）。
     *
     * <p>用于测试/监控场景：引擎带 asyncAfter 的网关在无 UserTask 时把流转挂到作业表，
     * 若不主动执行作业，ACT_RU_TASK 空会被误判为流程结束（跳过后续节点）。</p>
     *
     * @return 实际执行的作业数
     */
    int drivePendingJobs(String engineInstId);

    /**
     * 设置引擎任务的办理人（assignee）。
     *
     * <p>用于退回发起人重提交：引擎 moveActivity 到创建节点时生成的任务 assignee 为空，
     * 前端 /task/todo 按当前用户查不到该任务 → 办理页只读、无法重新提交。
     * 退回链路需把创建节点任务的 assignee 显式设为发起人。</p>
     *
     * @param engineTaskId 引擎任务ID（ACT_RU_TASK.ID_）
     * @param assignee    办理人用户ID
     */
    void setTaskAssignee(String engineTaskId, Long assignee);

    /**
     * 设置引擎任务的到期时间（办理期超时设置 / E9 timeoutSet）。
     *
     * <p>只改当前引擎任务的 DUE_DATE_（ACT_RU_TASK + 业务列），实例级设置覆盖 BPMN
     * 设计期规则但不写回设计期配置；传 null 表示清除超时。</p>
     *
     * @param engineTaskId 引擎任务ID（ACT_RU_TASK.ID_）
     * @param dueTime      到期时间；null=清除
     */
    void setTaskDueDate(String engineTaskId, Date dueTime);

}
