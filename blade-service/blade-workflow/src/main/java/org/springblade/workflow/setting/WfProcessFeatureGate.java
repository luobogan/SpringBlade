package org.springblade.workflow.setting;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 流程功能开关统一入口。
 *
 * <p>运行期模块只调用本类，避免各自解析 JSON；不存在配置时按「关闭新功能、保留既有行为」降级。</p>
 */
@Component
@RequiredArgsConstructor
public class WfProcessFeatureGate {

    private final WfProcessSettingResolver resolver;

    public WfProcessSettings settings(Long defId) {
        return resolver.resolve(defId);
    }

    public WfProcessSettings.FunctionSettings function(Long defId) {
        WfProcessSettings.FunctionSettings f = settings(defId).getFunction();
        return f == null ? new WfProcessSettings.FunctionSettings() : f;
    }

    public WfProcessSettings.RemindSettings remind(Long defId) {
        WfProcessSettings.RemindSettings r = settings(defId).getRemind();
        return r == null ? new WfProcessSettings.RemindSettings() : r;
    }

    public WfProcessSettings.AnnexSettings annex(Long defId) {
        WfProcessSettings.AnnexSettings a = settings(defId).getAnnex();
        return a == null ? new WfProcessSettings.AnnexSettings() : a;
    }

    public WfProcessSettings.OpinionSettings opinion(Long defId) {
        WfProcessSettings.OpinionSettings o = settings(defId).getOpinion();
        return o == null ? new WfProcessSettings.OpinionSettings() : o;
    }

    public WfProcessSettings.CustomPageSettings customPage(Long defId) {
        WfProcessSettings.CustomPageSettings c = settings(defId).getCustomPage();
        return c == null ? new WfProcessSettings.CustomPageSettings() : c;
    }

    public WfProcessSettings.AdvancedSettings advanced(Long defId) {
        WfProcessSettings.AdvancedSettings a = settings(defId).getAdvanced();
        return a == null ? new WfProcessSettings.AdvancedSettings() : a;
    }

    public boolean batchSubmitEnabled(Long defId) {
        return Boolean.TRUE.equals(function(defId).getMultiSubmit());
    }

    public List<String> batchSubmitNodes(Long defId) {
        List<String> nodes = function(defId).getSubmitNodes();
        return nodes == null ? List.of() : nodes;
    }

    public boolean autoApproveEnabled(Long defId) {
        return Boolean.TRUE.equals(function(defId).getIsAutoApprove());
    }

    public boolean autoCommitEnabled(Long defId) {
        return Boolean.TRUE.equals(function(defId).getIsAutoCommit());
    }

    public boolean notifyEnabled(Long defId) {
        WfProcessSettings.RemindSettings r = remind(defId);
        return r.getWorkflowRemind() == null || Boolean.TRUE.equals(r.getWorkflowRemind());
    }

    public boolean enabled(Map<String, Object> values, String key, boolean defaultValue) {
        if (values == null || !values.containsKey(key)) {
            return defaultValue;
        }
        Object v = values.get(key);
        if (v == null) {
            return defaultValue;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        String s = String.valueOf(v);
        return "1".equals(s) || "true".equalsIgnoreCase(s);
    }
}
