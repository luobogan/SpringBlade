package org.springblade.workflow.service.impl;

import lombok.RequiredArgsConstructor;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.core.tool.jackson.JsonUtil;
import org.springblade.workflow.entity.WfProcessDefinition;
import org.springblade.workflow.mapper.WfProcessDefinitionMapper;
import org.springblade.workflow.service.IWfProcessSettingService;
import org.springblade.workflow.setting.WfProcessSettingGroup;
import org.springblade.workflow.setting.WfProcessSettingResolver;
import org.springblade.workflow.setting.WfProcessSettingValidator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/**
 * 流程级设置服务实现。
 */
@Service
@RequiredArgsConstructor
public class WfProcessSettingServiceImpl implements IWfProcessSettingService {

    private final WfProcessDefinitionMapper definitionMapper;
    private final WfProcessSettingResolver resolver;
    private final WfProcessSettingValidator validator;

    @Override
    public Map<String, Object> getGroup(Long defId, WfProcessSettingGroup group) {
        if (defId == null || group == null) {
            throw new ServiceException("流程ID或设置分组不能为空");
        }
        return resolver.resolveGroup(defId, group);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean saveGroup(Long defId, WfProcessSettingGroup group, Map<String, Object> values) {
        if (defId == null || group == null) {
            throw new ServiceException("流程ID或设置分组不能为空");
        }
        if (definitionMapper.selectById(defId) == null) {
            throw new ServiceException("流程定义不存在");
        }
        validator.validate(group, values);
        WfProcessDefinition patch = new WfProcessDefinition();
        patch.setId(defId);
        WfProcessSettingResolver.setGroupJson(patch, group, JsonUtil.toJson(values == null ? Map.of() : values));
        return definitionMapper.updateById(patch) > 0;
    }
}
