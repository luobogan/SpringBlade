package org.springblade.workflow.provider;

import lombok.extern.slf4j.Slf4j;
import org.springblade.workflow.entity.WfInstance;
import org.springframework.stereotype.Component;

import java.util.Map;

/** 默认文档赋权：未接入文档中心时不阻断流程，仅记录告警。 */
@Slf4j
@Component
public class DefaultWfDocRightProvider implements WfDocRightProvider {

    @Override
    public void grant(WfInstance instance, Map<String, Object> settings) {
        log.warn("[blade-workflow] 文档赋权已配置但未提供 WfDocRightProvider 实现，跳过. instId={}",
            instance == null ? null : instance.getId());
    }
}
