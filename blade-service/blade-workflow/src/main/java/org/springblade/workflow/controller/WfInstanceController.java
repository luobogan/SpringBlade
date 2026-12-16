package org.springblade.workflow.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springblade.core.secure.annotation.PreAuth;
import org.springblade.core.tool.api.R;
import org.springblade.workflow.constant.WorkflowConstant;
import org.springblade.workflow.dto.FormSaveDTO;
import org.springblade.workflow.dto.OpinionPayloadDTO;
import org.springblade.workflow.dto.OpinionQueryDTO;
import org.springblade.workflow.dto.StartProcessDTO;
import org.springblade.workflow.service.IWfInstanceService;
import org.springblade.workflow.vo.ApprovalLogVO;
import org.springblade.workflow.vo.OpinionPageVO;
import org.springblade.workflow.vo.OpinionReplyPageVO;
import org.springblade.workflow.vo.OpinionReplyVO;
import org.springblade.workflow.vo.InstanceFreshVO;
import org.springblade.workflow.vo.InstanceVO;
import org.springblade.workflow.vo.WfNodeOperatorVO;
import org.springblade.workflow.vo.WfProgressView;
import org.springblade.workflow.vo.WfInstanceResourceVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.format.annotation.DateTimeFormat;

import java.util.Date;
import java.util.List;

/**
 * 流程实例控制器
 *
 * <p>路径约定：Controller 使用<b>资源路径</b>，前端经网关以
 * {@code /api/blade-workflow/instance/...} 访问。</p>
 *
 * <p><b>鉴权</b>：发起 / 我的请求 / 详情 / 流转记录 / 节点操作者 / 快照 / 撤回 / 终止
 * 都是<b>全体员工</b>走流程的必经能力，因此类上只要求「已登录」
 * （{@link WorkflowConstant#HAS_AUTH}），不再要求 {@code workflow} 角色。
 * 运行期控制中偏运维的两个动作（恢复 {@code /resume}、作废 {@code /cancel}）
 * 仍保留流程管理员角色门（方法级注解覆盖类级）。</p>
 *
 * <p>「能不能动<b>这一条</b>」由服务层记录级校验兜底（{@code WfInstanceServiceImpl}
 * 的 {@code requireVisible} / {@code canVisible}）：读取限发起人、参与人、管理员；
 * 撤回与终止限发起人或管理员。</p>
 */
@RestController
@RequestMapping("/instance")
@PreAuth(WorkflowConstant.HAS_AUTH)
@RequiredArgsConstructor
@Tag(name = "流程实例", description = "流程发起、实例查询、流转记录与运行期控制")
public class WfInstanceController {

    private final IWfInstanceService instanceService;

    @PostMapping("/start")
    @Operation(summary = "发起流程", description = "formId + dataId + 流程定义；写表单数据快照并生成首个待办")
    public R<String> start(@RequestBody StartProcessDTO dto) {
        // ⚠️ 实例ID以<b>字符串</b>返回：19 位雪花 ID 超出 JS 安全整数（2^53），
        //    以 JSON 数字返回会被前端解析时丢精度（如 ...538 → ...500），
        //    后续拿它查实例就会「流程实例不存在」。跨服务 Feign（IWorkflowClient）同样按 String 收敛。
        return R.data(String.valueOf(instanceService.start(dto)), "发起成功");
    }

    @PostMapping("/save-draft")
    @Operation(summary = "保存草稿", description = "只存不流转：创建/更新草稿实例与发起人待办，返回草稿实例ID（可再次保存复用）")
    public R<String> saveDraft(@RequestBody FormSaveDTO dto) {
        // ⚠️ 同 start：实例ID以字符串返回，避免 19 位雪花 ID 前端丢精度。
        return R.data(String.valueOf(instanceService.saveDraft(dto)), "已保存草稿");
    }

    @DeleteMapping("/{id}/draft")
    @Operation(summary = "删除草稿",
        description = "仅删草稿态实例（status=5）及其合成待办/快照/流转记录与独占业务数据行；"
            + "仅发起人本人或流程管理员可操作，已发起实例不可走此接口")
    public R<Boolean> deleteDraft(@PathVariable("id") Long id) {
        return R.data(instanceService.deleteDraft(id), "已删除草稿");
    }

    @GetMapping("/{id}")
    @Operation(summary = "实例详情", description = "含当前节点与状态")
    public R<InstanceVO> detail(@PathVariable("id") Long id) {
        return R.data(instanceService.detail(id));
    }

    @GetMapping("/mine")
    @Operation(summary = "我的请求",
        description = "我发起的流程实例分页（发起人=当前登录人，可按标题/状态/发起时间范围筛选）；「我的请求」页签数据源")
    public R<IPage<InstanceVO>> mine(
        @Parameter(description = "当前页，从 1 开始") @RequestParam(value = "current", required = false) Long current,
        @Parameter(description = "每页条数，默认 20") @RequestParam(value = "pageSize", required = false) Long pageSize,
        @Parameter(description = "流程标题，模糊匹配") @RequestParam(value = "title", required = false) String title,
        @Parameter(description = "实例状态 0运行中/1通过/2不通过/3撤销/4暂停/5草稿") @RequestParam(value = "status", required = false) Integer status,
        @Parameter(description = "发起时间范围起点 ISO8601") @RequestParam(value = "beginTime", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Date beginTime,
        @Parameter(description = "发起时间范围终点 ISO8601") @RequestParam(value = "endTime", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Date endTime) {
        return R.data(instanceService.mine(current, pageSize, title, status, beginTime, endTime));
    }

    @GetMapping("/picker")
    @Operation(summary = "流程实例选择器",
        description = "表单「相关流程」浏览按钮(30/31/32)的数据源：当前租户下**全部可见实例**分页"
            + "（排除测试实例与草稿，可按标题关键字检索，可排除指定实例避免自关联）。"
            + "与 /mine 同源同构，但**不按发起人收口**——「关联流程」通常要能关联别人发起的单")
    public R<IPage<InstanceVO>> picker(
        @Parameter(description = "当前页，从 1 开始") @RequestParam(value = "current", required = false) Long current,
        @Parameter(description = "每页条数，默认 20") @RequestParam(value = "pageSize", required = false) Long pageSize,
        @Parameter(description = "流程标题关键字，模糊匹配") @RequestParam(value = "keyword", required = false) String keyword,
        @Parameter(description = "排除的实例ID（通常传当前实例ID，避免把自己关联给自己）") @RequestParam(value = "excludeId", required = false) Long excludeId) {
        return R.data(instanceService.picker(current, pageSize, keyword, excludeId));
    }

    @GetMapping("/{id}/resources")
    @Operation(summary = "实例相关资源",
        description = "按请求页「相关资源」页签：**不建关联表**，运行时按「资源类表单字段」"
            + "（相关流程 30/31/32、相关文档 24/26、附件上传 5）从业务数据抽取汇总，只读。"
            + "type=0 全部 1 相关流程 2 相关文档 3 相关附件")
    public R<List<WfInstanceResourceVO>> resources(
        @Parameter(description = "实例ID") @PathVariable("id") Long id,
        @Parameter(description = "资源类型 0全部 1相关流程 2相关文档 3相关附件")
        @RequestParam(value = "type", defaultValue = "0") int type) {
        return R.data(instanceService.resources(id, type));
    }

    @GetMapping("/by-biz")
    @Operation(summary = "按业务数据反查实例")
    public R<InstanceVO> byBiz(
        @Parameter(description = "表单ID") @RequestParam("formId") Long formId,
        @Parameter(description = "业务数据ID") @RequestParam("dataId") Long dataId) {
        return R.data(instanceService.getByBiz(formId, dataId));
    }

    @GetMapping("/{id}/logs")
    @Operation(summary = "流转/审批记录")
    public R<List<ApprovalLogVO>> logs(@PathVariable("id") Long id) {
        return R.data(instanceService.logs(id));
    }

    @GetMapping("/{id}/opinions")
    @Operation(summary = "流转意见高级查询与分页")
    public R<OpinionPageVO> opinions(@PathVariable("id") Long id, OpinionQueryDTO query) {
        return R.data(instanceService.opinionPage(id, query == null ? new OpinionQueryDTO() : query));
    }

    @GetMapping("/opinion/{logUuid}/replies")
    @Operation(summary = "意见回复/交流列表（兼容旧版全量）")
    public R<List<OpinionReplyVO>> opinionReplies(@PathVariable("logUuid") String logUuid) {
        return R.data(instanceService.opinionReplies(logUuid));
    }

    @GetMapping("/opinion/{logUuid}/replies/page")
    @Operation(summary = "意见回复/交流分页（按楼层）")
    public R<OpinionReplyPageVO> opinionRepliesPage(@PathVariable("logUuid") String logUuid,
                                                    @RequestParam(value = "parentReplyId", required = false) Long parentReplyId,
                                                    @RequestParam(value = "current", required = false) Integer current,
                                                    @RequestParam(value = "size", required = false) Integer size) {
        return R.data(instanceService.opinionRepliesPage(logUuid, parentReplyId, current, size));
    }

    @PostMapping("/opinion/{logUuid}/reply")
    @Operation(summary = "新增意见回复/评论/引用")
    public R<OpinionReplyVO> addOpinionReply(@PathVariable("logUuid") String logUuid,
                                             @RequestBody OpinionPayloadDTO dto) {
        return R.data(instanceService.addOpinionReply(logUuid, dto));
    }

    @PostMapping("/opinion/{targetType}/{targetId}/reaction")
    @Operation(summary = "意见赞/收藏/置顶")
    public R<Boolean> opinionReaction(@PathVariable("targetType") String targetType,
                                      @PathVariable("targetId") String targetId,
                                      @RequestParam("kind") String kind,
                                      @RequestParam("on") boolean on) {
        return R.data(instanceService.setOpinionReaction(targetType, targetId, kind, on));
    }

    @GetMapping("/{id}/node-operators")
    @Operation(summary = "节点操作者情况",
        description = "流程图节点悬浮「操作者」面板数据：按节点返回已操作 / 已查看 / 未操作人员ID（姓名由前端人员字典解析）")
    public R<java.util.Map<String, WfNodeOperatorVO>> nodeOperators(@PathVariable("id") Long id) {
        return R.data(instanceService.nodeOperators(id));
    }

    @GetMapping("/{id}/progress")
    @Operation(summary = "流程实例进度图（四色，纯 ACT_HI）",
        description = "只读 ACT_HI 算四个集合（进行中/已完成/已走连线/拒绝点）+ 实例状态 + 实例绑定的 BPMN，"
            + "供前端 BPMN Viewer 直接 addMarker。进行中=蓝、已完成/已走连线=绿、拒绝点=红（仅不通过态）、"
            + "取消/拒绝态 EndEvent 由前端按实例状态纠偏去绿改灰。")
    public R<WfProgressView> progress(@PathVariable("id") Long id) {
        return R.data(instanceService.progress(id));
    }

    @GetMapping("/{id}/snapshot/{nodeKey}")
    @Operation(summary = "表单数据快照")
    public R<String> snapshot(@PathVariable("id") Long id,
                              @PathVariable("nodeKey") String nodeKey) {
        return R.data(instanceService.snapshot(id, nodeKey));
    }

    @GetMapping("/{id}/fresh")
    @Operation(summary = "界面新鲜度复检",
        description = "判定已打开的办理页/发起页是否已过期：流程被退回、节点被他人流转、实例已归档/撤回/删除，"
            + "而界面仍显示原节点时为过期。前端在页面打开、每次保存/提交等写操作前、以及定时与切回标签页时调用；"
            + "stale=true 必须拦截写操作并按 staleReason 提示用户刷新。nodeKey 传界面当前展示的节点，taskId 传界面持有的任务，二者皆可空。")
    public R<InstanceFreshVO> fresh(
        @PathVariable("id") Long id,
        @Parameter(description = "界面当前展示/操作的节点Key") @RequestParam(value = "nodeKey", required = false) String nodeKey,
        @Parameter(description = "界面持有的任务ID") @RequestParam(value = "taskId", required = false) Long taskId) {
        return R.data(instanceService.fresh(id, nodeKey, taskId));
    }

    @PostMapping("/{id}/withdraw")
    @Operation(summary = "撤回")
    public R<Boolean> withdraw(@PathVariable("id") Long id,
                               @RequestParam(value = "opinion", required = false) String opinion) {
        return R.data(instanceService.withdraw(id, opinion), "已撤回");
    }

    @GetMapping("/{id}/withdrawable-node")
    @Operation(summary = "审批人撤回：查询当前用户可撤回的节点",
        description = "返回自己最后办理过、且之后未被他人重操作的节点Key；无可撤回节点返回 null")
    public R<String> withdrawableNode(@PathVariable("id") Long id) {
        return R.data(instanceService.withdrawableNode(id));
    }

    @PostMapping("/{id}/withdraw-by-handler")
    @Operation(summary = "审批人撤回（E9 requestWithdraw）",
        description = "办理人把自己最后办理过的节点拉回重新办；实例保持运行、历史连续")
    public R<String> withdrawByHandler(@PathVariable("id") Long id,
                                       @RequestParam(value = "opinion", required = false) String opinion) {
        return R.data(instanceService.withdrawByHandler(id, opinion), "已撤回至本人办理节点");
    }

    @PostMapping("/{id}/stop")
    @Operation(summary = "终止/暂停",
        description = "「我的请求」的终止按钮：发起人本人或流程管理员可操作，暂停后不再推进")
    public R<Boolean> stop(@PathVariable("id") Long id) {
        return R.data(instanceService.stop(id), "已暂停");
    }

    @PostMapping("/{id}/resume")
    @PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)
    @Operation(summary = "恢复", description = "运行期运维动作：仅流程管理员")
    public R<Boolean> resume(@PathVariable("id") Long id) {
        return R.data(instanceService.resume(id), "已恢复");
    }

    @PostMapping("/{id}/cancel")
    @PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)
    @Operation(summary = "撤销（作废）", description = "运行期运维动作：仅流程管理员")
    public R<Boolean> cancel(@PathVariable("id") Long id,
                             @RequestParam(value = "opinion", required = false) String opinion) {
        return R.data(instanceService.cancel(id, opinion), "已撤销");
    }

}
