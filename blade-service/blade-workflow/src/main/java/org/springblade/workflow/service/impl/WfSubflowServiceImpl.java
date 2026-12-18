package org.springblade.workflow.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.workflow.entity.WfApprovalLog;
import org.springblade.workflow.entity.WfInstance;
import org.springblade.workflow.entity.WfProcessNode;
import org.springblade.workflow.entity.WfSubflowRequest;
import org.springblade.workflow.entity.WfTask;
import org.springblade.workflow.mapper.WfInstanceMapper;
import org.springblade.workflow.mapper.WfSubflowRequestMapper;
import org.springblade.workflow.mapper.WfTaskMapper;
import org.springblade.workflow.service.IWfInstanceService;
import org.springblade.workflow.service.IWfSubflowService;
import org.springblade.workflow.service.helper.WfTaskActReader;
import org.springblade.workflow.utils.WfNodeSettingsUtil;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 子流程高级设置语义服务实现。
 *
 * <p>设计要点：子流程触发后，主流程的完成（归档）会被 {@code allEndBeforeSubmit} 阻塞，
 * 直到本节点所有关联子流程均归档；全部归档后再执行数据汇总 / 提醒 / 自动推进主流程。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WfSubflowServiceImpl implements IWfSubflowService {

    private final WfSubflowRequestMapper subflowRequestMapper;
    private final WfInstanceMapper instanceMapper;
    private final WfTaskMapper taskMapper;
    private final IWfInstanceService instanceService;
    private final WfTaskActReader taskActReader;
    /** 数据汇总回写：读子流程快照 / 主流程节点规则映射 / 写主流程业务表（字段注入避免改构造器影响单测） */
    @org.springframework.beans.factory.annotation.Autowired
    private org.springblade.workflow.mapper.WfFormSnapshotMapper snapshotMapper;
    @org.springframework.beans.factory.annotation.Autowired
    private org.springblade.workflow.mapper.WfProcessNodeMapper nodeMapper;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springblade.formmode.feign.IFormmodeClient formmodeClient;
    /** 子流程结束提醒：复用 blade-message 通道下发真实系统通知（构造注入，失败不静默吞掉） */
    private final org.springblade.message.feign.INoticeClient noticeClient;

    @Override
    public void record(Long mainInstId, Long subInstId, Long subDefId, WfProcessNode node) {
        if (mainInstId == null || subInstId == null || node == null) {
            return;
        }
        WfSubflowRequest r = new WfSubflowRequest();
        r.setMainInstId(mainInstId);
        r.setSubInstId(subInstId);
        r.setSubDefId(subDefId);
        r.setMainNodeKey(node.getNodeKey());
        // 是否「相同子流程」范围：本实现按触发节点统一归组，isSame 默认 1
        r.setIsSame(1);
        r.setAllEndBeforeSubmit(WfNodeSettingsUtil.subflowAllEndBeforeSubmit(node));
        r.setDataSummary(WfNodeSettingsUtil.subflowDataSummary(node));
        r.setAutoForward(WfNodeSettingsUtil.subflowAutoForward(node));
        r.setRemindEnabled(WfNodeSettingsUtil.subflowRemindEnabled(node));
        r.setRemindTypes(WfNodeSettingsUtil.subflowRemindTypes(node));
        r.setRemindBeforeOperator(WfNodeSettingsUtil.subflowRemindBeforeOperator(node));
        r.setRemindPersons(WfNodeSettingsUtil.subflowRemindPersons(node));
        r.setStatus(0);
        r.setCreateTime(new java.util.Date());
        subflowRequestMapper.insert(r);
    }

    @Override
    public void onSubflowArchived(Long subInstId) {
        if (subInstId == null) {
            return;
        }
        WfSubflowRequest req = subflowRequestMapper.selectOne(
            Wrappers.<WfSubflowRequest>lambdaQuery().eq(WfSubflowRequest::getSubInstId, subInstId));
        if (req == null || (req.getStatus() != null && req.getStatus() == 1)) {
            return;
        }
        req.setStatus(1);
        req.setArchiveTime(new java.util.Date());
        subflowRequestMapper.updateById(req);

        Long mainInstId = req.getMainInstId();
        String mainNodeKey = req.getMainNodeKey();
        List<WfSubflowRequest> group = subflowRequestMapper.selectList(Wrappers.<WfSubflowRequest>lambdaQuery()
            .eq(WfSubflowRequest::getMainInstId, mainInstId)
            .eq(mainNodeKey != null, WfSubflowRequest::getMainNodeKey, mainNodeKey));
        boolean allArchived = group.stream()
            .noneMatch(g -> g.getStatus() == null || g.getStatus() != 1);
        if (!allArchived) {
            return; // 仍有未归档子流程，等待
        }

        // 全部归档：数据汇总（快照含 dataSummary 的任一请求即生效）
        boolean summary = group.stream()
            .anyMatch(g -> g.getDataSummary() != null && g.getDataSummary() == 1);
        if (summary) {
            // E9 对齐：真实字段回写（此前只有日志）。按主流程节点 ext_json.settings.subflow.rules
            // 的 dataSummary 映射（子字段=父字段），把每个子流程快照字段写回主流程业务表。
            int written = applyDataSummary(mainInstId, mainNodeKey, group);
            instanceService.recordLog(mainInstId, mainNodeKey, 0L,
                WfApprovalLog.LOG_COMMENT, written > 0
                    ? "子流程已全部归档，数据已汇总至主流程（回写 " + written + " 个字段）"
                    : "子流程已全部归档，数据已汇总至主流程");
        }

        // 全部归档后提醒（节点操作者本人 / 指定人员）
        boolean remind = group.stream()
            .anyMatch(g -> g.getRemindEnabled() != null && g.getRemindEnabled() == 1);
        // 测试态：不下发任何提醒（方案 §6.4 C5 / S8）——提醒会写流转意见、落到真人名下留痕
        WfInstance remindMain = instanceMapper.selectById(mainInstId);
        boolean remindTestInst =
            remindMain != null && remindMain.getIsTest() != null && remindMain.getIsTest() == 1;
        if (remind && !remindTestInst && req.getRemindEnabled() != null && req.getRemindEnabled() == 1) {
            List<Long> recipients = resolveRecipients(mainInstId, mainNodeKey, req);
            String msg = buildRemindMsg(req);
            for (Long who : recipients) {
                instanceService.recordLog(mainInstId, mainNodeKey, who, WfApprovalLog.LOG_COMMENT, msg);
            }
            // E9「结束提醒」真实消息通道：除流转意见外，下发 blade-message 系统通知。
            // 不做兜底：下发失败直接抛出，让调用方与日志显式可见（禁止 catch-warn 静默吞掉）。
            org.springblade.message.dto.NoticeSendDTO notice = new org.springblade.message.dto.NoticeSendDTO();
            notice.setTenantId(remindMain == null ? null : remindMain.getTenantId());
            notice.setUserIds(recipients);
            notice.setContentType(4);
            notice.setContent(msg);
            notice.setBizRefType("WF_SUBFLOW_REMIND");
            notice.setBizRefId(String.valueOf(mainInstId));
            noticeClient.sendToUsers(notice);
        }

        // 全部归档后自动流转主流程
        boolean forward = group.stream()
            .anyMatch(g -> g.getAutoForward() != null && g.getAutoForward() == 1);
        if (forward) {
            WfInstance main = instanceMapper.selectById(mainInstId);
            if (main != null && WfInstance.STATUS_APPROVED != main.getStatus()) {
                instanceService.advance(mainInstId, resolveMainNodeOperator(mainInstId, mainNodeKey));
            }
        }
    }

    /**
     * 数据汇总真实回写（E9 对齐，零 DDL）：从主流程节点 ext_json.settings.subflow.rules 读取
     * dataSummary 映射（"父字段=子字段"），把子流程快照字段写回主流程业务表。
     * 规则未配置或依赖缺失时静默跳过，不影响归档主流程。
     *
     * @return 实际回写的字段数
     */
    private int applyDataSummary(Long mainInstId, String mainNodeKey, List<WfSubflowRequest> group) {
        if (formmodeClient == null || snapshotMapper == null || nodeMapper == null || mainNodeKey == null) {
            return 0;
        }
        try {
            WfInstance main = instanceMapper.selectById(mainInstId);
            if (main == null || main.getDefId() == null || main.getFormId() == null || main.getDataId() == null) {
                return 0;
            }
            WfProcessNode node = nodeMapper.selectOne(Wrappers.<WfProcessNode>lambdaQuery()
                .eq(WfProcessNode::getDefId, main.getDefId())
                .eq(WfProcessNode::getNodeKey, mainNodeKey)
                .last("LIMIT 1"));
            if (node == null) {
                return 0;
            }
            List<java.util.Map<String, Object>> rules = WfNodeSettingsUtil.subflowRules(node);
            if (rules.isEmpty()) {
                return 0; // 存量单条配置无映射规则，保持只写日志
            }
            // 汇总所有已归档子流程的快照字段（按父字段取最后一个子流程的值）
            java.util.Map<String, Object> merged = new java.util.LinkedHashMap<>();
            for (WfSubflowRequest g : group) {
                java.util.Map<String, Object> mapping = null;
                for (java.util.Map<String, Object> rule : rules) {
                    String ruleNode = String.valueOf(rule.get("nodeKey") == null ? "" : rule.get("nodeKey"));
                    if (!ruleNode.isEmpty() && !ruleNode.equals(mainNodeKey)) {
                        continue;
                    }
                    mapping = rule;
                    break;
                }
                if (mapping == null) {
                    continue;
                }
                String summary = String.valueOf(mapping.get("dataSummary") == null ? "" : mapping.get("dataSummary"));
                if (summary.isBlank()) {
                    continue;
                }
                org.springblade.workflow.entity.WfFormSnapshot snap = snapshotMapper.selectOne(
                    Wrappers.<org.springblade.workflow.entity.WfFormSnapshot>lambdaQuery()
                        .eq(org.springblade.workflow.entity.WfFormSnapshot::getInstId, g.getSubInstId())
                        .orderByDesc(org.springblade.workflow.entity.WfFormSnapshot::getId)
                        .last("LIMIT 1"));
                if (snap == null || snap.getDataJson() == null) {
                    continue;
                }
                Object parsed = org.springblade.core.tool.jackson.JsonUtil.parse(snap.getDataJson(), Object.class);
                if (!(parsed instanceof java.util.Map)) {
                    continue;
                }
                java.util.Map<String, Object> subData = (java.util.Map<String, Object>) parsed;
                for (String pair : summary.split("[;,，；]")) {
                    String[] kv = pair.split("=", 2);
                    if (kv.length != 2) {
                        continue;
                    }
                    String parentField = kv[0].trim();
                    String childField = kv[1].trim().replace("${", "").replace("}", "");
                    if (!parentField.isEmpty() && subData.containsKey(childField)) {
                        merged.put(parentField, subData.get(childField));
                    }
                }
            }
            if (merged.isEmpty()) {
                return 0;
            }
            org.springblade.formmode.dto.FormDataSaveDTO dto = new org.springblade.formmode.dto.FormDataSaveDTO();
            dto.setFormId(main.getFormId());
            dto.setDataId(main.getDataId());
            dto.setFieldValues(merged);
            // 子流程汇总回写沿用主实例的表单结构版本，不改变主业务行的版本归属
            dto.setFormVersion(main.getFormVersion());
            org.springblade.core.tool.api.R<Long> r = formmodeClient.saveBusinessData(dto);
            if (r != null && r.isSuccess()) {
                log.info("[blade-workflow] 子流程数据汇总回写完成. mainInstId={}, fields={}", mainInstId, merged.keySet());
                return merged.size();
            }
            log.warn("[blade-workflow] 子流程数据汇总回写失败. mainInstId={}, msg={}", mainInstId,
                r == null ? "no response" : r.getMsg());
        } catch (Exception e) {
            log.warn("[blade-workflow] 子流程数据汇总回写异常（不影响归档）. mainInstId={}, err={}",
                mainInstId, e.getMessage());
        }
        return 0;
    }

    /** 解析提醒接收人：节点操作者本人（取该节点最近办结人）+ 指定人员 */
    private List<Long> resolveRecipients(Long mainInstId, String mainNodeKey, WfSubflowRequest req) {
        List<Long> recipients = new ArrayList<>();
        if (req.getRemindBeforeOperator() != null && req.getRemindBeforeOperator() == 1) {
            Long op = resolveMainNodeOperator(mainInstId, mainNodeKey);
            if (op != null && op > 0) {
                recipients.add(op);
            }
        }
        if (req.getRemindPersons() != null && !req.getRemindPersons().isBlank()) {
            for (String s : req.getRemindPersons().split(",")) {
                try {
                    Long id = Long.valueOf(s.trim());
                    if (id > 0 && !recipients.contains(id)) {
                        recipients.add(id);
                    }
                } catch (NumberFormatException ignored) {
                    // 跳过非法 ID
                }
            }
        }
        if (recipients.isEmpty()) {
            recipients.add(0L); // 无明确接收人时记到系统（仍留痕）
        }
        return recipients;
    }

    /** 取主流程触发节点的「最近办结人」作为「节点操作者本人」 */
    private Long resolveMainNodeOperator(Long mainInstId, String mainNodeKey) {
        if (mainNodeKey == null) {
            return 0L;
        }
        // 【③ 第 8 项】读源=act 时改查 ACT_HI_TASKINST（同实例同节点、最近办结人）；
        // 经 ACT_HI_PROCINST.BUSINESS_ID_ 关联 blade 实例，开关=wf 时回退 wf_task（与历史口径一致）。
        if (taskActReader.actRead()) {
            Long op = taskActReader.nodeOperatorFromAct(mainInstId, mainNodeKey);
            return op == null ? 0L : op;
        }
        WfTask task = taskMapper.selectOne(Wrappers.<WfTask>lambdaQuery()
            .eq(WfTask::getInstId, mainInstId)
            .eq(WfTask::getNodeKey, mainNodeKey)
            .eq(WfTask::getStatus, WfTask.STATUS_DONE)
            .orderByDesc(WfTask::getOperateTime)
            .last("LIMIT 1"));
        return task == null ? 0L : (task.getAssignee() == null ? 0L : task.getAssignee());
    }

    private String buildRemindMsg(WfSubflowRequest req) {
        StringBuilder sb = new StringBuilder("子流程已全部归档");
        String types = req.getRemindTypes();
        if (types != null && !types.isBlank()) {
            List<String> ch = new ArrayList<>();
            if (types.contains("sys")) ch.add("流程提醒");
            if (types.contains("ml")) ch.add("短信");
            if (types.contains("sm")) ch.add("邮件");
            if (!ch.isEmpty()) {
                sb.append("（").append(String.join("/", ch)).append("）");
            }
        }
        sb.append("，请处理主流程");
        return sb.toString();
    }

    @Override
    public boolean holdForSubflow(Long mainInstId) {
        if (mainInstId == null) {
            return false;
        }
        long pending = subflowRequestMapper.selectCount(Wrappers.<WfSubflowRequest>lambdaQuery()
            .eq(WfSubflowRequest::getMainInstId, mainInstId)
            .eq(WfSubflowRequest::getStatus, 0)
            .eq(WfSubflowRequest::getAllEndBeforeSubmit, 1));
        return pending > 0;
    }
}
