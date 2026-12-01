package org.springblade.workflow.provider;

import java.util.List;

/** 流程删除时附件级联清理 SPI。 */
public interface WfAttachmentCleanupProvider {

    /**
     * @param defId    流程定义ID
     * @param formId   绑定表单ID
     * @param nodeKeys 节点 key 列表
     */
    void cleanupDefinitionAttachments(Long defId, Long formId, List<String> nodeKeys);
}
