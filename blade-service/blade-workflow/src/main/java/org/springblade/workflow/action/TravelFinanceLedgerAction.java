package org.springblade.workflow.action;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.workflow.dto.WfActionRequest;
import org.springblade.workflow.executor.NodeActionExecutor;
import org.springblade.workflow.service.TravelFinanceLedgerService;
import org.springblade.workflow.spi.IWfCustomAction;
import org.springframework.stereotype.Component;

/**
 * 节点后操作挂接动作：差旅业财联动五项机制。
 *
 * <p>注册方式见 {@code doc/sql/migration/V2026.12.02_009__travel_finance_ledger_demo.sql}，
 * action_key 固定为 {@code travel_finance_ledger}。节点后操作脚本示例：</p>
 *
 * <pre>
 * action:travel_finance_ledger|{"op":"init"}                 // 表单明细表自动进入 detailRows
 * action:travel_finance_ledger|{"op":"recalc"}
 * action:travel_finance_ledger|{"op":"deliver"}
 * action:travel_finance_ledger|{"op":"approve"}
 * action:travel_finance_ledger|{"op":"reserve","amount":"600.00"}
 * action:travel_finance_ledger|{"op":"reserve","amount":"400.00"}
 * action:travel_finance_ledger|{"op":"confirmAll"}          // 确认当前实例全部 DRAFT 付款
 * action:travel_finance_ledger|{"op":"project"}
 * action:travel_finance_ledger|{"op":"compensate","paymentNo":"PAY-..."}
 * </pre>
 *
 * <p><b>只允许挂在节点后操作（phase=post）</b>；节点前操作不允许产生资金事实。</p>
 *
 * <p>节点「流程异常处理」必须设置为 stop。stop 时本动作抛出的异常从
 * {@link NodeActionExecutor} 冒泡到 {@code WfTaskServiceImpl#doApprove} 的事务边界，
 * 连同本节点引擎推进、任务状态、台账写入一起回滚；continue 模式会吞掉异常，
 * 只能用 compensate 动作做草稿付款补偿，已确认付款必须走退款/冲销。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TravelFinanceLedgerAction implements IWfCustomAction {

	private final TravelFinanceLedgerService ledgerService;

	@Override
	public String execute(WfActionRequest request) {
		if (request == null) {
			throw new ServiceException("差旅业财联动动作上下文为空");
		}
		if (!NodeActionExecutor.PHASE_POST.equals(request.getPhase())) {
			throw new ServiceException("差旅业财联动动作只能挂在节点后操作，当前阶段=" + request.getPhase());
		}
		String op = request.getParams().get("op") == null
			? null : String.valueOf(request.getParams().get("op"));
		String result = ledgerService.apply(request.getInstId(), request.getNodeKey(), op,
			request.getParams(), request.getFormData(), request.getOperator());
		log.info("[差旅业财联动] nodeKey={}, op={}, result={}", request.getNodeKey(), op, result);
		return result;
	}
}
