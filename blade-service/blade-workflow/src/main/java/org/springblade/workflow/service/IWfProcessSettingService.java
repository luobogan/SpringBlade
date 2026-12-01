package org.springblade.workflow.service;

import org.springblade.workflow.setting.WfProcessSettingGroup;

import java.util.Map;

/**
 * 流程级设置服务。
 */
public interface IWfProcessSettingService {

    /** 读取单组设置（原始 Map，保留未知键）。 */
    Map<String, Object> getGroup(Long defId, WfProcessSettingGroup group);

    /** 保存单组设置；只更新该组对应列，不影响其它列。 */
    boolean saveGroup(Long defId, WfProcessSettingGroup group, Map<String, Object> values);
}
