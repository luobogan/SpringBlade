package org.springblade.system.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.common.tenant.PlatformAdminUtil;
import org.springblade.common.tenant.TenantDataSourceRouter;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.core.redis.cache.BladeRedis;
import org.springblade.core.secure.utils.SecureUtil;
import org.springblade.core.tenant.TenantUtil;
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
import org.springframework.transaction.support.TransactionTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 跨租户交换中心实现（T5-1/T5-2）。
 * 状态机：START(0待处理) → DELIVER(1处理中) → CONFIRM(2成功) / REJECT(3失败)；
 * WITHDRAW 可从 0/1 撤销到 4。所有流转写 ExchangeLog 审计。
 *
 * <p>交换三表属于跨租户共享控制面数据，统一落共享库 blade；
 * 平台租户 000000 读写也必须显式强制 default 数据源，避免与子租户数据割裂在两个物理库。
 * 写操作事务必须在强制 default 作用域内开启，避免先绑定 platform_ds 连接。</p>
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
    private final TransactionTemplate transactionTemplate;
    /** P5: 交换协议审批（跨租户不直连库，经 Flowable 审批后 deliver） */
    private final org.springblade.workflow.feign.IWorkflowClient workflowClient;
    /** P5: 跨租户投递表单数据到目标租户 */
    private final org.springblade.formmode.feign.IFormmodeClient formmodeClient;
    /** Jackson ObjectMapper 线程安全，静态单例；不注入以避免容器无该 bean 时启动失败 */
    private static final com.fasterxml.jackson.databind.ObjectMapper OBJECT_MAPPER =
        new com.fasterxml.jackson.databind.ObjectMapper();

    @Override
    public ExchangeAgreement createAgreement(ExchangeAgreement a) {
        if (a == null) {
            throw new ServiceException("协议参数不能为空");
        }
        final String actor = actorTenant();
        if (StringUtil.isNotBlank(a.getTenantId()) && !actor.equals(a.getTenantId().trim())) {
            throw new ServiceException("无权以其它租户身份创建交换协议");
        }
        if (StringUtil.isNotBlank(a.getSourceTenant()) && !actor.equals(a.getSourceTenant().trim())) {
            throw new ServiceException("无权以其它租户作为源租户创建交换协议");
        }
        // 源租户与记录归属租户只能来自当前登录租户，禁止请求体伪造
        a.setTenantId(actor);
        a.setSourceTenant(actor);
        if (StringUtil.isBlank(a.getTargetTenant()) || StringUtil.isBlank(a.getResourceRef())) {
            throw new ServiceException("目标租户与资源引用不能为空");
        }
        final String targetTenant = a.getTargetTenant().trim();
        a.setTargetTenant(targetTenant);
        if (actor.equals(targetTenant)) {
            throw new ServiceException("不允许同租户交换（请走租户内部流程）");
        }
        if (StringUtil.isBlank(a.getDirection())) {
            a.setDirection("PUSH");
        }
        return inSharedTransaction("exchange:createAgreement", () -> {
            Integer targetCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM blade_tenant WHERE tenant_id=? AND is_deleted=0", Integer.class, targetTenant);
            if (targetCount == null || targetCount == 0) {
                throw new ServiceException("目标租户不存在: " + targetTenant);
            }
            // 幂等：同 source+target+idempotentKey 已存在则直接返回
            if (StringUtil.isNotBlank(a.getIdempotentKey())) {
                ExchangeAgreement exist = agreementMapper.selectOne(Wrappers.<ExchangeAgreement>lambdaQuery()
                    .eq(ExchangeAgreement::getSourceTenant, actor)
                    .eq(ExchangeAgreement::getTargetTenant, targetTenant)
                    .eq(ExchangeAgreement::getIdempotentKey, a.getIdempotentKey())
                    .eq(ExchangeAgreement::getIsDeleted, 0).last("LIMIT 1"), false);
                if (exist != null) {
                    return exist;
                }
            }
            a.setId(nextId("blade_tenant_exchange_agreement"));
            a.setAgreementNo("EX-" + a.getId());
            a.setTenantId(actor);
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
            Map<String, Object> vars = new LinkedHashMap<>();
            vars.put("agreementId", String.valueOf(a.getId()));
            vars.put("targetTenant", a.getTargetTenant());
            startDto.setVariables(vars);
            var approvalResp = workflowClient.startProcess(startDto);
            if (approvalResp == null || !Boolean.TRUE.equals(approvalResp.isSuccess())
                || StringUtil.isBlank(approvalResp.getData())) {
                throw new ServiceException("交换审批流程启动失败："
                    + (approvalResp == null ? "无响应" : approvalResp.getMsg()));
            }
            a.setApprovalInstId(approvalResp.getData());
            agreementMapper.updateById(a);
            log.info("[Exchange] 审批已启动: agreement={} inst={}", a.getAgreementNo(), a.getApprovalInstId());
            return a;
        });
    }

    @Override
    public List<ExchangeAgreement> listAgreements(String sourceTenant, String targetTenant, Integer status) {
        final String actor = actorTenant();
        final boolean platformAdmin = PlatformAdminUtil.isPlatformAdmin();
        return inShared("exchange:listAgreements", () -> {
            var q = Wrappers.<ExchangeAgreement>lambdaQuery();
            if (!platformAdmin) {
                q.and(w -> w.eq(ExchangeAgreement::getSourceTenant, actor)
                    .or().eq(ExchangeAgreement::getTargetTenant, actor));
            }
            q.eq(StringUtil.isNotBlank(sourceTenant), ExchangeAgreement::getSourceTenant, sourceTenant)
                .eq(StringUtil.isNotBlank(targetTenant), ExchangeAgreement::getTargetTenant, targetTenant)
                .eq(status != null, ExchangeAgreement::getStatus, status)
                .eq(ExchangeAgreement::getIsDeleted, 0)
                .orderByDesc(ExchangeAgreement::getCreateTime);
            return agreementMapper.selectList(q);
        });
    }

    @Override
    public ExchangeAgreement getAgreement(Long id) {
        final String actor = actorTenant();
        final boolean platformAdmin = PlatformAdminUtil.isPlatformAdmin();
        return inShared("exchange:getAgreement", () -> {
            ExchangeAgreement a = agreementMapper.selectById(id);
            if (a == null || Integer.valueOf(1).equals(a.getIsDeleted())) {
                return null;
            }
            if (!platformAdmin && !actor.equals(a.getSourceTenant()) && !actor.equals(a.getTargetTenant())) {
                throw new ServiceException("无权查看其它租户的交换协议");
            }
            return a;
        });
    }

    @Override
    public ExchangeRecord start(ExchangeAgreement agreement, String action, String payload, String traceId) {
        if (agreement == null || agreement.getId() == null) {
            throw new ServiceException("交换协议不存在，请先创建协议");
        }
        final String actor = actorTenant();
        return inSharedTransaction("exchange:start", () -> {
            ExchangeAgreement fresh = agreementMapper.selectById(agreement.getId());
            if (fresh == null || Integer.valueOf(1).equals(fresh.getIsDeleted())) {
                throw new ServiceException("交换协议不存在，请先创建协议");
            }
            if (!actor.equals(fresh.getSourceTenant())) {
                throw new ServiceException("仅源租户可发起交换");
            }
            if (!Integer.valueOf(2).equals(fresh.getStatus())) {
                throw new ServiceException("协议未生效");
            }
            String tid = StringUtil.isNotBlank(traceId) ? traceId : UUID.randomUUID().toString().replace("-", "");
            ExchangeRecord r = new ExchangeRecord();
            r.setId(nextId("blade_tenant_exchange_record"));
            r.setAgreementId(fresh.getId());
            r.setSourceTenant(fresh.getSourceTenant());
            r.setTargetTenant(fresh.getTargetTenant());
            r.setResourceType(fresh.getResourceType());
            r.setResourceRef(fresh.getResourceRef());
            r.setAction(action);
            r.setStatus(0);
            r.setPayload(payload);
            r.setRetryCount(0);
            r.setTraceId(tid);
            r.setOperatorId(SecureUtil.getUserId());
            r.setOperatorType("USER");
            r.setSource("EXCHANGE");
            r.setTenantId(fresh.getSourceTenant());
            r.setIsDeleted(0);
            recordMapper.insert(r);
            writeLog(r, "CREATE", null, 0, "发起交换 action=" + action);
            return r;
        });
    }

    @Override
    public ExchangeRecord transition(Long recordId, String action, String detail) {
        final String actor = actorTenant();
        return inSharedTransaction("exchange:transition", () -> {
            ExchangeRecord r = recordMapper.selectById(recordId);
            if (r == null || Integer.valueOf(1).equals(r.getIsDeleted())) {
                throw new ServiceException("交换记录不存在");
            }
            assertRecordParty(r, actor, "无权操作其它租户的交换记录");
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
            String errorMsg = "CONFIRM".equalsIgnoreCase(action) ? null : detail;
            r.setStatus(to);
            r.setErrorMsg(errorMsg);
            recordMapper.update(null, Wrappers.<ExchangeRecord>lambdaUpdate()
                .eq(ExchangeRecord::getId, r.getId())
                .set(ExchangeRecord::getStatus, to)
                .set(ExchangeRecord::getErrorMsg, errorMsg)
                .set(ExchangeRecord::getRetryCount, r.getRetryCount()));
            writeLog(r, action.toUpperCase(), from, to, detail);
            return r;
        });
    }

    @Override
    public List<ExchangeRecord> listRecords(String tenant, Long agreementId, Integer status) {
        final String actor = actorTenant();
        final boolean platformAdmin = PlatformAdminUtil.isPlatformAdmin();
        return inShared("exchange:listRecords", () -> {
            var q = Wrappers.<ExchangeRecord>lambdaQuery();
            if (!platformAdmin) {
                q.and(w -> w.eq(ExchangeRecord::getSourceTenant, actor)
                    .or().eq(ExchangeRecord::getTargetTenant, actor));
            }
            q.eq(StringUtil.isNotBlank(tenant), ExchangeRecord::getTenantId, tenant)
                .eq(agreementId != null, ExchangeRecord::getAgreementId, agreementId)
                .eq(status != null, ExchangeRecord::getStatus, status)
                .eq(ExchangeRecord::getIsDeleted, 0)
                .orderByDesc(ExchangeRecord::getCreateTime);
            return recordMapper.selectList(q);
        });
    }

    @Override
    public List<ExchangeLog> listLogs(Long recordId) {
        final String actor = actorTenant();
        final boolean platformAdmin = PlatformAdminUtil.isPlatformAdmin();
        return inShared("exchange:listLogs", () -> {
            ExchangeRecord r = recordMapper.selectById(recordId);
            if (r == null || Integer.valueOf(1).equals(r.getIsDeleted())) {
                throw new ServiceException("交换记录不存在");
            }
            if (!platformAdmin) {
                assertRecordParty(r, actor, "无权查看其它租户的交换日志");
            }
            return logMapper.selectList(Wrappers.<ExchangeLog>lambdaQuery()
                .eq(ExchangeLog::getRecordId, recordId)
                .orderByAsc(ExchangeLog::getCreateTime));
        });
    }

    @Override
    public List<Map<String, Object>> trace(String traceId) {
        if (StringUtil.isBlank(traceId)) {
            return java.util.Collections.emptyList();
        }
        final String actor = actorTenant();
        final boolean platformAdmin = PlatformAdminUtil.isPlatformAdmin();
        return inShared("exchange:trace", () -> {
            if (!platformAdmin) {
                List<Map<String, Object>> recs = jdbcTemplate.queryForList(
                    "SELECT DISTINCT source_tenant, target_tenant FROM blade_tenant_exchange_record WHERE trace_id=?",
                    traceId);
                boolean allowed = recs.stream().anyMatch(m ->
                    actor.equals(String.valueOf(m.get("source_tenant")))
                        || actor.equals(String.valueOf(m.get("target_tenant"))));
                if (!allowed && recs.isEmpty()) {
                    List<String> logTenants = jdbcTemplate.queryForList(
                        "SELECT DISTINCT tenant_id FROM blade_tenant_exchange_log WHERE trace_id=?", String.class, traceId);
                    allowed = logTenants.stream().anyMatch(actor::equals);
                }
                if (!allowed && !recs.isEmpty()) {
                    throw new ServiceException("无权查看其它租户的交换追踪");
                }
                if (!allowed) {
                    throw new ServiceException("无权查看其它租户的交换追踪");
                }
            }
            return jdbcTemplate.queryForList(
                "SELECT step, from_status, to_status, operator_id, operator_type, source, create_time "
                    + "FROM blade_tenant_exchange_log WHERE trace_id=? ORDER BY create_time, id", traceId);
        });
    }

    @Override
    public String deliver(Long recordId) {
        final String actor = actorTenant();
        return inSharedTransaction("exchange:deliver", () -> {
            ExchangeRecord r = recordMapper.selectById(recordId);
            if (r == null || Integer.valueOf(1).equals(r.getIsDeleted())) {
                throw new ServiceException("交换记录不存在");
            }
            assertRecordParty(r, actor, "无权投递其它租户的交换记录");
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
            final Long newDataId = TenantUtil.use(targetTenant, () -> {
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

            Map<String, Object> mappingObj = new LinkedHashMap<>();
            mappingObj.put("sourceDataId", r.getResourceRef());
            mappingObj.put("targetDataId", newDataId);
            mappingObj.put("targetTenant", targetTenant);
            String mapping;
            try {
                mapping = OBJECT_MAPPER.writeValueAsString(mappingObj);
            } catch (Exception e) {
                throw new ServiceException("生成投递 ID 映射失败：" + e.getMessage());
            }
            r.setIdMapping(mapping);
            recordMapper.update(null, Wrappers.<ExchangeRecord>lambdaUpdate()
                .eq(ExchangeRecord::getId, r.getId())
                .set(ExchangeRecord::getIdMapping, mapping)
                .set(ExchangeRecord::getStatus, 2)
                .set(ExchangeRecord::getErrorMsg, null));
            writeLog(r, "DELIVER", 1, 2, "投递成功 targetDataId=" + newDataId);
            r.setStatus(2);
            log.info("[Exchange] 投递成功: record={} form={} targetTenant={} newDataId={}", recordId, formId, targetTenant, newDataId);
            return mapping;
        });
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

    private String actorTenant() {
        String tenant = SecureUtil.getTenantId();
        if (StringUtil.isBlank(tenant)) {
            throw new ServiceException("交换中心操作需要明确租户上下文");
        }
        return tenant.trim();
    }

    private static void assertRecordParty(ExchangeRecord r, String actor, String msg) {
        if (r == null || (!actor.equals(r.getSourceTenant()) && !actor.equals(r.getTargetTenant()))) {
            throw new ServiceException(msg);
        }
    }

    private static void require(boolean ok, String msg) {
        if (!ok) {
            throw new ServiceException("状态流转失败：" + msg);
        }
    }

    /** 在共享库 + 关闭自动租户行过滤的作用域内执行（交换三表为全局共享控制面）。 */
    private <R> R inShared(String reason, Supplier<R> supplier) {
        return TenantUtil.ignore(() -> TenantDataSourceRouter.useDefault(reason, supplier));
    }

    /** 事务必须在强制 default 作用域内开启，避免先绑定 platform_ds 连接。 */
    private <R> R inSharedTransaction(String reason, Supplier<R> supplier) {
        return inShared(reason, () -> transactionTemplate.execute(status -> supplier.get()));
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
