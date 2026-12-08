package org.springblade.workflow.service;

import org.springblade.workflow.dto.DefinitionImportDTO;
import org.springblade.workflow.dto.DefinitionSaveDTO;
import org.springblade.workflow.entity.WfNodeLink;
import org.springblade.workflow.entity.WfNodeOperator;
import org.springblade.workflow.entity.WfProcessDefinition;
import org.springblade.workflow.entity.WfProcessNode;
import org.springblade.workflow.entity.WfWorkflowType;
import org.springblade.workflow.vo.BrowserOptionVO;
import org.springblade.workflow.vo.FormBindingVO;
import org.springblade.workflow.vo.FormConditionVO;
import org.springblade.workflow.vo.InstanceVO;
import org.springblade.workflow.vo.SimulateResultVO;
import org.springblade.workflow.vo.VersionDiffVO;

import java.util.List;

/**
 * 流程定义语义服务
 *
 * <p>承载流程定义、节点、出口、操作者的配置与版本管理。</p>
 */
public interface IWfDefinitionService {

    /**
     * 保存定义（含节点 / 出口 / 操作者）
     */
    Long save(DefinitionSaveDTO dto);

    /**
     * 定义详情
     */
    WfProcessDefinition detail(Long id);

    /**
     * 按表单查定义列表
     */
    List<WfProcessDefinition> listByForm(Long formId);

    /**
     * 查询表单被流程绑定的情况（流程定义 + 流程实例）。
     *
     * <p>供 blade-formmode 删除表单前校验：已被流程设计绑定的表单不允许删除，
     * 否则流程画布渲染时取不到表单布局/字段。</p>
     *
     * @param formId 表单ID（workflow_bill.id）
     * @return 绑定情况（不含校验失败语义，异常由调用方兜底）
     */
    FormBindingVO formBinding(Long formId);

    /**
     * 节点列表
     */
    List<WfProcessNode> nodes(Long defId);

    /**
     * 节点配置变更审计日志（表 wf_node_config_audit 未建时返回空列表，不影响主流程）
     */
    List<org.springblade.workflow.entity.WfNodeConfigAudit> nodeAuditLog(Long defId, String nodeKey);

    /**
     * 节点回收站列表（表未建时返回空列表）
     */
    List<org.springblade.workflow.entity.WfNodeRecycle> nodeRecycleList(Long defId);

    /**
     * 从回收站彻底清除某条快照
     */
    boolean nodeRecyclePurge(Long id);

    /**
     * 节点列表（读源收口）：开关 {@code blade.workflow.definition-from-bpmn.enabled} 开启时
     * 优先读 BPMN {@code wf:node} 扩展（锚定 def 自己的部署 procDefId），
     * 草稿/未部署或读取异常时回退 {@link #nodes}（wf_process_node）。
     * 仅供只读接口使用；内部写路径（deploy/saveBpmn/另存版本/simulate/diff）固定走 {@link #nodes}。
     */
    List<WfProcessNode> loadNodes(Long defId);

    /**
     * 设计态节点列表：只读草稿 BPMN（不锚定已部署 procDefId）。
     *
     * <p>设计器保存只写草稿 bpmn_xml；若仍按 procDefId 读已部署模型，
     * 右侧配置面板与画布角标会回退到旧数字。设计态专用，运行期勿调用。</p>
     */
    List<WfProcessNode> loadDraftNodes(Long defId);

    /**
     * 配置节点操作者（整体覆盖）
     */
    boolean configOperator(Long defId, String nodeKey, List<WfNodeOperator> operators);

    /**
     * 把某节点的操作者配置同步到其它节点（整体覆盖写目标节点）
     */
    boolean syncOperatorToNodes(Long defId, String fromNodeKey, List<String> targetNodeKeys);

    /**
     * 部署到引擎（置为已发布）
     */
    boolean deploy(Long defId);

    /**
     * 测试专用部署：把草稿流程的 BPMN 部署到 Flowable，<b>但不改 status、不激活版本</b>。
     *
     * <p>用于「流程测试」真实发起：草稿未发布不可走正式 deploy，这里单独部署一份临时流程定义，
     * 返回 deploymentId 供测试清理时级联卸载（cascade 清掉 ACT_* 数据）。</p>
     *
     * @param defId 流程定义ID（草稿/任何状态均可）
     * @return Flowable deploymentId
     */
    String deployForTest(Long defId);

    /**
     * 测试态发布：部署到测试引擎（独立 {@code __test} key）并置 status=3（测试）。
     *
     * <p>与 {@link #deploy} 的区别：不改正式部署、不激活版本、不影响生产发起；
     * 仅让该定义进入「测试态」——已部署测试引擎、可发起测试单，但不可正式发起。</p>
     *
     * @param defId 流程定义ID
     * @return 是否成功
     */
    boolean testDeploy(Long defId);

    /**
     * 保存 BPMN 2.0 定义（bpmn-js 画布产出）
     *
     * <p>持久化 XML，并解析其中的 userTask 重建流程节点，以 BPMN process id 校正 procKey。</p>
     *
     * @param defId        流程定义ID
     * @param bpmnXml      BPMN XML（base64 或原文）
     * @param baseRevision 草稿修订号基线（D15/R11 乐观锁）：与当前 draftRevision 比对，
     *                     不一致抛 {@code ServiceException} 提示刷新；NULL = 不校验（兼容旧调用）
     * @return defId
     */
    Long saveBpmn(Long defId, String bpmnXml, Long baseRevision);

    /**
     * 获取已保存的 BPMN 2.0 定义 XML
     */
    String getBpmn(Long defId);

    /**
     * 从 BPMN 2.0 XML 导入并自动配置节点操作者 / 自定义操作 / 字段权限。
     *
     * <p>先复用 {@link #saveBpmn} 落库 BPMN 并按节点/出口 upsert，再从 XML 中解析
     * {@code wf:} 扩展（写在 {@code extensionElements} 内）自动写入三张表：
     * {@code wf_node_operator}、{@code wf_custom_operation}(含 action/right)、
     * {@code wf_node_field_perm}。</p>
     *
     * @param defId   目标流程定义ID（草稿）
     * @param bpmnXml 含 wf: 扩展的 BPMN XML（base64 或原文均可）
     * @return 流程定义ID
     */
    Long importBpmnXml(Long defId, String bpmnXml);

    /**
     * 新建草稿定义并从 BPMN XML 导入（含 wf: 扩展自动配置）。
     *
     * <p>用于「一次性把一份导出的流程文件灌入系统」：先建版本=1 的草稿定义，
     * 再调用 {@link #importBpmnXml} 落节点/出口并填充操作者/操作菜单/字段权限。</p>
     *
     * @param dto 名称/表单/类型 + 含 wf: 扩展的 BPMN XML
     * @return 新流程定义ID
     */
    Long importNewDefinition(DefinitionImportDTO dto);

    /**
     * 另存为新版本
     */
    Long saveAsNewVersion(Long defId);

    /**
     * 版本列表（同一流程的全部版本，按版本号升序）。
     *
     * <p>版本组定位：取该定义的版本组锚点（active_version_id，NULL 视为自身），
     * 返回 {@code active_version_id = 锚点 OR id = 锚点} 的全部版本，
     * 与 既有规范 WorkflowVersion.getAllVersionList 的组查询语义一致。</p>
     */
    List<WfProcessDefinition> versions(Long defId);

    /**
     * 版本差异对比（当前版本 vs 目标版本）。
     *
     * <p>按 nodeKey / fromNodeKey-toNodeKey 双向对照节点与出口，
     * 输出新增/删除/变更三类差异。</p>
     *
     * @param defId    当前版本 defId
     * @param targetId 被对比版本 defId
     */
    VersionDiffVO diff(Long defId, Long targetId);

    /**
     * 切换当前（激活）版本：把该定义所在版本组的版本组锚点统一指向本版本，
     * 即“选哪个版本就激活哪个版本”。
     * 与 {@link #deploy} 的区别：本方法<b>不部署 Flowable、不改变 status</b>，
     * 仅切换版本组内生效的版本指针，用于设计器里的版本切换/回退查看。
     *
     * @param defId 目标版本 defId
     * @return 是否成功
     */
    boolean activateVersion(Long defId);

    /**
     * 撤回：已发布（status=1）/ 测试（status=3）→ 草稿（status=0），并挂起对应引擎部署，
     * 实现可控下线。正式态挂起正式 procDefId；测试态挂起 {@code __test} 最新 procDefId。
     *
     * @param defId 流程定义ID
     * @return 是否成功
     */
    boolean withdraw(Long defId);

    /**
     * 删除流程定义（级联清理节点 / 出口 / 操作者 / 权限 / 布局）
     */
    boolean removeDefinition(Long id);

    /**
     * 实例详情（供控制器复用）
     */
    InstanceVO instanceDetail(Long id);

    /**
     * 出口列表
     */
    List<WfNodeLink> links(Long defId);

    /**
     * 出口列表（读源收口）：开关开启时优先读 BPMN（{@code wf:link} + {@code wf:foldedLink} 折叠连线），
     * 草稿/未部署或读取异常时回退 {@link #links}（wf_node_link）。仅供只读接口使用。
     */
    List<WfNodeLink> loadLinks(Long defId);

    /**
     * 更新节点基础属性（按 nodeKey），保留操作者与字段权限
     */
    WfProcessNode updateNode(Long defId, String nodeKey, WfProcessNode node);

    /**
     * 读取节点操作者
     */
    List<WfNodeOperator> nodeOperators(Long defId, String nodeKey);

    /**
     * 新增 / 更新出口（id 为空则新增）
     */
    WfNodeLink saveLink(Long defId, WfNodeLink link);

    /**
     * 删除出口
     */
    boolean deleteLink(Long defId, Long linkId);

    /**
     * 移除节点并级联清理其全部关联数据（操作者 / 字段权限 / 明细权限 / 出口连线 / 节点布局）。
     * 避免残留无用或孤立数据。
     *
     * @param defId   流程定义ID
     * @param nodeKey 节点Key
     */
    boolean deleteNode(Long defId, String nodeKey);

    /**
     * 获取定义表单的字段描述（condition 驱动）
     *
     * @param method add=新建 edit=编辑
     * @param id     编辑时的定义ID（add 可为空）
     */
    FormConditionVO getFormCondition(String method, Long id);

    /**
     * 浏览框选项列表（按BrowserBean）。
     *
     * <p>按浏览框类型（如 wftype）查询可选列表，支持关键字搜索。</p>
     *
     * @param type    浏览框类型，如 wftype
     * @param keyword 搜索关键字（可空）
     */
    List<BrowserOptionVO> listBrowserOptions(String type, String keyword);

    /**
     * 浏览框单个选项详情（编辑回显已选值标签）。
     *
     * @param type 浏览框类型
     * @param id   已选值（主键）
     */
    BrowserOptionVO getBrowserOption(String type, Long id);

    /**
     * 新增浏览框选项（按浏览框「+」新增，如 wftype 路径类型）。
     *
     * <p>插入对应数据源表并返回新选项（含自增主键），供前端直接回写并选中。</p>
     *
     * @param type 浏览框类型，如 wftype
     * @param data 待保存的数据（如 WfWorkflowType）
     */
    BrowserOptionVO saveBrowserOption(String type, WfWorkflowType data);

    /**
     * 流程模拟运行：带模拟表单数据，从开始节点走查节点 / 网关条件，逐节点校验并回写测试状态。
     *
     * @param defId    流程定义ID
     * @param formData 模拟表单数据（字段名 → 值），用于求条件表达式
     * @return 走查路径 + 逐节点校验结果 + 是否全部通过
     */
    SimulateResultVO simulate(Long defId, java.util.Map<String, Object> formData);

    /**
     * 持久化单个节点的模拟测试状态（0未测试 1通过 2未通过）。
     *
     * @param defId    流程定义ID
     * @param nodeKey  节点Key
     * @param status   测试状态
     */
    void saveNodeTestStatus(Long defId, String nodeKey, int status);

}
