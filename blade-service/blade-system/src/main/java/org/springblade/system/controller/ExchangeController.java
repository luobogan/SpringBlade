package org.springblade.system.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.AllArgsConstructor;
import org.springblade.core.boot.ctrl.BladeController;
import org.springblade.core.secure.annotation.PreAuth;
import org.springblade.core.tool.api.R;
import org.springblade.core.tool.constant.RoleConstant;
import org.springblade.system.entity.ExchangeAgreement;
import org.springblade.system.entity.ExchangeLog;
import org.springblade.system.entity.ExchangeRecord;
import org.springblade.system.service.IExchangeService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 跨租户交换中心（T5-1/T5-2）。
 */
@RestController
@RequestMapping("blade-exchange")
@AllArgsConstructor
@Tag(name = "跨租户交换中心", description = "协议+记录+审计日志，跨租户操作经此中转")
public class ExchangeController extends BladeController {

    private final IExchangeService exchangeService;

    @PostMapping("/agreement")
    @Operation(summary = "创建交换协议（幂等）")
    @PreAuth(RoleConstant.HAS_ROLE_ADMIN)
    public R<ExchangeAgreement> createAgreement(@RequestBody ExchangeAgreement agreement) {
        return R.data(exchangeService.createAgreement(agreement));
    }

    @GetMapping("/agreements")
    @Operation(summary = "协议列表")
    @PreAuth("hasAuth()")
    public R<List<ExchangeAgreement>> listAgreements(
        @RequestParam(required = false) String sourceTenant,
        @RequestParam(required = false) String targetTenant,
        @RequestParam(required = false) Integer status) {
        return R.data(exchangeService.listAgreements(sourceTenant, targetTenant, status));
    }

    @PostMapping("/start")
    @Operation(summary = "发起交换")
    @PreAuth(RoleConstant.HAS_ROLE_ADMIN)
    public R<ExchangeRecord> start(
        @RequestParam Long agreementId,
        @RequestParam(required = false, defaultValue = "PUSH") String action,
        @RequestParam(required = false) String payload,
        @RequestParam(required = false) String traceId) {
        return R.data(exchangeService.start(exchangeService.getAgreement(agreementId), action, payload, traceId));
    }

    @PostMapping("/transition/{recordId}")
    @Operation(summary = "状态流转 DELIVER/CONFIRM/REJECT/WITHDRAW/RETRY")
    @PreAuth(RoleConstant.HAS_ROLE_ADMIN)
    public R<ExchangeRecord> transition(
        @PathVariable Long recordId,
        @RequestParam String action,
        @RequestParam(required = false) String detail) {
        return R.data(exchangeService.transition(recordId, action, detail));
    }

    @GetMapping("/records")
    @Operation(summary = "交换记录列表")
    @PreAuth("hasAuth()")
    public R<List<ExchangeRecord>> listRecords(
        @RequestParam(required = false) String tenant,
        @RequestParam(required = false) Long agreementId,
        @RequestParam(required = false) Integer status) {
        return R.data(exchangeService.listRecords(tenant, agreementId, status));
    }

    @PostMapping("/deliver/{recordId}")
    @Operation(summary = "投递交换载荷到目标租户（生成新ID映射）")
    @PreAuth(RoleConstant.HAS_ROLE_ADMIN)
    public R<String> deliver(@PathVariable Long recordId) {
        return R.data(exchangeService.deliver(recordId));
    }

    @GetMapping("/logs/{recordId}")
    @Operation(summary = "交换审计日志")
    @PreAuth("hasAuth()")
    public R<List<ExchangeLog>> listLogs(@PathVariable Long recordId) {
        return R.data(exchangeService.listLogs(recordId));
    }

    @GetMapping("/trace/{traceId}")
    @Operation(summary = "全链路追踪审计")
    @PreAuth("hasAuth()")
    public R<List<Map<String, Object>>> trace(@PathVariable String traceId) {
        return R.data(exchangeService.trace(traceId));
    }
}
