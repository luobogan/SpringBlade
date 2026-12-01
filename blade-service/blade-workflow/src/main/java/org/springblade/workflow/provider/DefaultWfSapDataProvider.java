package org.springblade.workflow.provider;

import lombok.extern.slf4j.Slf4j;
import org.springblade.workflow.entity.WfInstance;
import org.springframework.stereotype.Component;

import java.util.Map;

/** 默认 SAP 数据源：未接入 SAP 时不阻断流程，仅记录告警。 */
@Slf4j
@Component
public class DefaultWfSapDataProvider implements WfSapDataProvider {

    @Override
    public void sync(WfInstance instance, Map<String, Object> settings) {
        log.warn("[blade-workflow] SAP 数据源已配置但未提供 WfSapDataProvider 实现，跳过. instId={}",
            instance == null ? null : instance.getId());
    }
}
