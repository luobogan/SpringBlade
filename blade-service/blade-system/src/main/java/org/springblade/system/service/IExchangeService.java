package org.springblade.system.service;

import org.springblade.system.entity.ExchangeAgreement;
import org.springblade.system.entity.ExchangeLog;
import org.springblade.system.entity.ExchangeRecord;

import java.util.List;
import java.util.Map;

/**
 * 跨租户交换中心服务（T5-1/T5-2）。
 */
public interface IExchangeService {

    /** 创建协议（幂等键防重复） */
    ExchangeAgreement createAgreement(ExchangeAgreement agreement);

    /** 协议列表（当前租户可见范围） */
    List<ExchangeAgreement> listAgreements(String sourceTenant, String targetTenant, Integer status);

    /** 按 ID 取协议 */
    ExchangeAgreement getAgreement(Long id);

    /** 发起交换（创建记录 + 写日志） */
    ExchangeRecord start(ExchangeAgreement agreement, String action, String payload, String traceId);

    /** 接收/确认/拒绝/撤回：状态机流转 + 审计 */
    ExchangeRecord transition(Long recordId, String action, String detail);

    /** 查询记录 */
    List<ExchangeRecord> listRecords(String tenant, Long agreementId, Integer status);

    /** 审计日志 */
    List<ExchangeLog> listLogs(Long recordId);

    /** 按 traceId 查询全链路（审计） */
    List<Map<String, Object>> trace(String traceId);

    /** P5: 投递交换载荷到目标租户，返回源ID→目标新ID映射 */
    String deliver(Long recordId);
}
