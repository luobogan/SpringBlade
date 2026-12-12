package org.springblade.workflow.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.secure.annotation.PreAuth;
import org.springblade.core.secure.utils.SecureUtil;
import org.springblade.core.tool.api.R;
import org.springblade.workflow.constant.WorkflowConstant;
import org.springblade.workflow.dto.BpmnSaveDTO;
import org.springblade.workflow.dto.DefinitionImportDTO;
import org.springblade.workflow.dto.DefinitionSaveDTO;
import org.springblade.workflow.dto.NodeOperatorSaveDTO;
import org.springblade.workflow.entity.WfNodeLink;
import org.springblade.workflow.entity.WfNodeOperator;
import org.springblade.workflow.entity.WfProcessDefinition;
import org.springblade.workflow.entity.WfProcessNode;
import org.springblade.workflow.entity.WfWorkflowType;
import org.springblade.workflow.mapper.WfProcessDefinitionMapper;
import org.springblade.workflow.service.IWfDefinitionPermNormalizeService;
import org.springblade.workflow.service.IWfTimeoutRecalcService;
import org.springblade.workflow.service.IWfDefinitionService;
import org.springblade.workflow.service.IWfDefinitionRedeployService;
import org.springblade.workflow.service.IWfProcessSettingService;
import org.springblade.workflow.setting.WfProcessSettingGroup;
import org.springblade.workflow.utils.WfNoticeContext;
import org.springblade.workflow.vo.BrowserOptionVO;
import org.springblade.workflow.vo.DefinitionKeyTenantVO;
import org.springblade.workflow.vo.PermNormalizeReportVO;
import org.springblade.workflow.vo.RedeployReportVO;
import org.springblade.workflow.vo.FormBindingVO;
import org.springblade.workflow.vo.FormConditionVO;
import org.springblade.workflow.vo.SimulateResultVO;
import org.springblade.workflow.vo.VersionDiffVO;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 流程定义控制器
 *
 * <p>路径约定：Controller 使用<b>资源路径</b>，网关按服务名路由
 * （{@code /blade-workflow/**} + StripPrefix=1），前端经网关以
 * {@code /api/blade-workflow/definition/...} 访问。</p>
 *
 * <p><b>鉴权分两层</b>：</p>
 * <ul>
 *   <li>类级 {@link WorkflowConstant#HAS_ROLE_WORKFLOW}：<b>建模 / 部署 / 版本 / 启停 /
 *       删除 / 节点与出口配置 / 操作者配置 / 模拟测试 / 路径类型新增</b> 等管理动作，
 *       只有流程管理员可调（默认行为，无需逐个标注）。</li>
 *   <li>方法级 {@link WorkflowConstant#HAS_AUTH}：发起页与办理页要用的<b>只读</b>接口
 *       （列表 / 详情 / BPMN / 节点 / 出口 / 浏览框选项）。普通员工没有 {@code workflow}
 *       角色也必须能选流程、看流程图，因此只要求「已登录」。</li>
 * </ul>
 * <p>只读接口放开后「能看到哪些流程」由服务层收口：非管理员只返回<b>已发布</b>
 * （{@code status=1}）的定义，草稿/停用版本不对普通用户暴露；
 * 发起动作本身的记录级校验在实例侧（{@code WfInstanceServiceImpl}）。</p>
 */
@Slf4j
@RestController
@RequestMapping("/definition")
@PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)
@RequiredArgsConstructor
@Tag(name = "流程定义", description = "流程定义、节点、出口、操作者配置与版本管理")
public class WfDefinitionController {

    private final IWfDefinitionService definitionService;
    /** 批量重部署（会签/或签下沉多实例用：MI 仅在部署期注入，需重新部署才生效） */
    private final IWfDefinitionRedeployService redeployService;
    /** 创建节点字段权限归一（去 wf_表 回填把历史只读搬进 BPMN 后的数据修复） */
    private final IWfDefinitionPermNormalizeService permNormalizeService;
    private final IWfTimeoutRecalcService timeoutRecalcService;
    /** 流程级设置（function/remind/annex/opinion/customPage/advanced） */
    private final IWfProcessSettingService processSettingService;
    /** 「以 Flowable 为唯一事实源」改造：defId → (procKey,tenantId) 回填查询 */
    private final WfProcessDefinitionMapper defMapper;

    @GetMapping("/key-tenant/{defId}")
    @Operation(summary = "查询定义引擎身份", description = "给定 wf_process_definition.id，返回其 procKey + tenantId（formmode 跨库回填 workflow_key 用）")
    public R<DefinitionKeyTenantVO> getDefinitionKeyAndTenant(@PathVariable("defId") Long defId) {
        WfProcessDefinition def = defMapper.selectById(defId);
        if (def == null) {
            return R.data(null);
        }
        DefinitionKeyTenantVO vo = new DefinitionKeyTenantVO();
        vo.setProcKey(def.getProcKey());
        vo.setTenantId(def.getTenantId());
        return R.data(vo);
    }

    @PostMapping
    @Operation(summary = "创建流程定义", description = "含节点、出口、操作者")
    public R<String> create(@RequestBody DefinitionSaveDTO dto) {
        Long defId = definitionService.save(dto);
        // 避免 String.valueOf(null) 产出字符串 "null" 被前端当成有效 defId → 跳到 ?defId=null 后 404
        if (defId == null) {
            return R.fail("创建流程定义失败：未取到自增ID");
        }
        return R.data(String.valueOf(defId), "创建成功");
    }

    @PutMapping("/{id}")
    @Operation(summary = "更新流程定义")
    public R<String> update(@PathVariable("id") Long id, @RequestBody DefinitionSaveDTO dto) {
        if (dto.getDefinition() != null) {
            dto.getDefinition().setId(id);
        }
        Long defId = definitionService.save(dto);
        if (defId == null) {
            return R.fail("更新流程定义失败：未取到定义ID");
        }
        return R.data(String.valueOf(defId), "更新成功");
    }

    @PostMapping("/{id}/deploy")
    @Operation(summary = "部署到引擎", description = "将画布 BPMN 部署到 Flowable 并置为已发布")
    public R<Boolean> deploy(@PathVariable("id") Long id) {
        Boolean ok = definitionService.deploy(id);
        // 管理面审计（方案 §8 P3）：部署会改变「引擎最新版本」，必须能回答
        // 「谁在何时部署了哪个定义」—— 这是排查「正式版本被测试/手工部署顶替」的第一手依据
        log.info("[blade-workflow][审计] 部署流程定义. defId={}, 结果={}, operator={}",
            id, ok, SecureUtil.getUserId());
        try {
            // 发布期非阻断配置提示（如出口条件引用的字段未配置/非必填）拼进 msg，前端据此提示管理员
            return R.data(ok, WfNoticeContext.join("部署成功"));
        } finally {
            WfNoticeContext.clear();
        }
    }

    @PostMapping("/admin/redeploy-mi")
    @Operation(summary = "批量重部署（注入多实例）",
        description = "对全部【已发布且有 BPMN】的流程定义逐条重新部署，用于把会签/或签/依次的多实例注入引擎。"
            + "⚠ 多实例只在【部署期】注入，仅改开关不会改写已部署定义，必须重部署；"
            + "在途实例由 Flowable 绑定创建时的流程定义版本，不受影响。")
    public R<RedeployReportVO> redeployForMultiInstance(
        @RequestParam(defaultValue = "true") boolean onlyMissingMi,
        @RequestParam(defaultValue = "false") boolean force) {
        RedeployReportVO report = redeployService.redeployAllForMultiInstance(onlyMissingMi, force);
        // 管理面审计：批量重部署会改变全部定义的「引擎最新版本」，必须留痕
        log.info("[blade-workflow][审计] 批量重部署（注入多实例）. onlyMissingMi={}, force={}, 结果={}, operator={}",
            onlyMissingMi, force, report.getMessage(), SecureUtil.getUserId());
        return R.data(report, "批量重部署已执行");
    }

    @PostMapping("/admin/timeout-recalc")
    @PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW_ONLY)
    @Operation(summary = "超时历史重算（高危运维）",
        description = "改在途实例 ACT_RU_TASK.DUE_DATE_，撞「在途实例钉版本」不变量，须显式授权。"
            + "默认 dry-run 只预览；灰度名单为空直接拒绝；写入前落 before-image 快照可按 batchId 回滚。")
    public R<org.springblade.workflow.vo.TimeoutRecalcReportVO> timeoutRecalc(
        @RequestParam("defId") Long defId) {
        org.springblade.workflow.vo.TimeoutRecalcReportVO report = timeoutRecalcService.recalc(defId);
        return R.data(report, report.getMessage());
    }

    @PostMapping("/admin/timeout-recalc/rollback")
    @PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW_ONLY)
    @Operation(summary = "超时历史重算回滚",
        description = "按 batchId 用 before-image 还原 DUE_DATE_；不撤销已发生的自动通过/通知。")
    public R<org.springblade.workflow.vo.TimeoutRecalcReportVO> timeoutRecalcRollback(
        @RequestParam("batchId") String batchId) {
        org.springblade.workflow.vo.TimeoutRecalcReportVO report = timeoutRecalcService.rollback(batchId);
        return R.data(report, report.getMessage());
    }

    @PostMapping("/admin/normalize-create-node-perm")
    @Operation(summary = "创建节点字段权限归一",
        description = "把创建节点(nodeType=0) BPMN wf:node.fieldPerm/detailPerm 中「只读」条目归一到「可编辑」"
            + "并重新部署（已发布→deploy、测试态→testDeploy、草稿仅清源不部署）。"
            + "用于修复「去 wf_表」回填把历史只读权限搬进 BPMN 后，创建节点被误判为整表只读"
            + "（表单字段不可编辑、浏览/附件弹窗按钮不出现）的问题。defId 为空则处理全部定义。")
    public R<PermNormalizeReportVO> normalizeCreateNodePerm(
        @Parameter(description = "指定流程定义ID；为空则处理全部有 BPMN 的定义")
        @RequestParam(required = false) Long defId) {
        PermNormalizeReportVO report = permNormalizeService.normalizeCreateNodeFieldPerm(defId);
        // 管理面审计：会改写 BPMN 源并重新部署（生成新引擎版本），必须留痕
        log.info("[blade-workflow][审计] 创建节点字段权限归一. defId={}, 结果={}, operator={}",
            defId, report.getMessage(), SecureUtil.getUserId());
        return R.data(report, "创建节点字段权限归一已执行");
    }

    @PutMapping("/{id}/bpmn")
    @Operation(summary = "保存 BPMN（画布产出）", description = "持久化 bpmn-js 画布 XML 并解析节点、出口")
    public R<String> saveBpmn(@PathVariable("id") Long id, @RequestBody BpmnSaveDTO body) {
        return R.data(String.valueOf(definitionService.saveBpmn(id, body.getBpmnXml(), body.getBaseRevision())), "保存成功");
    }

    @PostMapping("/import")
    @Operation(summary = "从 BPMN XML 导入并自动配置流程", description = "新建草稿定义、落库 BPMN，并解析 wf: 扩展自动创建节点操作者/自定义操作/字段权限，返回新定义ID")
    public R<String> importNew(@RequestBody DefinitionImportDTO dto) {
        return R.data(String.valueOf(definitionService.importNewDefinition(dto)), "导入成功");
    }

    @PostMapping("/{id}/import-bpmn")
    @Operation(summary = "向已有流程导入 BPMN 并自动配置", description = "复用 saveBpmn 落节点/出口，并解析 wf: 扩展填充节点操作者/自定义操作/字段权限")
    public R<String> importBpmn(@PathVariable("id") Long id, @RequestBody BpmnSaveDTO body) {
        return R.data(String.valueOf(definitionService.importBpmnXml(id, body.getBpmnXml())), "导入成功");
    }

    @GetMapping("/{id}/bpmn")
    @PreAuth(WorkflowConstant.HAS_AUTH)
    @Operation(summary = "获取 BPMN XML", description = "返回画布已保存的 BPMN 2.0 定义；发起页/办理页「流程图」页签只读使用")
    public R<String> getBpmn(@PathVariable("id") Long id) {
        return R.data(definitionService.getBpmn(id));
    }

    @PostMapping("/{id}/version")
    @Operation(summary = "另存为新版本", description = "完整复制定义/BPMN/节点/出口/权限/操作者为 v+1 草稿，返回新版本 defId")
    public R<String> saveAsNewVersion(@PathVariable("id") Long id) {
        String newDefId = String.valueOf(definitionService.saveAsNewVersion(id));
        log.info("[blade-workflow][审计] 另存为新版本. 源defId={}, 新defId={}, operator={}",
            id, newDefId, SecureUtil.getUserId());
        return R.data(newDefId, "已生成新版本");
    }

    @GetMapping("/{id}/versions")
    @Operation(summary = "版本列表", description = "同一流程（同 procKey 版本组）的全部版本，按版本号升序")
    public R<List<WfProcessDefinition>> versions(@PathVariable("id") Long id) {
        return R.data(definitionService.versions(id));
    }

    @PostMapping("/{id}/version/activate")
    @Operation(summary = "切换当前版本", description = "把该定义所在版本组的当前（激活）版本切为本版本；不部署引擎、不改发布状态")
    public R<Boolean> activateVersion(@PathVariable("id") Long id) {
        Boolean ok = definitionService.activateVersion(id);
        // 版本切换直接决定「之后发起的流程跑哪一版」，是灰度/回滚的关键动作 → 必须留痕
        log.info("[blade-workflow][审计] 切换当前版本. defId={}, 结果={}, operator={}",
            id, ok, SecureUtil.getUserId());
        return R.data(ok, "已切换为当前版本");
    }

    @GetMapping("/{id}/version/diff")
    @Operation(summary = "版本差异对比", description = "当前版本 vs 目标版本（targetId），按节点/出口输出增删改差异")
    public R<VersionDiffVO> versionDiff(@PathVariable("id") Long id,
                                        @Parameter(description = "被对比版本defId") @RequestParam("targetId") Long targetId) {
        return R.data(definitionService.diff(id, targetId));
    }

    @GetMapping("/{id}")
    @PreAuth(WorkflowConstant.HAS_AUTH)
    @Operation(summary = "定义详情", description = "发起页据此校验「已发布 + 当前激活版本」；只读，登录即可")
    public R<WfProcessDefinition> detail(@PathVariable("id") Long id) {
        WfProcessDefinition def = definitionService.detail(id);
        if (def == null) {
            return R.data(null);
        }
        // P1-T1-3: 按 ID 查询校验租户归属，防止跨租户越权读取定义（含 BPMN XML）
        try {
            org.springblade.common.tenant.TenantOwnershipUtil.verify(def.getTenantId(), "wf:definition:detail");
        } catch (org.springblade.common.tenant.TenantOwnershipUtil.TenantAccessDeniedException e) {
            return R.fail(403, e.getMessage());
        }
        return R.data(def);
    }

    @GetMapping("/list")
    @PreAuth(WorkflowConstant.HAS_AUTH)
    @Operation(summary = "按表单查定义列表",
        description = "发起页「可发起流程」卡片列表数据源：非流程管理员只返回已发布(status=1)的定义")
    public R<List<WfProcessDefinition>> list(
        @Parameter(description = "表单ID") @RequestParam(value = "formId", required = false) Long formId) {
        return R.data(definitionService.listByForm(formId));
    }

    @GetMapping("/form-binding/{formId}")
    @Operation(summary = "查询表单绑定情况", description = "返回绑定该表单的流程定义与流程实例数量；供表单删除前校验")
    public R<FormBindingVO> formBinding(@PathVariable("formId") Long formId) {
        return R.data(definitionService.formBinding(formId));
    }

    @PostMapping("/{id}/deploy-test")
    @Operation(summary = "测试发布", description = "部署到测试引擎并置为测试态（status=3）")
    public R<Boolean> deployTest(@PathVariable("id") Long id) {
        Boolean ok = definitionService.testDeploy(id);
        log.info("[blade-workflow][审计] 测试发布流程定义. defId={}, 结果={}, operator={}",
            id, ok, SecureUtil.getUserId());
        return R.data(ok, "已设为测试态");
    }

    @PostMapping("/{id}/withdraw")
    @Operation(summary = "撤回", description = "已发布/测试 → 草稿，并挂起引擎部署")
    public R<Boolean> withdraw(@PathVariable("id") Long id) {
        Boolean ok = definitionService.withdraw(id);
        log.info("[blade-workflow][审计] 撤回流程定义. defId={}, 结果={}, operator={}",
            id, ok, SecureUtil.getUserId());
        return R.data(ok, "已撤回为草稿");
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除流程定义", description = "级联清理节点、出口、操作者、权限与布局，再删除定义本身")
    public R<Boolean> remove(@PathVariable("id") Long id) {
        Boolean ok = definitionService.removeDefinition(id);
        log.info("[blade-workflow][审计] 删除流程定义. defId={}, 结果={}, operator={}",
            id, ok, SecureUtil.getUserId());
        return R.data(ok, "已删除");
    }

    @GetMapping("/{id}/nodes")
    @PreAuth(WorkflowConstant.HAS_AUTH)
    @Operation(summary = "节点列表", description = "发起页据 nodeType=0 定位开始节点；只读，登录即可。"
        + "开关 blade.workflow.definition-from-bpmn.enabled 开启时读 BPMN wf:node 扩展（草稿/未部署自动回退 wf_process_node）")
    public R<List<WfProcessNode>> nodes(
        @PathVariable("id") Long id,
        @RequestParam(value = "design", required = false, defaultValue = "false") boolean design) {
        // 设计器专用：保存只写草稿 bpmn_xml，必须读草稿，否则配置面板/角标会回退到旧部署的数字。
        return R.data(design ? definitionService.loadDraftNodes(id) : definitionService.loadNodes(id));
    }

    @GetMapping("/{id}/node-audit")
    @PreAuth(WorkflowConstant.HAS_AUTH)
    @Operation(summary = "节点配置变更日志", description = "按 defId 与可选 nodeKey 查询节点新增/改名/改类型/删除/配置变化留痕")
    public R<List<org.springblade.workflow.entity.WfNodeConfigAudit>> nodeAudit(
        @PathVariable("id") Long id,
        @RequestParam(value = "nodeKey", required = false) String nodeKey) {
        return R.data(definitionService.nodeAuditLog(id, nodeKey));
    }

    @GetMapping("/{id}/node-recycle")
    @PreAuth(WorkflowConstant.HAS_AUTH)
    @Operation(summary = "节点回收站列表", description = "列出被删除节点的配置快照（表未建时返回空列表）")
    public R<List<org.springblade.workflow.entity.WfNodeRecycle>> nodeRecycleList(@PathVariable("id") Long id) {
        return R.data(definitionService.nodeRecycleList(id));
    }

    @DeleteMapping("/{id}/node-recycle/{recycleId}")
    @PreAuth(WorkflowConstant.HAS_AUTH)
    @Operation(summary = "彻底清除回收站快照", description = "不可恢复；恢复动作由前端重建画布节点后保存 BPMN 完成")
    public R<Boolean> nodeRecyclePurge(@PathVariable("id") Long id, @PathVariable("recycleId") Long recycleId) {
        return R.data(definitionService.nodeRecyclePurge(recycleId));
    }

    @GetMapping("/{id}/links")
    @PreAuth(WorkflowConstant.HAS_AUTH)
    @Operation(summary = "出口列表", description = "流程图连线与条件展示；只读，登录即可。"
        + "开关 blade.workflow.definition-from-bpmn.enabled 开启时读 BPMN wf:link + wf:foldedLink（草稿/未部署自动回退 wf_node_link）")
    public R<List<WfNodeLink>> links(@PathVariable("id") Long id) {
        return R.data(definitionService.loadLinks(id));
    }

    @PostMapping("/{id}/simulate")
    @Operation(summary = "流程模拟运行", description = "带模拟表单数据走查节点/网关条件，逐节点校验并回写测试状态（设计期校验）")
    public R<SimulateResultVO> simulate(@PathVariable("id") Long id,
                                       @RequestBody(required = false) Map<String, Object> formData) {
        return R.data(definitionService.simulate(id, formData), "模拟完成");
    }

    @Deprecated
    @PostMapping("/{id}/node/{nodeKey}/test-status")
    @Operation(summary = "保存节点测试状态（已废弃）", description = "0未测试 1通过 2未通过。已废弃：节点测试状态随画布整体保存写入 BPMN wf:node@testStatus，改用 PUT /definition/{id}/bpmn（saveBpmn）。")
    public R<Boolean> saveNodeTestStatus(@PathVariable("id") Long id,
                                        @PathVariable("nodeKey") String nodeKey,
                                        @RequestParam("status") int status) {
        definitionService.saveNodeTestStatus(id, nodeKey, status);
        return R.data(true, "已保存");
    }

    @Deprecated
    @PutMapping("/{id}/node/{nodeKey}")
    @Operation(summary = "更新节点基础属性（已废弃）", description = "已废弃：节点属性已下沉 BPMN wf:node 扩展，改用 PUT /definition/{id}/bpmn（saveBpmn）画布整体保存。")
    public R<WfProcessNode> updateNode(@PathVariable("id") Long id,
                                       @PathVariable("nodeKey") String nodeKey,
                                       @RequestBody WfProcessNode node) {
        return R.data(definitionService.updateNode(id, nodeKey, node), "保存成功");
    }

    @GetMapping("/{id}/node/{nodeKey}/operator")
    @Operation(summary = "读取节点操作者")
    public R<List<WfNodeOperator>> nodeOperators(@PathVariable("id") Long id,
                                                 @PathVariable("nodeKey") String nodeKey) {
        return R.data(definitionService.nodeOperators(id, nodeKey));
    }

    @Deprecated
    @PostMapping("/{id}/link")
    @Operation(summary = "新增出口（已废弃）", description = "已废弃：出口已下沉 BPMN wf:link，新增出口改画布连线后用 PUT /definition/{id}/bpmn（saveBpmn）整体保存。")
    public R<WfNodeLink> createLink(@PathVariable("id") Long id, @RequestBody WfNodeLink link) {
        link.setId(null);
        return R.data(definitionService.saveLink(id, link), "保存成功");
    }

    @Deprecated
    @PutMapping("/{id}/link/{linkId}")
    @Operation(summary = "更新出口（已废弃）", description = "已废弃：出口属性已下沉 BPMN wf:link，改用 PUT /definition/{id}/bpmn（saveBpmn）画布整体保存。")
    public R<WfNodeLink> updateLink(@PathVariable("id") Long id,
                                    @PathVariable("linkId") Long linkId,
                                    @RequestBody WfNodeLink link) {
        link.setId(linkId);
        return R.data(definitionService.saveLink(id, link), "保存成功");
    }

    @Deprecated
    @DeleteMapping("/{id}/link/{linkId}")
    @Operation(summary = "删除出口（已废弃）", description = "已废弃：删除出口改删画布连线后用 PUT /definition/{id}/bpmn（saveBpmn）整体保存。")
    public R<Boolean> deleteLink(@PathVariable("id") Long id, @PathVariable("linkId") Long linkId) {
        return R.data(definitionService.deleteLink(id, linkId), "删除成功");
    }

    @Deprecated
    @DeleteMapping("/{id}/node/{nodeKey}")
    @Operation(summary = "移除节点（已废弃）", description = "级联清理该节点的操作者/字段权限/明细权限/出口连线/布局。已废弃：删除节点改删画布形状后用 PUT /definition/{id}/bpmn（saveBpmn）整体保存。")
    public R<Boolean> deleteNode(@PathVariable("id") Long id,
                                 @PathVariable("nodeKey") String nodeKey) {
        return R.data(definitionService.deleteNode(id, nodeKey), "移除成功");
    }

    @Deprecated
    @PutMapping("/{id}/node/{nodeKey}/operator")
    @Operation(summary = "配置节点操作者（已废弃）", description = "整体覆盖保存；请求体为 { operators: [...] }。已废弃：操作者已下沉 BPMN wf:operator，改用 PUT /definition/{id}/bpmn（saveBpmn）画布整体保存。")
    public R<Boolean> configOperator(@PathVariable("id") Long id,
                                     @PathVariable("nodeKey") String nodeKey,
                                     @RequestBody NodeOperatorSaveDTO body) {
        return R.data(definitionService.configOperator(id, nodeKey, body.getOperators()), "保存成功");
    }

    @Deprecated
    @PostMapping("/{id}/node/{nodeKey}/operator/sync")
    @Operation(summary = "同步操作者到其它节点（已废弃）", description = "把本节点操作者整体覆盖写入目标节点集合。已废弃：操作者已下沉 BPMN wf:operator，同步改在画布上多节点配置后用 PUT /definition/{id}/bpmn（saveBpmn）整体保存。")
    public R<Boolean> syncOperator(@PathVariable("id") Long id,
                                   @PathVariable("nodeKey") String nodeKey,
                                   @RequestBody List<String> targetNodeKeys) {
        return R.data(definitionService.syncOperatorToNodes(id, nodeKey, targetNodeKeys), "同步成功");
    }

    @GetMapping("/form-condition")
    @Operation(summary = "获取定义表单字段描述", description = "condition 驱动：前端据此动态渲染新增/编辑表单")
    public R<FormConditionVO> formCondition(
        @Parameter(description = "场景：add=新建 edit=编辑") @RequestParam(value = "method", defaultValue = "add") String method,
        @Parameter(description = "编辑时的定义ID") @RequestParam(value = "id", required = false) Long id) {
        return R.data(definitionService.getFormCondition(method, id));
    }

    @GetMapping("/{id}/settings/{group}")
    @PreAuth(WorkflowConstant.HAS_AUTH)
    @Operation(summary = "读取流程级设置", description = "group=function/remind/annex/opinion/customPage/advanced；原始JSON键值回显，未知键保留。发起页/办理页只读展示需要，普通已登录用户可读；保存仍受类级 workflow 角色保护")
    public R<Map<String, Object>> getProcessSettings(
        @PathVariable("id") Long id,
        @PathVariable("group") String groupKey) {
        WfProcessSettingGroup group = WfProcessSettingGroup.of(groupKey);
        if (group == null) {
            return R.fail("未知的流程设置分组");
        }
        return R.data(processSettingService.getGroup(id, group));
    }

    @PutMapping("/{id}/settings/{group}")
    @Operation(summary = "保存流程级设置", description = "只更新该分组对应列，不影响节点/出口/其它设置组")
    public R<Boolean> saveProcessSettings(
        @PathVariable("id") Long id,
        @PathVariable("group") String groupKey,
        @RequestBody Map<String, Object> values) {
        WfProcessSettingGroup group = WfProcessSettingGroup.of(groupKey);
        if (group == null) {
            return R.fail("未知的流程设置分组");
        }
        return R.data(processSettingService.saveGroup(id, group, values), "保存成功");
    }

    @GetMapping("/browser/{type}")
    @PreAuth(WorkflowConstant.HAS_AUTH)
    @Operation(summary = "浏览框选项列表", description = "按类型返回可选列表并支持关键字搜索（按BrowserBean，如 wftype=路径类型）；发起页按「路径类型」分组展示，登录即可")
    public R<List<BrowserOptionVO>> browserOptions(
        @Parameter(description = "浏览框类型，如 wftype") @PathVariable("type") String type,
        @Parameter(description = "搜索关键字") @RequestParam(value = "keyword", required = false) String keyword) {
        return R.data(definitionService.listBrowserOptions(type, keyword));
    }

    @GetMapping("/browser/{type}/{id}")
    @PreAuth(WorkflowConstant.HAS_AUTH)
    @Operation(summary = "浏览框选项详情", description = "回显已选值的标签（编辑与运行时展示都要用），登录即可")
    public R<BrowserOptionVO> browserOption(
        @Parameter(description = "浏览框类型") @PathVariable("type") String type,
        @Parameter(description = "已选值（主键）") @PathVariable("id") Long id) {
        return R.data(definitionService.getBrowserOption(type, id));
    }

    @PostMapping("/browser/wftype")
    @Operation(summary = "新增路径类型", description = "浏览框 wftype 的「+」新增，回写新选项（BrowserOptionVO）供前端直接选中")
    public R<BrowserOptionVO> addWorkflowType(@RequestBody WfWorkflowType type) {
        return R.data(definitionService.saveBrowserOption("wftype", type), "添加成功");
    }

}
