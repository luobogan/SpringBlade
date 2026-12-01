package org.springblade.workflow.setting;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springblade.workflow.entity.WfProcessDefinition;
import org.springblade.workflow.mapper.WfProcessDefinitionMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WfProcessSettingTest {

    @Mock
    private WfProcessDefinitionMapper definitionMapper;

    @Test
    void resolverParsesFunctionSettings() {
        WfProcessDefinition def = new WfProcessDefinition();
        def.setFunctionSettings("{\"multiSubmit\":true,\"submitNodes\":[\"UserTask_1\"],\"isAutoApprove\":true}");
        WfProcessSettings settings = new WfProcessSettingResolver(definitionMapper).resolve(def);

        assertThat(settings.getFunction().getMultiSubmit()).isTrue();
        assertThat(settings.getFunction().getSubmitNodes()).containsExactly("UserTask_1");
        assertThat(settings.getFunction().getIsAutoApprove()).isTrue();
    }

    @Test
    void resolverFallsBackOnInvalidJson() {
        WfProcessDefinition def = new WfProcessDefinition();
        def.setFunctionSettings("{bad json");
        WfProcessSettings settings = new WfProcessSettingResolver(definitionMapper).resolve(def);

        assertThat(settings.getFunction()).isNotNull();
        assertThat(settings.getFunction().getMultiSubmit()).isNull();
    }

    @Test
    void validatorChecksCustomPagePath() {
        WfProcessSettingValidator validator = new WfProcessSettingValidator();
        validator.validate(WfProcessSettingGroup.CUSTOM_PAGE, Map.of("enabled", 1, "pagePath", "/test/a.js"));

        assertThatThrownBy(() -> validator.validate(
            WfProcessSettingGroup.CUSTOM_PAGE, Map.of("enabled", 1, "pagePath", "a.js")))
            .hasMessageContaining("必须以 / 开头");
        assertThatThrownBy(() -> validator.validate(
            WfProcessSettingGroup.CUSTOM_PAGE, Map.of("enabled", 1, "pagePath", "/test/a.exe")))
            .hasMessageContaining("仅支持 js/css/jsp");
    }

    @Test
    void validatorChecksStringList() {
        WfProcessSettingValidator validator = new WfProcessSettingValidator();
        validator.validate(WfProcessSettingGroup.FUNCTION, Map.of("submitNodes", List.of("UserTask_1")));

        assertThatThrownBy(() -> validator.validate(
            WfProcessSettingGroup.FUNCTION, Map.of("submitNodes", 123)))
            .hasMessageContaining("必须是数组");
    }

    @Test
    void featureGateUsesDefaultsAndExplicitSettings() {
        WfProcessDefinition def = new WfProcessDefinition();
        def.setFunctionSettings("{\"multiSubmit\":true,\"submitNodes\":[\"UserTask_1\"]}");
        def.setRemindSettings("{\"workflowRemind\":false}");
        when(definitionMapper.selectById(1L)).thenReturn(def);
        WfProcessFeatureGate gate = new WfProcessFeatureGate(new WfProcessSettingResolver(definitionMapper));

        assertThat(gate.batchSubmitEnabled(1L)).isTrue();
        assertThat(gate.batchSubmitNodes(1L)).containsExactly("UserTask_1");
        assertThat(gate.notifyEnabled(1L)).isFalse();
    }
}
