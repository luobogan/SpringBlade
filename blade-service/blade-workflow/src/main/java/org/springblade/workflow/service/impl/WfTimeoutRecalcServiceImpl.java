package org.springblade.workflow.service.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.workflow.config.WfFlowtableCompatProperties;
import org.springblade.workflow.entity.WfInstance;
import org.springblade.workflow.entity.WfTask;
import org.springblade.workflow.entity.WfTimeoutRecalcSnapshot;
import org.springblade.workflow.mapper.WfInstanceMapper;
import org.springblade.workflow.mapper.WfTimeoutRecalcSnapshotMapper;
import org.springblade.workflow.service.IWfTimeoutRecalcService;
import org.springblade.workflow.service.helper.WfTaskActDirectWriter;
import org.springblade.workflow.utils.WfAuthUtil;
import org.springblade.workflow.vo.TimeoutRecalcItemVO;
import org.springblade.workflow.vo.TimeoutRecalcReportVO;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 4.5 超时历史重算（显式授权后的运维服务）。
 *
 * <p>安全默认值：总开关关、dry-run 开、灰度名单空=拒绝、TIMEOUT_HANDLED_ 不动。
 * dry-run 只预览零写库；实际写入前先落 before-image 快照，可按 batchId 回滚。</p>
 *
 * <p><b>钉版本说明</b>：规则按 defId 当前 BPMN 读取（WfTimeoutServiceImpl.resolveDueTime），
 * 报告带 procDefId 供人工核对；因此必须先在 1~2 个灰度 defId 上 dry-run 核对后再写入。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WfTimeoutRecalcServiceImpl implements IWfTimeoutRecalcService {

    private final JdbcTemplate jdbcTemplate;
    private final WfFlowtableCompatProperties compat;
    private final WfInstanceMapper instanceMapper;
    private final WfTimeoutServiceImpl timeoutService;
    private final WfTimeoutRecalcSnapshotMapper snapshotMapper;

    private static final int BATCH_LIMIT = 200;

    @Override
    public TimeoutRecalcReportVO recalc(Long defId) {
        // ① 总开关 + 灰度名单（deny-by-default：名单空=拒绝）
        if (!compat.isTimeoutRecalcEnabled()) {
            throw new ServiceException("超时历史重算未开启（blade.workflow.compat.timeout-recalc-enabled=false）");
        }
        List<Long> gray = compat.getTimeoutRecalcGrayDefIds();
        if (gray == null || gray.isEmpty()) {
            throw new ServiceException("超时历史重算未配置灰度 defId 白名单（deny-by-default，名单为空禁止执行）");
        }
        if (defId == null || !gray.contains(defId)) {
            throw new ServiceException("流程定义不在超时重算灰度白名单内，已拒绝. defId=" + defId);
        }

        boolean dryRun = compat.isTimeoutRecalcDryRun();
        String batchId = UUID.randomUUID().toString().replace("-", "");
        TimeoutRecalcReportVO report = new TimeoutRecalcReportVO();
        report.setBatchId(batchId);
        report.setDryRun(dryRun);
        report.setMessage(dryRun ? "dry-run 预览：未写库，请核对明细后再关闭 dry-run 执行" : "实际重算：已写库并记录 before-image 快照");

        // ② 查该 defId 下在途、活跃、非测试态的任务（钉版本按实例 procDefId 在报告里体现）
        String sql = "SELECT r.ID_ AS engine_task_id, r.DUE_DATE_ AS old_due, r.CREATE_TIME_ AS receive_time, "
            + "r.TIMEOUT_HANDLED_ AS old_handled, "
            + "r.TASK_DEF_KEY_ AS node_key, r.PROC_INST_ID_ AS proc_inst_id, p.BUSINESS_ID_ AS inst_id "
            + "FROM ACT_RU_TASK r LEFT JOIN ACT_HI_PROCINST p ON p.ID_ = r.PROC_INST_ID_ "
            + "WHERE r.SUSPENSION_STATE_ = 1 AND COALESCE(r.IS_TEST_, 0) = 0 "
            + "AND p.BUSINESS_ID_ IS NOT NULL AND p.DEF_ID_ = ? "
            + "ORDER BY r.DUE_DATE_ LIMIT " + BATCH_LIMIT;
        List<Map<String, Object>> rows;
        try {
            rows = jdbcTemplate.queryForList(sql, String.valueOf(defId));
        } catch (Exception e) {
            throw new ServiceException("查询在途任务失败（表结构或权限问题）: " + e.getMessage());
        }
        report.setTotal(rows.size());

        for (Map<String, Object> row : rows) {
            try {
                Long instId = toLong(row.get("inst_id"));
                if (instId == null) {
                    report.setSkipped(report.getSkipped() + 1);
                    continue;
                }
                WfInstance inst = instanceMapper.selectById(instId);
                // 双保险：每条任务写入前再按实例 defId 校验灰度
                if (inst == null || inst.getDefId() == null || !defId.equals(inst.getDefId())
                    || (inst.getIsTest() != null && inst.getIsTest() == 1)
                    || inst.getStatus() == null || inst.getStatus() != 0) {
                    report.setSkipped(report.getSkipped() + 1);
                    continue;
                }
                String nodeKey = (String) row.get("node_key");
                String engineTaskId = (String) row.get("engine_task_id");
                if (engineTaskId == null || nodeKey == null) {
                    report.setSkipped(report.getSkipped() + 1);
                    continue;
                }
                Date oldDue = toDate(row.get("old_due"));

                // 复用现有超时计算（按 defId 当前 BPMN 规则）；构造轻量 WfTask
                WfTask task = new WfTask();
                task.setNodeKey(nodeKey);
                // 起算点必须是任务实际接收时间（ACT_RU_TASK.CREATE_TIME_），不能用旧 due，
                // 否则相对规则每次重算都会把到期时间往后推一个时长
                task.setReceiveTime(toDate(row.get("receive_time")) != null
                    ? toDate(row.get("receive_time")) : oldDue);
                task.setDueTime(oldDue);
                Date newDue = timeoutService.resolveDueTime(defId, nodeKey, task, inst);
                if (newDue == null || newDue.equals(oldDue)) {
                    report.setSkipped(report.getSkipped() + 1);
                    continue;
                }

                TimeoutRecalcItemVO item = new TimeoutRecalcItemVO();
                item.setEngineTaskId(engineTaskId);
                item.setInstId(instId);
                item.setNodeKey(nodeKey);
                item.setOldDueDate(oldDue);
                item.setNewDueDate(newDue);
                item.setRuleSource(String.valueOf(inst.getProcDefId()));
                report.getItems().add(item);
                report.setAttempted(report.getAttempted() + 1);

                if (dryRun) {
                    continue; // dry-run 到此为止，零写库
                }

                // ③ 落 before-image → 写两表 DUE_DATE_（TIMEOUT_HANDLED_ 默认不动）
                if (snapshotMapper != null) {
                    WfTimeoutRecalcSnapshot snap = new WfTimeoutRecalcSnapshot();
                    snap.setBatchId(batchId);
                    snap.setDefId(defId);
                    snap.setProcDefId(String.valueOf(inst.getProcDefId()));
                    snap.setInstId(instId);
                    snap.setNodeKey(nodeKey);
                    snap.setEngineTaskId(engineTaskId);
                    snap.setOldDueDate(oldDue);
                    snap.setNewDueDate(newDue);
                    Integer oldHandled = toInt(row.get("old_handled"));
                    snap.setOldHandled(oldHandled);
                    snap.setRestored(0);
                    snap.setCreateUser(WfAuthUtil.userId());
                    snapshotMapper.insert(snap);
                }
                LinkedHashMap<String, Object> cols = new LinkedHashMap<>();
                cols.put("DUE_DATE_", new java.sql.Timestamp(newDue.getTime()));
                WfTaskActDirectWriter.writePartial(jdbcTemplate, engineTaskId, cols);
                report.setSuccess(report.getSuccess() + 1);
            } catch (Exception e) {
                report.setFailed(report.getFailed() + 1);
                report.getFailures().add("task=" + row.get("engine_task_id") + ": " + e.getMessage());
                log.warn("[blade-workflow] 超时重算单条失败. batchId={}, err={}", batchId, e.getMessage());
            }
        }
        log.info("[blade-workflow][审计] 超时历史重算. batchId={}, defId={}, dryRun={}, operator={}, report={}",
            batchId, defId, dryRun, WfAuthUtil.userId(),
            "total=" + report.getTotal() + " attempted=" + report.getAttempted()
                + " success=" + report.getSuccess() + " failed=" + report.getFailed());
        return report;
    }

    @Override
    public TimeoutRecalcReportVO rollback(String batchId) {
        if (batchId == null || batchId.isBlank()) {
            throw new ServiceException("批次ID不能为空");
        }
        if (!compat.isTimeoutRecalcEnabled()) {
            throw new ServiceException("超时历史重算未开启，回滚已拒绝");
        }
        TimeoutRecalcReportVO report = new TimeoutRecalcReportVO();
        report.setBatchId(batchId);
        report.setDryRun(false);
        List<WfTimeoutRecalcSnapshot> snaps = snapshotMapper.selectList(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<WfTimeoutRecalcSnapshot>lambdaQuery()
                .eq(WfTimeoutRecalcSnapshot::getBatchId, batchId)
                .eq(WfTimeoutRecalcSnapshot::getRestored, 0));
        report.setTotal(snaps.size());
        for (WfTimeoutRecalcSnapshot s : snaps) {
            try {
                LinkedHashMap<String, Object> cols = new LinkedHashMap<>();
                cols.put("DUE_DATE_", s.getOldDueDate() == null ? null : new Timestamp(s.getOldDueDate().getTime()));
                WfTaskActDirectWriter.writePartial(jdbcTemplate, s.getEngineTaskId(), cols);
                s.setRestored(1);
                snapshotMapper.updateById(s);
                report.setSuccess(report.getSuccess() + 1);
            } catch (Exception e) {
                report.setFailed(report.getFailed() + 1);
                report.getFailures().add("task=" + s.getEngineTaskId() + ": " + e.getMessage());
            }
        }
        report.setMessage("回滚完成（仅还原 DUE_DATE_；已发生的自动通过/通知不可撤销）");
        log.info("[blade-workflow][审计] 超时重算回滚. batchId={}, operator={}, success={}, failed={}",
            batchId, WfAuthUtil.userId(), report.getSuccess(), report.getFailed());
        return report;
    }

    private static Long toLong(Object v) {
        if (v == null) return null;
        if (v instanceof Number) return ((Number) v).longValue();
        try { return Long.valueOf(String.valueOf(v)); } catch (Exception e) { return null; }
    }

    private static Integer toInt(Object v) {
        if (v == null) return null;
        if (v instanceof Number) return ((Number) v).intValue();
        try { return Integer.valueOf(String.valueOf(v)); } catch (Exception e) { return null; }
    }

    private static Date toDate(Object v) {
        if (v instanceof Date) return (Date) v;
        // MySQL Connector/J 8 默认把 DATETIME 映射为 LocalDateTime，需兼容
        if (v instanceof java.time.LocalDateTime) {
            return Date.from(((java.time.LocalDateTime) v).atZone(java.time.ZoneId.systemDefault()).toInstant());
        }
        if (v instanceof java.time.LocalDate) {
            return Date.from(((java.time.LocalDate) v).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant());
        }
        return null;
    }
}
