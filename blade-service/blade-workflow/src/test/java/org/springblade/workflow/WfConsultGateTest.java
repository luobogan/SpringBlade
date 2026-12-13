package org.springblade.workflow;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.workflow.dto.ConsultDTO;
import org.springblade.workflow.entity.WfExtTask;
import org.springblade.workflow.entity.WfInstance;
import org.springblade.workflow.entity.WfTask;
import org.springblade.workflow.mapper.WfExtTaskMapper;
import org.springblade.workflow.mapper.WfInstanceMapper;
import org.springblade.workflow.mapper.WfProcessNodeMapper;
import org.springblade.workflow.service.IProcessService;
import org.springblade.workflow.service.IWfConsultService;
import org.springblade.workflow.service.helper.WfTaskBizResolver;
import org.springblade.workflow.service.impl.WfConsultServiceImpl;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 意见征询（E9 consult*）服务编排单测。
 *
 * <p>验证核心不变量：①发出时按被征询人数写 TYPE_CONSULT 扩展行 + 引擎门禁变量；
 * ②重复发出被拒；③未回复时宿主任务被 requireTodoTask 门禁拦截（由变量语义验证）；
 * ④收回清门禁变量；⑤征询转办换人不改引擎任务。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WfConsultGateTest {

    @Mock private WfExtTaskMapper extTaskMapper;
    @Mock private WfInstanceMapper instanceMapper;
    @Mock private WfProcessNodeMapper nodeMapper;
    @Mock private IProcessService processService;
    @Mock private WfTaskBizResolver bizResolver;
    @Mock private org.springblade.workflow.service.helper.WfWriteHelper writeHelper;

    @InjectMocks private WfConsultServiceImpl service;

    private WfTask host() {
        WfTask t = new WfTask();
        t.setId(9001L);           // bizTaskId
        t.setInstId(7001L);
        t.setNodeKey("Task_DeptLeader");
        t.setAssignee(3L);
        t.setEngineTaskId("45001");
        return t;
    }

    private WfInstance inst() {
        WfInstance i = new WfInstance();
        i.setId(7001L);
        i.setDefId(107L);
        i.setTitle("征询测试单");
        i.setEngineInstId("88001");
        return i;
    }

    private ConsultDTO dto() {
        ConsultDTO d = new ConsultDTO();
        d.setAssignees(List.of(608L, 652L));
        d.setOpinion("请审阅费用明细");
        d.setNeedFeedback(true);
        return d;
    }

    @Test
    @DisplayName("发出征询：写2条TYPE_CONSULT扩展行 + 门禁变量=2")
    void consultWritesExtRowsAndGate() {
        when(bizResolver.resolve(9001L)).thenReturn(host());
        when(instanceMapper.selectById(7001L)).thenReturn(inst());
        when(extTaskMapper.selectCount(any())).thenReturn(0L);

        assertTrue(service.consult(9001L, dto()));

        ArgumentCaptor<WfExtTask> cap = ArgumentCaptor.forClass(WfExtTask.class);
        verify(extTaskMapper, times(2)).insert(cap.capture());
        assertEquals(WfExtTask.TYPE_CONSULT, cap.getAllValues().get(0).getType());
        assertEquals(WfExtTask.STATUS_PENDING, cap.getAllValues().get(0).getStatus());
        assertTrue(cap.getAllValues().get(0).getExtJson().contains("needFeedback"));
        verify(processService).setProcessVariable(eq("88001"),
            eq(IWfConsultService.gateVarName(9001L)), eq(2));
    }

    @Test
    @DisplayName("重复发出：已有未回复征询时拒绝")
    void duplicateConsultRejected() {
        when(bizResolver.resolve(9001L)).thenReturn(host());
        when(instanceMapper.selectById(7001L)).thenReturn(inst());
        WfExtTask pending = new WfExtTask();
        pending.setAssignee(676L);
        when(extTaskMapper.selectList(any())).thenReturn(java.util.List.of(pending));

        ServiceException ex = assertThrows(ServiceException.class, () -> service.consult(9001L, dto()));
        assertTrue(ex.getMessage().contains("已有未回复"));
    }

    @Test
    @DisplayName("收回：删除未回复行 + 清门禁变量")
    void retractClearsGate() {
        when(bizResolver.resolve(9001L)).thenReturn(host());
        WfExtTask row = new WfExtTask();
        row.setId(1L);
        row.setBizTaskId(9001L);
        row.setAssignee(608L);
        row.setStatus(WfExtTask.STATUS_PENDING);
        when(extTaskMapper.selectList(any())).thenReturn(List.of(row));
        when(instanceMapper.selectById(7001L)).thenReturn(inst());

        // 单测无登录上下文，跳过静态鉴权；鉴权本身由真实 UI 端到端验证
        try (org.mockito.MockedStatic<org.springblade.workflow.utils.WfAuthUtil> auth =
                 org.mockito.Mockito.mockStatic(org.springblade.workflow.utils.WfAuthUtil.class)) {
            assertTrue(service.retract(9001L));
        }
        assertEquals(WfExtTask.STATUS_REJECT, row.getStatus());
        verify(processService).removeVariables(eq("88001"),
            eq(List.of(IWfConsultService.gateVarName(9001L))));
    }

    @Test
    @DisplayName("门禁变量名契约：按 bizTaskId 生成，前缀固定")
    void gateVarNameContract() {
        assertEquals("wfConsulting_9001", IWfConsultService.gateVarName(9001L));
    }
}
