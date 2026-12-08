package org.springblade.workflow.setting;

import org.junit.jupiter.api.Test;
import org.springblade.workflow.entity.WfProcessNode;
import org.springblade.workflow.utils.WfNodeSettingsUtil;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 签字意见必填三态单测（E9 对齐 4.13）：
 * 后端必须按 mustInput / mustInputOperations 判定，不能只认旧的 all。
 */
class WfOpinionRequiredTest {

    @Test
    void never_不要求() {
        WfProcessNode node = node("""
            {"settings":{"signOpinion":{"mustInput":"never"}}}
            """);
        assertThat(WfNodeSettingsUtil.opinionRequiredByOp(node, "submit")).isFalse();
        assertThat(WfNodeSettingsUtil.opinionRequiredByOp(node, "reject")).isFalse();
    }

    @Test
    void all_所有操作必填() {
        WfProcessNode node = node("""
            {"settings":{"signOpinion":{"mustInput":"all"}}}
            """);
        assertThat(WfNodeSettingsUtil.opinionRequiredByOp(node, "submit")).isTrue();
        assertThat(WfNodeSettingsUtil.opinionRequiredByOp(node, "reject")).isTrue();
        assertThat(WfNodeSettingsUtil.opinionRequiredByOp(node, "forward")).isTrue();
    }

    @Test
    void byOperation_仅指定操作必填() {
        WfProcessNode node = node("""
            {"settings":{"signOpinion":{"mustInput":"byOperation","mustInputOperations":["reject","forward"]}}}
            """);
        assertThat(WfNodeSettingsUtil.opinionRequiredByOp(node, "reject")).isTrue();
        assertThat(WfNodeSettingsUtil.opinionRequiredByOp(node, "forward")).isTrue();
        assertThat(WfNodeSettingsUtil.opinionRequiredByOp(node, "submit")).isFalse();
    }

    @Test
    void byOperation_缺省操作含reject() {
        WfProcessNode node = node("""
            {"settings":{"signOpinion":{"mustInput":"byOperation"}}}
            """);
        // 缺省 ["reject","consultReply"]，reject 必须填、submit 不要求
        assertThat(WfNodeSettingsUtil.opinionRequiredByOp(node, "reject")).isTrue();
        assertThat(WfNodeSettingsUtil.opinionRequiredByOp(node, "submit")).isFalse();
    }

    @Test
    void 旧字段required_true_等价all() {
        WfProcessNode node = node("""
            {"settings":{"signOpinion":{"required":true}}}
            """);
        assertThat(WfNodeSettingsUtil.opinionRequiredByOp(node, "submit")).isTrue();
    }

    private static WfProcessNode node(String extJson) {
        WfProcessNode n = new WfProcessNode();
        n.setExtJson(extJson);
        return n;
    }
}
