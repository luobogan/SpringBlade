package org.springblade.workflow.provider;

import lombok.extern.slf4j.Slf4j;
import org.springblade.workflow.entity.WfInstance;
import org.springblade.workflow.entity.WfProcessNode;
import org.springframework.stereotype.Component;

import java.util.Map;

/** 默认邮件审批：未接入外部邮件服务时不阻断流程，仅记录告警。 */
@Slf4j
@Component
public class DefaultWfEmailApprovalProvider implements WfEmailApprovalProvider {

    @Override
    public void submitForApproval(WfInstance instance, WfProcessNode node, Map<String, Object> settings) {
        log.warn("[blade-workflow] 邮件审批已配置但未提供 WfEmailApprovalProvider 实现，跳过. instId={}, nodeKey={}",
            instance == null ? null : instance.getId(), node == null ? null : node.getNodeKey());
    }
}
