package org.springblade.system.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.core.redis.cache.BladeRedis;
import org.springblade.core.secure.utils.SecureUtil;
import org.springblade.core.tool.utils.StringUtil;
import org.springblade.system.entity.ExchangeAgreement;
import org.springblade.system.entity.ExchangeLog;
import org.springblade.system.entity.ExchangeRecord;
import org.springblade.system.mapper.ExchangeAgreementMapper;
import org.springblade.system.mapper.ExchangeLogMapper;
import org.springblade.system.mapper.ExchangeRecordMapper;
import org.springblade.system.service.IExchangeService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 跨租户交换中心实现（T5-1/T5-2）。
 * 状态机：START(0待处理) → DELIVER(1处理中) → CONFIRM(2成功) / REJECT(3失败)；
 * WITHDRAW 可从 0/1 撤销到 4。所有流转写 ExchangeLog 审计。
 */
@Slf4j
@Service
@AllArgsConstructor
public class ExchangeServiceImpl implements IExchangeService {

    private static final long SEQ_FLOOR = 4000000035L;

    private final ExchangeAgreementMapper agreementMapper;
    private final ExchangeRecordMapper recordMapper;
    private final ExchangeLogMapper logMapper;
    private final BladeRedis bladeRedis;
    private final JdbcTemplate jdbcTemplate;
    /** P5: 交换协议审批（跨租户不直连库，经 Flowable 审批后 deliver） */
    private final org.springblade.workflow.feign.IWorkflowClient workflowClient;
    /** P5: 跨租户投递表单数据到目标租户 */
    private final org.springblade.formmode.feign.IFormmodeClient formmodeClient;
    /** Jackson ObjectMapper 线程安全，静态单例；不注入以避免容器无该 bean 时启动失败 */
    private static final com.fasterxml.jackson.databind.ObjectMapper OBJECT_MAPPER =
        new com.fasterxml.jackson.databind.ObjectMapper();

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ExchangeAgreement createAgreement(ExchangeAgreement a) {
        String tenant = StringUtil.isNotBlank(a.getTenantId()) ? a.getTenantId() : SecureUtil.getTenantId();
        if (StringUtil.isBlank(tenant)) {
            throw new ServiceException("创建交换协议需要明确租户上下文");
        }
        if (StringUtil.isBlank(a.getSourceTenant())) {
            a.setSourceTenant(tenant);
        }
        if (StringUtil.isBlank(a.getTargetTenant()) || StringUtil.isBlank(a.getResourceRef())) {
            throw new ServiceException("目标租户与资源引用不能为空");
        }
        if (a.getSourceTenant().equals(a.getTargetTenant())) {
            throw new ServiceException("不允许同租户交换（请走租户内部流程）");
        }
        // 幂等：同 source+target+idempotentKey 已存在则直接返回
        if (StringUtil.isNotBlank(a.getIdempotentKey())) {
            ExchangeAgreement exist = agreementMapper.selectOne(Wrappers.<ExchangeAgreement>lambdaQuery()
                .eq(ExchangeAgreement::getSourceTenant, a.getSourceTenant())
                .eq(ExchangeAgreement::getTargetTenant, a.getTargetTenant())
                .eq(ExchangeAgreement::getIdempotentKey, a.getIdempotentKey())
                .eq(ExchangeAgreement::getIsDeleted, 0).last("LIMIT 1"), false);
            if (exist != null) {
                return exist;
            }
        }
        a.setId(nextId("blade_tenant_exchange_agreement"));
        a.setAgreementNo("EX-" + a.getId());
        a.setTenantId(tenant);
        a.setStatus(2); // 已生效
        a.setIsDeleted(0);
        agreementMapper.insert(a);

        // P5: 启动跨租户交换审批流程（不 catch，Feign 失败必须暴露）
        org.springblade.workflow.dto.StartProcessDTO startDto =
            new org.springblade.workflow.dto.StartProcessDTO();
        startDto.setProcKey("tenantExchangeApproval");
        // 明确指定业务流程表注册的最新定义ID，避免按 procKey 缓存命中旧版本
        String procDefId;
        try {
            procDefId = jdbcTemplate.queryForObject(
                "SELECT proc_def_id FROM wf_process_definition WHERE proc_key='tenantExchangeApproval' "
                    + "AND status=1 AND is_deleted=0 ORDER BY version DESC LIMIT 1", String.class);
        } catch (org.springframework.dao.EmptyResultDataAccessException e) {
            throw new ServiceException("交换审批流程定义未注册或未发布");
        }
        startDto.setProcDefId(procDefId);
        startDto.setTenantId(a.getSourceTenant());
        startDto.setTitle("跨租户交换审批：" + a.getAgreementNo() + " → " + a.getTargetTenant());
        // 审批操作者由 BPMN 的 wf:operator(opType=17 创建人本人)配置，
        // MI 集合变量由引擎内部注入（外部传 List 会因 serializable 禁用被拒）。
        java.util.Map<String, Object> vars = new java.util.HashMap<>();
        vars.put("agreementId", String.valueOf(a.getId()));
        vars.put("targetTenant", a.getTargetTenant());
        startDto.setVariables(vars);
        var approvalResp = workflowClient.startProcess(startDto);
        if (approvalResp == null || !Boolean.TRUE.equals(approvalResp.isSuccess())
            || approvalResp.getData() == null) {
            throw new ServiceException("交换审批流程启动失败："
                + (approvalResp == null ? "无响应" : approvalResp.getMsg()));
        }
        a.setApprovalInstId(approvalResp.getData());
        agreementMapper.updateById(a);
        log.info("[Exchange] 审批已启动: agreement={} inst={}", a.getAgreementNo(), a.getApprovalInstId());
        return a;
    }

    @Override
    public List<ExchangeAgreement> listAgreements(String sourceTenant, String targetTenant, Integer status) {
        return agreementMapper.selectList(Wrappers.<ExchangeAgreement>lambdaQuery()
            .eq(StringUtil.isNotBlank(sourceTenant), ExchangeAgreement::getSourceTenant, sourceTenant)
            .eq(StringUtil.isNotBlank(targetTenant), ExchangeAgreement::getTargetTenant, targetTenant)
            .eq(status != null, ExchangeAgreement::getStatus, status)
            .eq(ExchangeAgreement::getIsDeleted, 0)
            .orderByDesc(ExchangeAgreement::getCreateTime));
    }

    @Override
    public ExchangeAgreement getAgreement(Long id) {
        return agreementMapper.selectById(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ExchangeRecord start(ExchangeAgreement agreement, String action, String payload, String traceId) {
        if (agreement == null || agreement.getId() == null) {
            throw new ServiceException("交换协议不存在，请先创建协议");
        }
        if (!Integer.valueOf(2).equals(agreement.getStatus())) {
            throw new ServiceException("协议未生效");
        }
        String tid = StringUtil.isNotBlank(traceId) ? traceId : UUID.randomUUID().toString().replace("-", "");
        ExchangeRecord r = new ExchangeRecord();
        r.setId(nextId("blade_tenant_exchange_record"));
        r.setAgreementId(agreement.getId());
        r.setSourceTenant(agreement.getSourceTenant());
        r.setTargetTenant(agreement.getTargetTenant());
        r.setResourceType(agreement.getResourceType());
        r.setResourceRef(agreement.getResourceRef());
        r.setAction(action);
        r.setStatus(0);
        r.setPayload(payload);
        r.setRetryCount(0);
        r.setTraceId(tid);
        r.setOperatorId(SecureUtil.getUserId());
        r.setOperatorType("USER");
        r.setSource("EXCHANGE");
        r.setTenantId(agreement.getSourceTenant());
        r.setIsDeleted(0);
        recordMapper.insert(r);
        writeLog(r, "CREATE", null, 0, "发起交换 action=" + action);
        return r;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ExchangeRecord transition(Long recordId, String action, String detail) {
        ExchangeRecord r = recordMapper.selectById(recordId);
        if (r == null) {
            throw new ServiceException("交换记录不存在");
        }
        int from = r.getStatus() == null ? 0 : r.getStatus();
        int to;
        switch (action == null ? "" : action.toUpperCase()) {
            case "DELIVER":
                require(from == 0, "仅待处理记录可下发");
                to = 1;
                break;
            case "CONFIRM":
                require(from == 1, "仅处理中记录可确认");
                to = 2;
                break;
            case "REJECT":
                require(from == 0 || from == 1, "仅待处理/处理中记录可拒绝");
                to = 3;
                break;
            case "WITHDRAW":
                require(from == 0 || from == 1, "仅待处理/处理中记录可撤回");
                to = 4;
                break;
            case "RETRY":
                require(from == 3, "仅失败记录可重试");
                to = 1;
                r.setRetryCount((r.getRetryCount() == null ? 0 : r.getRetryCount()) + 1);
                break;
            default:
                throw new ServiceException("未知交换动作: " + action);
        }
        r.setStatus(to);
        r.setErrorMsg("CONFIRM".equalsIgnoreCase(action) ? null : detail);
        recordMapper.updateById(r);
        writeLog(r, action.toUpperCase(), from, to, detail);
        return r;
    }

    @Override
    public List<ExchangeRecord> listRecords(String tenant, Long agreementId, Integer status) {
        return recordMapper.selectList(Wrappers.<ExchangeRecord>lambdaQuery()
            .eq(StringUtil.isNotBlank(tenant), ExchangeRecord::getTenantId, tenant)
            .eq(agreementId != null, ExchangeRecord::getAgreementId, agreementId)
            .eq(status != null, ExchangeRecord::getStatus, status)
            .eq(ExchangeRecord::getIsDeleted, 0)
            .orderByDesc(ExchangeRecord::getCreateTime));
    }

    @Override
    public List<ExchangeLog> listLogs(Long recordId) {
        return logMapper.selectList(Wrappers.<ExchangeLog>lambdaQuery()
            .eq(ExchangeLog::getRecordId, recordId)
            .orderByAsc(ExchangeLog::getCreateTime));
    }

    @Override
    public List<Map<String, Object>> trace(String traceId) {
        return jdbcTemplate.queryForList(
            "SELECT step, from_status, to_status, operator_id, operator_type, source, create_time "
                + "FROM blade_tenant_exchange_log WHERE trace_id=? ORDER BY create_time", traceId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String deliver(Long recordId) {
        ExchangeRecord r = recordMapper.selectById(recordId);
        if (r == null) {
            throw new ServiceException("交换记录不存在");
        }
        if (r.getStatus() == null || r.getStatus() != 1) {
            throw new ServiceException("仅处理中的交换记录可投递");
        }
        if (StringUtil.isBlank(r.getPayload())) {
            throw new ServiceException("交换载荷为空，无法投递");
        }
        // 解析 payload：{ "formId": 123, "fieldValues": {...} }
        com.fasterxml.jackson.databind.JsonNode payload;
        try {
            payload = OBJECT_MAPPER.readTree(r.getPayload());
        } catch (Exception e) {
            throw new ServiceException("交换载荷 JSON 解析失败：" + e.getMessage());
        }
        long formId = payload.path("formId").asLong(0);
        if (formId <= 0) {
            throw new ServiceException("交换载荷缺少 formId");
        }
        com.fasterxml.jackson.databind.JsonNode fields = payload.path("fieldValues");
        if (fields.isMissingNode() || fields.isNull()) {
            throw new ServiceException("交换载荷缺少 fieldValues");
        }

        // 以目标租户身份调用 formmode 保存数据（不复制源 dataId，由目标租户生成新 ID）
        final String targetTenant = r.getTargetTenant();
        final Long newDataId = org.springblade.core.tenant.TenantUtil.use(targetTenant, () -> {
            org.springblade.formmode.dto.FormDataSaveDTO dto = new org.springblade.formmode.dto.FormDataSaveDTO();
            dto.setFormId(formId);
            dto.setFieldValues(OBJECT_MAPPER.convertValue(fields, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {}));
            dto.setWorkflowContext(true);
            var resp = formmodeClient.saveBusinessData(dto);
            if (resp == null || !Boolean.TRUE.equals(resp.isSuccess()) || resp.getData() == null) {
                throw new ServiceException("目标租户数据投递失败："
                    + (resp == null ? "无响应" : resp.getMsg()));
            }
            return resp.getData();
        });

        String mapping = "{\"sourceDataId\":" + (r.getResourceRef() == null ? "null" : "\"" + r.getResourceRef() + "\"")
            + ",\"targetDataId\":" + newDataId + ",\"targetTenant\":\"" + targetTenant + "\"}";
        r.setIdMapping(mapping);
        recordMapper.updateById(r);
        writeLog(r, "DELIVER", 1, 2, "投递成功 targetDataId=" + newDataId);
        r.setStatus(2);
        recordMapper.updateById(r);
        log.info("[Exchange] 投递成功: record={} form={} targetTenant={} newDataId={}", recordId, formId, targetTenant, newDataId);
        return mapping;
    }

    private void writeLog(ExchangeRecord r, String step, Integer from, Integer to, String detail) {
        ExchangeLog l = new ExchangeLog();
        l.setId(nextId("blade_tenant_exchange_log"));
        l.setRecordId(r.getId());
        l.setStep(step);
        l.setFromStatus(from);
        l.setToStatus(to);
        l.setOperatorId(SecureUtil.getUserId());
        l.setOperatorType(r.getOperatorType());
        l.setSource(r.getSource());
        l.setTraceId(r.getTraceId());
        l.setDetail(detail);
        l.setTenantId(r.getTenantId());
        logMapper.insert(l);
    }

    private static void require(boolean ok, String msg) {
        if (!ok) {
            throw new ServiceException("状态流转失败：" + msg);
        }
    }

    /** Redis 按表发号（水位兜底） */
    private Long nextId(String table) {
        String key = "blade:id:seq:" + table;
        Long id = bladeRedis.incr(key);
        if (id == null || id < SEQ_FLOOR) {
            throw new ServiceException("交换中心发号失败: " + table);
        }
        return id;
    }
}
