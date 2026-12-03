package org.springblade.workflow.script;

import org.junit.jupiter.api.Test;
import org.springblade.workflow.spi.IWfCustomAction;
import org.springblade.workflow.dto.WfActionRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DynamicActionSupportTest {

    private static final String CLASS_NAME = "org.springblade.workflow.action.TestDynamicAction";

    @Test
    void shouldCompileInstallAndExecuteOnlineSource() throws Exception {
        String source = "package org.springblade.workflow.action;\n"
            + "import org.springblade.workflow.spi.IWfCustomAction;\n"
            + "import org.springblade.workflow.dto.WfActionRequest;\n"
            + "public class TestDynamicAction implements IWfCustomAction {\n"
            + "  @Override\n"
            + "  public String execute(WfActionRequest request) {\n"
            + "    return \"dynamic-ok\";\n"
            + "  }\n"
            + "}\n";

        DynamicActionSupport.CompiledSource compiled = DynamicActionSupport.compile(CLASS_NAME, source);
        DynamicActionSupport.DynamicAction previous = DynamicActionSupport.install(compiled);
        try {
            Class<?> clazz = DynamicActionSupport.loadClass(CLASS_NAME);
            Object obj = clazz.getDeclaredConstructor().newInstance();
            assertThat(obj).isInstanceOf(IWfCustomAction.class);
            assertThat(((IWfCustomAction) obj).execute(new WfActionRequest())).isEqualTo("dynamic-ok");
            assertThat(compiled.classes()).containsKey(CLASS_NAME);
        } finally {
            DynamicActionSupport.restore(CLASS_NAME, previous);
        }
    }

    @Test
    void shouldCompileEngineeringSourceWithLombokAnnotationsAndSpringDependency() throws Exception {
        String source = "package org.springblade.workflow.action;\n"
            + "import lombok.RequiredArgsConstructor;\n"
            + "import lombok.extern.slf4j.Slf4j;\n"
            + "import org.springblade.core.log.exception.ServiceException;\n"
            + "import org.springblade.workflow.spi.IWfCustomAction;\n"
            + "import org.springblade.workflow.dto.WfActionRequest;\n"
            + "import org.springblade.workflow.service.TravelFinanceLedgerService;\n"
            + "@Slf4j\n"
            + "@RequiredArgsConstructor\n"
            + "public class TestDynamicAction implements IWfCustomAction {\n"
            + "  private final TravelFinanceLedgerService ledgerService;\n"
            + "  @Override\n"
            + "  public String execute(WfActionRequest request) throws Exception {\n"
            + "    log.info(\"op={}\", request.getParams().get(\"op\"));\n"
            + "    if (ledgerService == null) {\n"
            + "      throw new ServiceException(\"bean missing\");\n"
            + "    }\n"
            + "    return \"engineering-source-ok\";\n"
            + "  }\n"
            + "}\n";

        DynamicActionSupport.CompiledSource compiled =
            DynamicActionSupport.compile(CLASS_NAME, source, getClass().getClassLoader());
        DynamicActionSupport.DynamicAction previous = DynamicActionSupport.install(compiled);
        try {
            Class<?> clazz = DynamicActionSupport.loadClass(CLASS_NAME);
            assertThat(clazz.getDeclaredConstructor()).isNotNull();
            assertThat(clazz.getDeclaredFields()).extracting("name").contains("log", "ledgerService");
            assertThat(compiled.sourceCode()).isEqualTo(source);
        } finally {
            DynamicActionSupport.restore(CLASS_NAME, previous);
        }
    }

    @Test
    void shouldCompileCodeTemplateAndReturnCodedError() throws Exception {
        String className = "org.springblade.workflow.action.TemplateAction";
        // 与前端 CustomActionRegisterModal 的 CODE_TEMPLATE 保持一致（含中文注释与 @Component）
        String source = "// 1) 类必须是「类全名」，并实现本接口\n"
            + "package org.springblade.workflow.action;\n"
            + "\n"
            + "import org.springblade.workflow.spi.IWfCustomAction;\n"
            + "import org.springblade.workflow.dto.WfActionRequest;\n"
            + "import org.springblade.workflow.util.WfActionMsg;\n"
            + "import org.springframework.stereotype.Component;\n"
            + "\n"
            + "@Component   // 标 @Component 后可正常 @Autowired 注入依赖；不加则按无参构造新建\n"
            + "public class TemplateAction implements IWfCustomAction {\n"
            + "\n"
            + "    @Override\n"
            + "    public String execute(WfActionRequest request) throws Exception {\n"
            + "        // request.getInstId() / getDefId() / getNodeKey() / getPhase() / getOperator()\n"
            + "        // request.getParams()    —— 「参数设置」里配置的参数；是否数据源=是 时已按表单字段名取到值\n"
            + "        // request.getFormData()  —— 当前实例的表单数据快照\n"
            + "        Object raw = request.getFormData().get(\"amount\");\n"
            + "        // 【错误案例】一行搞定：条件不成立即抛 ServiceException（消息格式 [错误代码] 错误信息），并记一条 warn 日志。\n"
            + "        // 错误信息会经执行器包装后显示在办理界面；需要自己 throw 时用 WfActionMsg.fail(\"错误代码\", \"错误信息\")。\n"
            + "        // 必须同时把该节点附加操作的「执行失败时」设为「中断」，否则只记日志、流程仍会流转到下一节点。\n"
            + "        WfActionMsg.check(raw != null && !String.valueOf(raw).isBlank() && !\"null\".equals(raw),\n"
            + "            \"AMOUNT_EMPTY\", \"预计费用\", \"金额不能为空，流程已阻断\");\n"
            + "        String amount = String.valueOf(raw);\n"
            + "        return \"ok, amount=\" + amount;\n"
            + "    }\n"
            + "}\n";

        DynamicActionSupport.CompiledSource compiled = DynamicActionSupport.compile(className, source);
        DynamicActionSupport.DynamicAction previous = DynamicActionSupport.install(compiled);
        try {
            IWfCustomAction action = (IWfCustomAction) DynamicActionSupport.loadClass(className)
                .getDeclaredConstructor().newInstance();

            WfActionRequest ok = new WfActionRequest();
            ok.setFormData(java.util.Map.of("amount", 100));
            assertThat(action.execute(ok)).isEqualTo("ok, amount=100");

            WfActionRequest bad = new WfActionRequest();
            assertThatThrownBy(() -> action.execute(bad))
                .hasMessageContaining("预计费用 金额不能为空，流程已阻断");
        } finally {
            DynamicActionSupport.restore(className, previous);
        }
    }

    @Test
    void shouldRejectHtmlEscapedSourceWithClearMessage() {
        String escaped = "package org.springblade.workflow.action;\n"
            + "public class TestDynamicAction { boolean x(int a, int b) { return a &amp;&amp; b > 0; } }\n";
        assertThatThrownBy(() -> DynamicActionSupport.compile(CLASS_NAME, escaped))
            .hasMessageContaining("XSS 过滤器转义")
            .hasMessageContaining("/custom-action/**");
    }

    @Test
    void shouldReportErrorLineSourceOnSyntaxError() {
        String source = "package org.springblade.workflow.action;\n"
            + "public class TestDynamicAction {\n"
            + "  void x() { int a = (1 + 2; }\n"
            + "}\n";
        assertThatThrownBy(() -> DynamicActionSupport.compile(CLASS_NAME, source))
            .hasMessageContaining("第3行")
            .hasMessageContaining("←")
            .hasMessageContaining("int a = (1 + 2;");
    }

    @Test
    void shouldRejectClassNameOutsideAllowedPackage() {
        String source = "package org.springblade.workflow.other;\n"
            + "public class TestDynamicAction {}\n";
        assertThatThrownBy(() -> DynamicActionSupport.compile(
            "org.springblade.workflow.other.TestDynamicAction", source))
            .hasMessageContaining("必须位于");
    }

    @Test
    void shouldRejectDangerousApiAndClassNameMismatch() {
        String dangerous = "package org.springblade.workflow.action;\n"
            + "public class TestDynamicAction { public void x() { System.exit(1); } }\n";
        assertThatThrownBy(() -> DynamicActionSupport.compile(CLASS_NAME, dangerous))
            .hasMessageContaining("禁止使用的 API");

        String mismatch = "package org.springblade.workflow.action;\n"
            + "public class OtherAction {}\n";
        assertThatThrownBy(() -> DynamicActionSupport.compile(CLASS_NAME, mismatch))
            .hasMessageContaining("不一致");
    }
}
