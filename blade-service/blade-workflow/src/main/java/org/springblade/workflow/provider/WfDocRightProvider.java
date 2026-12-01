package org.springblade.workflow.provider;

import org.springblade.workflow.entity.WfInstance;

import java.util.Map;

/** 文档赋权外部能力 SPI（默认 no-op）。 */
public interface WfDocRightProvider {

    void grant(WfInstance instance, Map<String, Object> settings);
}
