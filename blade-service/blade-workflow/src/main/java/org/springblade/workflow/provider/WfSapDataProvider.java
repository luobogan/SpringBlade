package org.springblade.workflow.provider;

import org.springblade.workflow.entity.WfInstance;

import java.util.Map;

/** SAP 数据源外部能力 SPI（默认 no-op）。 */
public interface WfSapDataProvider {

    void sync(WfInstance instance, Map<String, Object> settings);
}
