package org.springblade.workflow.setting;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.tool.jackson.JsonUtil;
import org.springblade.workflow.entity.WfProcessDefinition;
import org.springblade.workflow.mapper.WfProcessDefinitionMapper;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 流程级设置统一读取器。
 *
 * <p>所有运行期功能必须经本类读取设置，禁止各模块自行解析 JSON 列。
 * 非法 JSON 不抛异常，按空配置 + 默认值降级，避免历史数据阻塞流程。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WfProcessSettingResolver {

    private final WfProcessDefinitionMapper definitionMapper;

    public WfProcessSettings resolve(Long defId) {
        if (defId == null) {
            return new WfProcessSettings();
        }
        WfProcessDefinition def = definitionMapper.selectById(defId);
        return resolve(def);
    }

    public WfProcessSettings resolve(WfProcessDefinition def) {
        WfProcessSettings settings = new WfProcessSettings();
        if (def == null) {
            return settings;
        }
        settings.setFunction(parse(def.getFunctionSettings(), WfProcessSettings.FunctionSettings.class, "functionSettings"));
        settings.setRemind(parse(def.getRemindSettings(), WfProcessSettings.RemindSettings.class, "remindSettings"));
        settings.setAnnex(parse(def.getAnnexSettings(), WfProcessSettings.AnnexSettings.class, "annexSettings"));
        settings.setOpinion(parse(def.getOpinionSettings(), WfProcessSettings.OpinionSettings.class, "opinionSettings"));
        settings.setCustomPage(parse(def.getCustomPageSettings(), WfProcessSettings.CustomPageSettings.class, "customPageSettings"));
        settings.setAdvanced(parse(def.getAdvancedSettings(), WfProcessSettings.AdvancedSettings.class, "advancedSettings"));
        return settings;
    }

    /** 读取单组原始 Map，供设置面板回显（保留未知键）。 */
    public Map<String, Object> resolveGroup(Long defId, WfProcessSettingGroup group) {
        if (defId == null || group == null) {
            return Map.of();
        }
        WfProcessDefinition def = definitionMapper.selectById(defId);
        if (def == null) {
            return Map.of();
        }
        String json = groupJson(def, group);
        if (json == null || json.trim().isEmpty()) {
            return Map.of();
        }
        try {
            Map<String, Object> map = JsonUtil.parse(json, Map.class);
            return map == null ? Map.of() : map;
        } catch (Exception e) {
            log.warn("[blade-workflow] 流程设置JSON非法 defId={} group={}", defId, group.getKey(), e);
            return Map.of();
        }
    }

    public String serializeGroup(Map<String, Object> values) {
        return JsonUtil.toJson(values == null ? Map.of() : values);
    }

    public static String groupJson(WfProcessDefinition def, WfProcessSettingGroup group) {
        if (def == null || group == null) {
            return null;
        }
        return switch (group) {
            case FUNCTION -> def.getFunctionSettings();
            case REMIND -> def.getRemindSettings();
            case ANNEX -> def.getAnnexSettings();
            case OPINION -> def.getOpinionSettings();
            case CUSTOM_PAGE -> def.getCustomPageSettings();
            case ADVANCED -> def.getAdvancedSettings();
        };
    }

    public static void setGroupJson(WfProcessDefinition def, WfProcessSettingGroup group, String json) {
        if (def == null || group == null) {
            return;
        }
        switch (group) {
            case FUNCTION -> def.setFunctionSettings(json);
            case REMIND -> def.setRemindSettings(json);
            case ANNEX -> def.setAnnexSettings(json);
            case OPINION -> def.setOpinionSettings(json);
            case CUSTOM_PAGE -> def.setCustomPageSettings(json);
            case ADVANCED -> def.setAdvancedSettings(json);
        }
    }

    private <T> T parse(String json, Class<T> type, String field) {
        if (json == null || json.trim().isEmpty()) {
            try {
                return type.getDeclaredConstructor().newInstance();
            } catch (Exception e) {
                return null;
            }
        }
        try {
            T value = JsonUtil.parse(json, type);
            return value == null ? newInstance(type) : value;
        } catch (Exception e) {
            log.warn("[blade-workflow] 流程设置JSON解析失败 field={}", field, e);
            return newInstance(type);
        }
    }

    private static <T> T newInstance(Class<T> type) {
        try {
            return type.getDeclaredConstructor().newInstance();
        } catch (Exception e) {
            return null;
        }
    }
}
