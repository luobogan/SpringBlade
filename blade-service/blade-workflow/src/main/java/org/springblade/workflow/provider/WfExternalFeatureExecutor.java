package org.springblade.workflow.provider;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.workflow.entity.WfInstance;
import org.springblade.workflow.entity.WfProcessNode;
import org.springblade.workflow.setting.WfProcessFeatureGate;
import org.springblade.workflow.setting.WfProcessSettingGroup;
import org.springblade.workflow.setting.WfProcessSettingResolver;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

/** 流程级外部能力统一执行入口：邮件审批 / SAP / 文档赋权。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WfExternalFeatureExecutor {

    private final WfProcessSettingResolver resolver;
    private final WfProcessFeatureGate gate;
    private final WfEmailApprovalProvider emailApprovalProvider;
    private final WfSapDataProvider sapDataProvider;
    private final WfDocRightProvider docRightProvider;

    public void executeAfterSubmit(WfInstance instance, WfProcessNode node, boolean testInst) {
        if (instance == null || testInst) {
            return;
        }
        Map<String, Object> f = resolver.resolveGroup(instance.getDefId(), WfProcessSettingGroup.FUNCTION);
        emailApproval(instance, node, f);
        sap(instance, f);
        docRight(instance, f);
    }

    private void emailApproval(WfInstance instance, WfProcessNode node, Map<String, Object> f) {
        if (!gate.enabled(f, "isEMailApprove", false)) {
            return;
        }
        String nodeScope = String.valueOf(f.getOrDefault("emailNodeScope", "0"));
        if ("1".equals(nodeScope) && node != null) {
            String setting = String.valueOf(f.getOrDefault("emailNodeSetting", ""));
            java.util.Set<String> keys = Arrays.stream(setting.split("[,，]"))
                .map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toSet());
            if (!keys.isEmpty() && !keys.contains(node.getNodeKey())) {
                return;
            }
        }
        try {
            emailApprovalProvider.submitForApproval(instance, node, f);
        } catch (Exception e) {
            log.warn("[blade-workflow] 邮件审批提交失败（忽略）. instId={}, {}", instance.getId(), e.getMessage());
        }
    }

    private void sap(WfInstance instance, Map<String, Object> f) {
        String source = f.get("sapSource") == null ? "" : String.valueOf(f.get("sapSource")).trim();
        if (source.isEmpty()) {
            return;
        }
        try {
            sapDataProvider.sync(instance, f);
        } catch (Exception e) {
            log.warn("[blade-workflow] SAP 同步失败（忽略）. instId={}, {}", instance.getId(), e.getMessage());
        }
    }

    private void docRight(WfInstance instance, Map<String, Object> f) {
        boolean byOperator = gate.enabled(f, "docRightByOperator", false);
        boolean byHrm = gate.enabled(f, "docRightByHrmResource", false);
        if (!byOperator && !byHrm) {
            return;
        }
        try {
            docRightProvider.grant(instance, f);
        } catch (Exception e) {
            log.warn("[blade-workflow] 文档赋权失败（忽略）. instId={}, {}", instance.getId(), e.getMessage());
        }
    }
}
