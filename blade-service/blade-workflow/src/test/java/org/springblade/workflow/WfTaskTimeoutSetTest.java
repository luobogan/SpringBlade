package org.springblade.workflow;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springblade.workflow.dto.TimeoutSetDTO;
import org.springblade.workflow.service.IProcessService;
import org.springblade.workflow.service.impl.ProcessServiceImpl;

import java.util.Date;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 办理期超时设置（E9 timeoutSet）契约单测：
 * - DTO 字段语义（dueTime=null 表示清除）
 * - IProcessService 暴露 setTaskDueDate 且忽略空 engineTaskId
 */
@ExtendWith(MockitoExtension.class)
class WfTaskTimeoutSetTest {

    @Mock private org.flowable.engine.TaskService taskService;

    @Test
    @DisplayName("TimeoutSetDTO: dueTime 为空=清除超时")
    void dtoSemantics() {
        TimeoutSetDTO clear = new TimeoutSetDTO();
        assert clear.getDueTime() == null : "未设置 dueTime 表示清除超时";
        TimeoutSetDTO set = new TimeoutSetDTO();
        Date due = new Date();
        set.setDueTime(due);
        set.setOpinion("加急");
        assert due.equals(set.getDueTime()) && "加急".equals(set.getOpinion());
    }

    @Test
    @DisplayName("setTaskDueDate: 引擎任务ID为空时安全跳过，不调引擎")
    void nullEngineTaskIdSafe() {
        ProcessServiceImpl service = new ProcessServiceImpl(null, taskService, null, null, null, null);
        service.setTaskDueDate(null, new Date());
        verify(taskService, never()).setDueDate(any(), any());
    }
}
