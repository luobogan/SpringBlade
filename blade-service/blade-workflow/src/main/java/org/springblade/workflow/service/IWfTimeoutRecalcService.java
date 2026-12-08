package org.springblade.workflow.service;

import org.springblade.workflow.vo.TimeoutRecalcReportVO;

/**
 * 超时历史重算（改在途实例，显式授权 + 灰度 + dry-run 先行）。
 */
public interface IWfTimeoutRecalcService {

    /** 按 defId 重算在途任务的到期时间（dry-run 默认只预览） */
    TimeoutRecalcReportVO recalc(Long defId);

    /** 按批次回滚 DUE_DATE_（仅还原 before-image，不撤销已发生的动作） */
    TimeoutRecalcReportVO rollback(String batchId);
}
