package org.springblade.workflow;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springblade.workflow.entity.WfTask;
import org.springblade.workflow.service.helper.WfTaskBizResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * fresh 接口任务 ID 双模式解析契约单测（修复审批页 fresh 500）。
 *
 * <p>办理页 URL 传的是 bizTaskId；消息中心 / 审批页 ApprovalPage 只携带 taskId，
 * 可能是引擎 Task.getId()。旧 fresh 直接用 queryForObject 按 BIZ_TASK_ID_ 查，
 * 传引擎 ID 时 0 行抛 EmptyResultDataAccessException → 500 → 渲染包为空 → 菜单显示差异。</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WfFreshResolverTest {

    @Mock private JdbcTemplate jdbcTemplate;

    private WfTask row(String engineId, String bizId, String nodeKey) {
        WfTask t = new WfTask();
        t.setEngineTaskId(engineId);
        t.setId(bizId == null ? null : Long.valueOf(bizId));
        t.setNodeKey(nodeKey);
        t.setStatus(WfTask.STATUS_TODO);
        return t;
    }

    @Test
    @DisplayName("bizTaskId 模式：第一跳 RU 按 BIZ_TASK_ID_ 命中，不再查引擎 ID")
    void resolveByBizTaskId() {
        when(jdbcTemplate.query(any(String.class), any(RowMapper.class), eq("4449")))
            .thenReturn(List.of(row("702851", "4449", "Task_DeptLeader")));
        WfTask t = new WfTaskBizResolver(jdbcTemplate).resolve(4449L);
        assertEquals("Task_DeptLeader", t.getNodeKey());
        assertEquals(4449L, t.getId());
    }

    @Test
    @DisplayName("引擎ID 模式（审批页只带 taskId=702851）：前三跳空、第四跳按 ID_ 命中")
    void resolveByEngineTaskId() {
        when(jdbcTemplate.query(any(String.class), any(RowMapper.class), eq("702851")))
            .thenAnswer(inv -> {
                String sql = inv.getArgument(0);
                // 前三次（RU/HI 按 BIZ_TASK_ID_、RU 按 ID_）空，第四次 HI 按 ID_ 命中
                if (sql.contains("h.ID_ = ?")) {
                    return List.of(row("702851", "4968", "Task_DeptLeader"));
                }
                return List.of();
            });
        WfTask t = new WfTaskBizResolver(jdbcTemplate).resolve(702851L);
        assertEquals("Task_DeptLeader", t.getNodeKey());
        assertEquals(4968L, t.getId());
    }

    @Test
    @DisplayName("完全查不到时返回 null（由调用方给友好提示，不抛异常）")
    void resolveNotFound() {
        when(jdbcTemplate.query(any(String.class), any(RowMapper.class), any()))
            .thenReturn(List.of());
        assertNull(new WfTaskBizResolver(jdbcTemplate).resolve(999999L));
    }
}
