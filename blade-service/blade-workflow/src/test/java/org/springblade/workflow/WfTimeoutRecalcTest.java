package org.springblade.workflow;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.workflow.config.WfFlowtableCompatProperties;
import org.springblade.workflow.mapper.WfInstanceMapper;
import org.springblade.workflow.mapper.WfTimeoutRecalcSnapshotMapper;
import org.springblade.workflow.service.impl.WfTimeoutRecalcServiceImpl;
import org.springblade.workflow.service.impl.WfTimeoutServiceImpl;
import org.springblade.workflow.vo.TimeoutRecalcReportVO;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 4.5 超时历史重算安全默认值单测：
 * 总开关关拒绝、灰度名单空拒绝、名单外拒绝、dry-run 零写库（快照与 DUE_DATE_ 都不写）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WfTimeoutRecalcTest {

    @Mock private JdbcTemplate jdbcTemplate;
    @Mock private WfInstanceMapper instanceMapper;
    @Mock private WfTimeoutServiceImpl timeoutService;
    @Mock private WfTimeoutRecalcSnapshotMapper snapshotMapper;

    private WfTimeoutRecalcServiceImpl service(WfFlowtableCompatProperties compat) {
        return new WfTimeoutRecalcServiceImpl(jdbcTemplate, compat, instanceMapper, timeoutService, snapshotMapper);
    }

    @Test
    void 总开关关闭_拒绝() {
        WfFlowtableCompatProperties c = new WfFlowtableCompatProperties();
        assertThrows(ServiceException.class, () -> service(c).recalc(1L));
        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    void 灰度名单为空_拒绝_denyByDefault() {
        WfFlowtableCompatProperties c = new WfFlowtableCompatProperties();
        c.setTimeoutRecalcEnabled(true);
        // 名单保持空
        assertThrows(ServiceException.class, () -> service(c).recalc(1L));
        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    void 名单外defId_拒绝() {
        WfFlowtableCompatProperties c = new WfFlowtableCompatProperties();
        c.setTimeoutRecalcEnabled(true);
        c.setTimeoutRecalcGrayDefIds(List.of(100L));
        assertThrows(ServiceException.class, () -> service(c).recalc(999L));
        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    void dryRun_无在途任务_零写库() {
        WfFlowtableCompatProperties c = new WfFlowtableCompatProperties();
        c.setTimeoutRecalcEnabled(true);
        c.setTimeoutRecalcGrayDefIds(List.of(100L));
        c.setTimeoutRecalcDryRun(true);
        when(jdbcTemplate.queryForList(anyString(), any(Object.class))).thenReturn(Collections.emptyList());

        TimeoutRecalcReportVO r = service(c).recalc(100L);
        assertTrue(r.isDryRun());
        assertEquals(0, r.getTotal());
        verify(snapshotMapper, never()).insert(any(org.springblade.workflow.entity.WfTimeoutRecalcSnapshot.class));
    }

    @Test
    void 回滚批次ID为空_拒绝() {
        WfFlowtableCompatProperties c = new WfFlowtableCompatProperties();
        c.setTimeoutRecalcEnabled(true);
        assertThrows(ServiceException.class, () -> service(c).rollback(null));
        verifyNoInteractions(snapshotMapper);
    }
}
