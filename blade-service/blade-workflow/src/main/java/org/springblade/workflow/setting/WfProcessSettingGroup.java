package org.springblade.workflow.setting;

import lombok.Getter;

/**
 * 流程级设置分组。
 */
@Getter
public enum WfProcessSettingGroup {

    FUNCTION("function", "功能设置"),
    REMIND("remind", "提醒设置"),
    ANNEX("annex", "附件设置"),
    OPINION("opinion", "签字意见"),
    CUSTOM_PAGE("customPage", "自定义页面"),
    ADVANCED("advanced", "高级设置");

    private final String key;
    private final String label;

    WfProcessSettingGroup(String key, String label) {
        this.key = key;
        this.label = label;
    }

    public static WfProcessSettingGroup of(String key) {
        if (key == null) {
            return null;
        }
        for (WfProcessSettingGroup g : values()) {
            if (g.key.equalsIgnoreCase(key)) {
                return g;
            }
        }
        return null;
    }
}
