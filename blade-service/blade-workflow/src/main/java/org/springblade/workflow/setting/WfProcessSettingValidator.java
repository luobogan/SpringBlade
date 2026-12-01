package org.springblade.workflow.setting;

import org.springblade.core.log.exception.ServiceException;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 流程级设置保存校验。
 */
@Component
public class WfProcessSettingValidator {

    private static final Set<String> CUSTOM_PAGE_EXT = Set.of("js", "css", "jsp");

    public void validate(WfProcessSettingGroup group, Map<String, Object> values) {
        if (group == null) {
            throw new ServiceException("未知的流程设置分组");
        }
        if (values == null) {
            return;
        }
        if (group == WfProcessSettingGroup.CUSTOM_PAGE) {
            String path = str(values.get("pagePath"));
            Boolean enabled = bool(values.get("enabled"));
            if (Boolean.TRUE.equals(enabled)) {
                if (!path.startsWith("/")) {
                    throw new ServiceException("自定义页面地址必须以 / 开头");
                }
                String ext = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
                int dot = ext.lastIndexOf('.');
                if (dot < 0 || !CUSTOM_PAGE_EXT.contains(ext.substring(dot + 1).toLowerCase(Locale.ROOT))) {
                    throw new ServiceException("自定义页面仅支持 js/css/jsp 文件");
                }
            }
        }
        if (values.containsKey("submitNodes")) {
            requireStringList(values.get("submitNodes"), "批量提交启用节点");
        }
        if (values.containsKey("fieldNotImport")) {
            requireStringList(values.get("fieldNotImport"), "无需导入字段");
        }
        if (values.containsKey("noSynFields")) {
            requireStringList(values.get("noSynFields"), "不需同步字段");
        }
    }

    private void requireStringList(Object value, String label) {
        if (value == null) {
            return;
        }
        if (!(value instanceof List<?> list)) {
            throw new ServiceException(label + "必须是数组");
        }
        for (Object item : list) {
            if (item != null && !(item instanceof String)) {
                throw new ServiceException(label + "必须全部为字符串");
            }
        }
    }

    private String str(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private Boolean bool(Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        return "1".equals(String.valueOf(value)) || "true".equalsIgnoreCase(String.valueOf(value));
    }
}
