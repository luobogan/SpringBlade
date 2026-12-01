package org.springblade.workflow.provider;

import org.springblade.workflow.entity.WfInstance;
import org.springblade.workflow.entity.WfProcessNode;

import java.util.Map;

/**
 * 邮件审批外部能力 SPI。
 *
 * <p>默认实现只记录告警不阻断流程；接入邮件服务时提供 {@code @Primary} 实现即可。</p>
 */
public interface WfEmailApprovalProvider {

    /** 流程级启用邮件审批时调用；nodeScope=1 时只针对指定节点。 */
    void submitForApproval(WfInstance instance, WfProcessNode node, Map<String, Object> settings);
}
