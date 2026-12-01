package org.springblade.workflow.provider;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 默认附件清理：当前项目无统一附件服务，保持 no-op。
 *
 * <p>接入 blade-doc / 对象存储后，提供 {@code @Primary} 实现即可在流程删除时级联清理。</p>
 */
@Slf4j
@Component
public class DefaultWfAttachmentCleanupProvider implements WfAttachmentCleanupProvider {

    @Override
    public void cleanupDefinitionAttachments(Long defId, Long formId, List<String> nodeKeys) {
        log.debug("[blade-workflow] 未提供附件清理 provider，跳过. defId={}, formId={}", defId, formId);
    }
}
