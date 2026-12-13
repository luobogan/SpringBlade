package org.springblade.workflow;

import org.flowable.engine.HistoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.task.Comment;
import org.flowable.task.api.Task;
import org.flowable.task.api.history.HistoricTaskInstance;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springblade.workflow.service.IProcessService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * E9 风格并行汇聚 PoC：
 * - mergeType=3：3 分支 fork，passNum=2，两分支到达即放行；
 * - mergeType=5：3 分支 fork，passNum=60，两分支到达即放行。
 * 达标后未到达分支被取消，不残留待办，并写 ACT_HI_COMMENT。
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = FlowableTestConfig.class)
class WfMergeJoinBehaviorTest {

    @Autowired
    private TaskService taskService;
    @Autowired
    private RuntimeService runtimeService;
    @Autowired
    private HistoryService historyService;
    @Autowired
    private IProcessService processService;

    private final Set<String> deployed = new HashSet<>();

    @AfterEach
    void cleanup() {
        for (String depId : deployed) {
            processService.deleteDeployment(depId);
        }
        deployed.clear();
    }

    @Test
    void twoOfThreeBranchesActivateJoinByCount() {
        String key = "wfMergeJoinPoC";
        String instId = deployAndStart(key, "3", "2");
        completeTwoBranchesAndAssert(instId);
    }

    @Test
    void twoOfThreeBranchesActivateJoinByRatio() {
        String key = "wfMergeRatioPoC";
        String instId = deployAndStart(key, "5", "60");
        completeTwoBranchesAndAssert(instId);
    }

    private String deployAndStart(String key, String mergeType, String passNum) {
        String depId = processService.deployProcess(key, bpmn(key, mergeType, passNum));
        assertThat(depId).isNotNull();
        deployed.add(depId);
        String instId = processService.startInstance(key, "1:1", Collections.emptyMap());
        assertThat(instId).isNotNull();
        assertThat(taskService.createTaskQuery().processInstanceId(instId).list()).hasSize(3);
        return instId;
    }

    private void completeTwoBranchesAndAssert(String instId) {
        complete(instId, "branch1");
        assertThat(taskService.createTaskQuery().processInstanceId(instId).list()).hasSize(2);
        complete(instId, "branch2");

        assertThat(taskService.createTaskQuery().processInstanceId(instId).list()).isEmpty();
        assertThat(runtimeService.createProcessInstanceQuery().processInstanceId(instId).count()).isZero();

        HistoricTaskInstance skipped = historyService.createHistoricTaskInstanceQuery()
            .processInstanceId(instId)
            .taskDefinitionKey("branch3")
            .singleResult();
        assertThat(skipped).isNotNull();
        assertThat(skipped.getEndTime()).isNotNull();
        assertThat(skipped.getDeleteReason()).contains("E9 merge skipped");

        List<Comment> comments = taskService.getProcessInstanceComments(instId);
        assertThat(comments).anySatisfy(comment ->
            assertThat(comment.getFullMessage()).contains("被汇聚跳过"));
    }

    private void complete(String instId, String taskDefinitionKey) {
        Task task = taskService.createTaskQuery()
            .processInstanceId(instId)
            .taskDefinitionKey(taskDefinitionKey)
            .singleResult();
        assertThat(task).as("task " + taskDefinitionKey).isNotNull();
        taskService.complete(task.getId());
    }

    private static String bpmn(String key, String mergeType, String passNum) {
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                         xmlns:flowable="http://flowable.org/bpmn"
                         xmlns:wf="http://www.springblade.org/workflow"
                         targetNamespace="http://www.springblade.org/workflow"
                         id="definitions_%s">
              <process id="%s" name="Merge PoC" isExecutable="true">
                <startEvent id="start"/>
                <parallelGateway id="fork">
                  <extensionElements>
                    <flowable:executionListener event="start" delegateExpression="${wfMergeForkListener}"/>
                  </extensionElements>
                </parallelGateway>
                <userTask id="branch1" name="分支1"/>
                <userTask id="branch2" name="分支2"/>
                <userTask id="branch3" name="分支3"/>
                <parallelGateway id="join" name="汇聚">
                  <extensionElements>
                    <wf:node nodeType="7" mergeType="%s" passNum="%s"/>
                  </extensionElements>
                </parallelGateway>
                <endEvent id="end"/>
                <sequenceFlow id="f_start" sourceRef="start" targetRef="fork"/>
                <sequenceFlow id="f1" sourceRef="fork" targetRef="branch1">
                  <extensionElements>
                    <flowable:executionListener event="take" delegateExpression="${wfMergeForkBranchListener}"/>
                  </extensionElements>
                </sequenceFlow>
                <sequenceFlow id="f2" sourceRef="fork" targetRef="branch2">
                  <extensionElements>
                    <flowable:executionListener event="take" delegateExpression="${wfMergeForkBranchListener}"/>
                  </extensionElements>
                </sequenceFlow>
                <sequenceFlow id="f3" sourceRef="fork" targetRef="branch3">
                  <extensionElements>
                    <flowable:executionListener event="take" delegateExpression="${wfMergeForkBranchListener}"/>
                  </extensionElements>
                </sequenceFlow>
                <sequenceFlow id="f4" sourceRef="branch1" targetRef="join">
                  <extensionElements>
                    <flowable:executionListener event="take" delegateExpression="${wfMergeFlowTakeListener}"/>
                  </extensionElements>
                </sequenceFlow>
                <sequenceFlow id="f5" sourceRef="branch2" targetRef="join">
                  <extensionElements>
                    <flowable:executionListener event="take" delegateExpression="${wfMergeFlowTakeListener}"/>
                  </extensionElements>
                </sequenceFlow>
                <sequenceFlow id="f6" sourceRef="branch3" targetRef="join">
                  <extensionElements>
                    <flowable:executionListener event="take" delegateExpression="${wfMergeFlowTakeListener}"/>
                  </extensionElements>
                </sequenceFlow>
                <sequenceFlow id="f_end" sourceRef="join" targetRef="end"/>
              </process>
            </definitions>
            """.formatted(key, key, mergeType, passNum);
    }
}
