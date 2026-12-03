package org.springblade.workflow.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.core.tool.jackson.JsonUtil;
import org.springblade.workflow.entity.WfFormSnapshot;
import org.springblade.workflow.mapper.WfFormSnapshotMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.DigestUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 差旅业财联动的五项权威机制：后端重算 / 同源幂等 / 占用锁 / 重复付款拒绝 / 回查投影。
 *
 * <p>本类不做任何自动提交：所有方法都沿用调用方事务。节点后操作在
 * {@code WfTaskServiceImpl#doApprove} 的 {@code @Transactional} 内调用；规则失败抛
 * {@link ServiceException}，节点「流程异常处理」必须配为 {@code stop}，才能连同审批流转一起回滚。</p>
 *
 * <p>所有金额以 {@link BigDecimal} 计算并统一保留 2 位小数；客户端传入的总额只留痕，
 * 不作为付款或核准依据。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TravelFinanceLedgerService {

	public static final String OP_INIT = "init";
	public static final String OP_RECALC = "recalc";
	public static final String OP_DELIVER = "deliver";
	public static final String OP_APPROVE = "approve";
	public static final String OP_RESERVE = "reserve";
	public static final String OP_CONFIRM = "confirm";
	public static final String OP_CONFIRM_ALL = "confirmAll";
	public static final String OP_PROJECT = "project";
	public static final String OP_COMPENSATE = "compensate";

	private static final BigDecimal ZERO = new BigDecimal("0.00");
	private static final String FINANCE = "FINANCE";
	private static final String DRAFT = "DRAFT";
	private static final String CONFIRMED = "CONFIRMED";
	private static final String CANCELLED = "CANCELLED";

	private final JdbcTemplate jdbc;
	private final WfFormSnapshotMapper snapshotMapper;

	/**
	 * 自定义接口动作的统一入口。op 取自节点后操作脚本的覆盖参数。
	 */
	public String apply(Long instId, String nodeKey, String op,
	                    Map<String, Object> params, Map<String, Object> formData, Long operator) {
		if (instId == null) {
			throw new ServiceException("差旅业财联动缺少流程实例ID，无法执行：" + op);
		}
		Map<String, Object> p = params == null ? new LinkedHashMap<>() : params;
		Map<String, Object> f = formData == null ? new LinkedHashMap<>() : formData;
		String result;
		switch (op == null ? "" : op) {
			case OP_INIT:
				result = init(instId, nodeKey, p, f);
				break;
			case OP_RECALC:
				result = recalc(instId, nodeKey, p);
				break;
			case OP_DELIVER:
				result = deliver(instId, nodeKey, p);
				break;
			case OP_APPROVE:
				result = approve(instId, nodeKey, p);
				break;
			case OP_RESERVE:
				result = reserve(instId, nodeKey, p, f);
				break;
			case OP_CONFIRM:
				result = confirm(instId, nodeKey, p);
				break;
			case OP_CONFIRM_ALL:
				result = confirmAll(instId, nodeKey);
				break;
			case OP_PROJECT:
				result = project(instId, nodeKey, p);
				break;
			case OP_COMPENSATE:
				result = compensate(instId, nodeKey, p);
				break;
			default:
				throw new ServiceException("未知的差旅业财联动操作：" + op);
		}
		// 把权威台账金额同步回流程快照，供 BPMN 网关/前端表单读取。
		syncFromLedger(instId);
		return result;
	}

	/**
	 * 初始化验收台账。生产接入时应由 OA 报销提交服务在创建业务行时写入。
	 */
	public long initReimburse(Long instId, String applyNo, String reimburseNo, BigDecimal clientTotal,
	                          String paymentMode, Long actorId, Long deptId, String companyId, String bookId) {
		List<Long> ids = jdbc.query("SELECT id FROM wf_travel_finance_reimburse WHERE instance_id=?",
			(rs, n) -> rs.getLong(1), instId);
		if (!ids.isEmpty()) {
			return ids.get(0);
		}
		jdbc.update("INSERT INTO wf_travel_finance_reimburse "
				+ "(instance_id, apply_no, reimburse_no, client_total, detail_total, claim_amount, "
				+ "payment_mode, actor_id, dept_id, company_id, book_id, status) "
				+ "VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
			instId, nvl(applyNo), nvl(reimburseNo), money(clientTotal), ZERO, ZERO,
			nvl(paymentMode, FINANCE), actorId, deptId, nvl(companyId), nvl(bookId), DRAFT);
		return jdbc.queryForObject("SELECT id FROM wf_travel_finance_reimburse WHERE instance_id=?",
			Long.class, instId);
	}

	public void addItem(long reimburseId, String itemKey, String itemName, BigDecimal amount) {
		Integer count = jdbc.queryForObject(
			"SELECT COUNT(1) FROM wf_travel_finance_item WHERE reimburse_id=? AND item_key=?",
			Integer.class, reimburseId, itemKey);
		if (count != null && count > 0) {
			jdbc.update("UPDATE wf_travel_finance_item SET item_name=?, amount=? WHERE reimburse_id=? AND item_key=?",
				nvl(itemName), money(amount), reimburseId, itemKey);
			return;
		}
		jdbc.update("INSERT INTO wf_travel_finance_item (reimburse_id, item_key, item_name, amount) VALUES (?,?,?,?)",
			reimburseId, itemKey, nvl(itemName), money(amount));
	}

	/** 供接口/测试读取当前权威金额与投影。 */
	public Map<String, Object> snapshot(Long instId) {
		Map<String, Object> out = new LinkedHashMap<>();
		List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM wf_travel_finance_reimburse WHERE instance_id=?",
			instId);
		if (rows.isEmpty()) {
			throw new ServiceException("差旅业财联动台账未初始化，instId=" + instId);
		}
		out.putAll(rows.get(0));
		List<Map<String, Object>> projections = jdbc.queryForList(
			"SELECT * FROM wf_travel_finance_projection WHERE reimburse_id=?", rows.get(0).get("id"));
		if (!projections.isEmpty()) {
			out.putAll(projections.get(0));
		}
		return out;
	}

	/**
	 * 初始化验收台账：可由节点后操作直接调用，也可由 OA 报销提交服务调用 {@link #initReimburse}。
	 * items 参数形如：[{"itemKey":"transport","itemName":"交通费","amount":"600.00"}]。
	 */
	private String init(Long instId, String nodeKey, Map<String, Object> p, Map<String, Object> formData) {
		BigDecimal clientTotal = money(dec(firstNonNull(
			p.get("clientTotal"), formData.get("client_total"), formData.get("clientTotal"), formData.get("eeramt"))));
		long id = initReimburse(instId,
			nvl(firstNonNull(p.get("applyNo"), formData.get("apply_no"), formData.get("applyNo"))),
			nvl(firstNonNull(p.get("reimburseNo"), formData.get("reimburse_no"), formData.get("reimburseNo"))),
			clientTotal,
			nvl(firstNonNull(p.get("paymentMode"), formData.get("payment_mode"), formData.get("paymentMode")), FINANCE),
			parseLong(firstNonNull(p.get("actorId"), formData.get("actor_id"), formData.get("actorId"))),
			parseLong(firstNonNull(p.get("deptId"), formData.get("dept_id"), formData.get("deptId"))),
			nvl(firstNonNull(p.get("companyId"), formData.get("company_id"), formData.get("companyId"))),
			nvl(firstNonNull(p.get("bookId"), formData.get("book_id"), formData.get("bookId"))));
		Object detailRowsRaw = firstNonNull(p.get("detailRows"), formData.get("detailRows"));
		List<ItemRow> detailRows = parseDetailRows(detailRowsRaw);
		if (!detailRows.isEmpty()) {
			for (ItemRow item : detailRows) {
				addItem(id, item.itemKey, item.itemName, item.amount);
			}
			persistFormDetailRows(instId, detailRowsRaw);
		} else {
			Object itemsRaw = firstNonNull(p.get("items"), formData.get("items"));
			if (itemsRaw != null && !String.valueOf(itemsRaw).isBlank()) {
				for (Map<String, Object> item : parseItemList(String.valueOf(itemsRaw))) {
					addItem(id, nvl(item.get("itemKey")), nvl(item.get("itemName")), dec(item.get("amount")));
				}
			}
		}
		recordEvent(instId, nodeKey, OP_INIT, "reimburseId=" + id + ",client=" + clientTotal + ",detailRows=" + detailRows.size());
		return "init ok: " + id;
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> parseItemList(String json) {
		try {
			List<Map<String, Object>> list = JsonUtil.parse(json, List.class);
			return list == null ? new ArrayList<>() : list;
		} catch (Exception e) {
			throw new ServiceException("items 参数不是合法 JSON 数组：" + e.getMessage());
		}
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> toDetailRowsMap(Object raw) {
		if (raw == null) {
			return new LinkedHashMap<>();
		}
		if (raw instanceof String) {
			if (String.valueOf(raw).isBlank()) {
				return new LinkedHashMap<>();
			}
			Map<String, Object> m = JsonUtil.parse(String.valueOf(raw), Map.class);
			return m == null ? new LinkedHashMap<>() : m;
		}
		if (raw instanceof Map) {
			return (Map<String, Object>) raw;
		}
		return new LinkedHashMap<>();
	}

	private static List<ItemRow> parseDetailRows(Object raw) {
		List<ItemRow> out = new ArrayList<>();
		Map<String, Object> groups = toDetailRowsMap(raw);
		for (Map.Entry<String, Object> entry : groups.entrySet()) {
			String dt = entry.getKey();
			if (!dt.matches("\\d+")) {
				continue;
			}
			Object value = entry.getValue();
			if (!(value instanceof List)) {
				continue;
			}
			int index = 0;
			for (Object rowObj : (List<?>) value) {
				index++;
				if (!(rowObj instanceof Map)) {
					continue;
				}
				Map<?, ?> row = (Map<?, ?>) rowObj;
				String itemKey = nvl(firstNonNull(row.get("item_key"), row.get("itemKey"), "item_" + dt + "_" + index));
				String itemName = nvl(firstNonNull(row.get("item_name"), row.get("itemName"), itemKey));
				BigDecimal amount = money(dec(firstNonNull(row.get("amount"), row.get("amt"))));
				if (amount.compareTo(ZERO) > 0) {
					out.add(new ItemRow(itemKey, itemName, amount));
				}
			}
		}
		return out;
	}

	/** 把前端明细表所有行写入 formmode 物理明细表，供审批页回显。 */
	private void persistFormDetailRows(Long instId, Object raw) {
		Map<String, Object> groups = toDetailRowsMap(raw);
		if (groups.isEmpty()) {
			return;
		}
		List<Map<String, Object>> instRows = jdbc.queryForList(
			"SELECT form_id, data_id FROM wf_instance WHERE id=?", instId);
		if (instRows.isEmpty() || instRows.get(0).get("form_id") == null || instRows.get(0).get("data_id") == null) {
			return;
		}
		Long formId = ((Number) instRows.get(0).get("form_id")).longValue();
		Long dataId = ((Number) instRows.get(0).get("data_id")).longValue();
		List<Map<String, Object>> bills = jdbc.queryForList(
			"SELECT table_name FROM workflow_bill WHERE id=?", formId);
		if (bills.isEmpty() || bills.get(0).get("table_name") == null) {
			return;
		}
		String mainTable = String.valueOf(bills.get(0).get("table_name"));
		Timestamp now = new Timestamp(System.currentTimeMillis());
		for (Map.Entry<String, Object> entry : groups.entrySet()) {
			String dt = entry.getKey();
			if (!dt.matches("\\d+") || !(entry.getValue() instanceof List)) {
				continue;
			}
			String table = mainTable + "_dt" + dt;
			Integer exists = jdbc.queryForObject(
				"SELECT COUNT(1) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?",
				Integer.class, table);
			if (exists == null || exists == 0) {
				continue;
			}
			jdbc.update("DELETE FROM `" + table + "` WHERE main_id=?", dataId);
			for (Object rowObj : (List<?>) entry.getValue()) {
				if (!(rowObj instanceof Map)) {
					continue;
				}
				Map<?, ?> row = (Map<?, ?>) rowObj;
				String itemKey = nvl(firstNonNull(row.get("item_key"), row.get("itemKey")));
				String itemName = nvl(firstNonNull(row.get("item_name"), row.get("itemName")));
				BigDecimal amount = money(dec(firstNonNull(row.get("amount"), row.get("amt"))));
				if (itemKey.isEmpty() && itemName.isEmpty() && amount.compareTo(ZERO) == 0) {
					continue;
				}
				jdbc.update("INSERT INTO `" + table + "` "
						+ "(main_id,item_key,item_name,amount,create_time,update_time,tenant_id) "
						+ "VALUES (?,?,?,?,?,?,?)",
					dataId, itemKey, itemName, amount, now, now, "000000");
			}
		}
	}

	private static Long parseLong(Object v) {
		if (v == null || String.valueOf(v).isBlank()) {
			return null;
		}
		try {
			return Long.valueOf(String.valueOf(v).trim());
		} catch (NumberFormatException e) {
			return null;
		}
	}

	/**
	 * 机制一：后端重算。客户端传 9999 时，权威金额仍按明细行求和覆盖。
	 * 触发：报销提交/财务审核前的节点后操作。
	 */
	private String recalc(Long instId, String nodeKey, Map<String, Object> p) {
		ReimburseRow row = lockReimburse(instId);
		List<ItemRow> items = items(row.id);
		if (items.isEmpty()) {
			throw new ServiceException("后端重算失败：报销明细为空，禁止提交");
		}
		BigDecimal sum = ZERO;
		for (ItemRow item : items) {
			if (item.amount.compareTo(ZERO) <= 0) {
				throw new ServiceException("后端重算失败：明细【" + item.itemKey + "】金额必须大于 0");
			}
			sum = sum.add(item.amount);
		}
		sum = money(sum);
		String targetStatus = nvl(str(p.get("targetStatus")), "SUBMITTED");
		String hash = sourceHash(row, items);
		jdbc.update("UPDATE wf_travel_finance_reimburse SET detail_total=?, claim_amount=?, source_hash=?, status=?, update_time=CURRENT_TIMESTAMP WHERE id=?",
			sum, sum, hash, targetStatus, row.id);
		recordEvent(instId, nodeKey, OP_RECALC, "client=" + row.clientTotal + ",detail=" + sum);
		return "recalc ok: " + sum;
	}

	/**
	 * 机制二：同源幂等。同一报销来源重复交接只复用原财务单；来源身份/摘要变化则拒绝。
	 * 触发：OA 交接财务的节点后操作。
	 */
	private String deliver(Long instId, String nodeKey, Map<String, Object> p) {
		ReimburseRow row = lockReimburse(instId);
		if (!FINANCE.equalsIgnoreCase(row.paymentMode)) {
			return "deliver skip: paymentMode=" + row.paymentMode;
		}
		if (!"SUBMITTED".equals(row.status) && !"FINANCE_RECEIVED".equals(row.status)) {
			throw new ServiceException("同源交接失败：报销来源状态不允许交接，当前状态=" + row.status);
		}
		List<ItemRow> items = items(row.id);
		String hash = sourceHash(row, items);
		List<ReceiptRow> exists = jdbc.query(
			"SELECT id, payload_hash, finance_id FROM wf_travel_finance_receipt WHERE reimburse_id=? FOR UPDATE",
			(this::receiptRow), row.id);
		if (!exists.isEmpty()) {
			ReceiptRow receipt = exists.get(0);
			if (!hash.equals(receipt.payloadHash)) {
				throw new ServiceException("同源冲突：交接内容与原报销来源不一致，拒绝创建新财务单");
			}
			jdbc.update("UPDATE wf_travel_finance_reimburse SET finance_id=?, source_hash=?, status='FINANCE_RECEIVED', update_time=CURRENT_TIMESTAMP WHERE id=?",
				receipt.financeId, hash, row.id);
			recordEvent(instId, nodeKey, OP_DELIVER, "reuse=" + receipt.financeId);
			return "deliver ok: reuse " + receipt.financeId;
		}
		String financeId = "FIN-" + row.id;
		jdbc.update("INSERT INTO wf_travel_finance_receipt "
				+ "(reimburse_id, payload_hash, finance_id, actor_id, dept_id, company_id, book_id, status) "
				+ "VALUES (?,?,?,?,?,?,?,?)",
			row.id, hash, financeId, row.actorId, row.deptId, row.companyId, row.bookId, "CREATED");
		jdbc.update("UPDATE wf_travel_finance_reimburse SET finance_id=?, source_hash=?, status='FINANCE_RECEIVED', update_time=CURRENT_TIMESTAMP WHERE id=?",
			financeId, hash, row.id);
		recordEvent(instId, nodeKey, OP_DELIVER, "create=" + financeId);
		return "deliver ok: create " + financeId;
	}

	/**
	 * 财务核准：核准金额不得超过后端重算后的申请金额。
	 */
	private String approve(Long instId, String nodeKey, Map<String, Object> p) {
		ReimburseRow row = lockReimburse(instId);
		Integer receiptCount = jdbc.queryForObject(
			"SELECT COUNT(1) FROM wf_travel_finance_receipt WHERE reimburse_id=?", Integer.class, row.id);
		if (receiptCount == null || receiptCount == 0) {
			throw new ServiceException("财务核准失败：未找到同源财务收件记录");
		}
		BigDecimal approved = p.containsKey("approvedAmount") ? dec(p.get("approvedAmount")) : row.claimAmount;
		approved = money(approved);
		if (approved.compareTo(ZERO) <= 0 || approved.compareTo(row.claimAmount) > 0) {
			throw new ServiceException("财务核准失败：核准金额必须大于 0 且不得超过后端重算金额");
		}
		jdbc.update("UPDATE wf_travel_finance_reimburse SET approved_amount=?, status='APPROVED', update_time=CURRENT_TIMESTAMP WHERE id=?",
			approved, row.id);
		jdbc.update("UPDATE wf_travel_finance_receipt SET status='APPROVED', update_time=CURRENT_TIMESTAMP WHERE reimburse_id=?",
			row.id);
		projectInternal(instId, nodeKey, row.id, approved);
		recordEvent(instId, nodeKey, OP_APPROVE, "approved=" + approved);
		return "approve ok: " + approved;
	}

	/**
	 * 机制三：占用锁。同一来源多行付款先聚合再校验，并排除当前付款单自身。
	 * 触发：出纳保存付款草稿的节点后操作。
	 */
	private String reserve(Long instId, String nodeKey, Map<String, Object> p, Map<String, Object> formData) {
		ReimburseRow row = lockReimburse(instId);
		if (!"APPROVED".equals(row.status) && !"PARTIALLY_PAID".equals(row.status)) {
			throw new ServiceException("付款占用失败：报销来源尚未核准，当前状态=" + row.status);
		}
		BigDecimal amount = money(dec(firstNonNull(p.get("amount"), formData.get("payamt"), formData.get("paymentAmount"))));
		if (amount.compareTo(ZERO) <= 0) {
			throw new ServiceException("付款占用失败：付款金额必须大于 0");
		}
		String paymentNo = nvl(str(p.get("paymentNo")));
		String idemKey = nvl(str(p.get("idemKey")), paymentNo);
		if (paymentNo.isEmpty()) {
			Integer seq = jdbc.queryForObject(
				"SELECT COUNT(1)+1 FROM wf_travel_finance_payment WHERE reimburse_id=?", Integer.class, row.id);
			paymentNo = "PAY-" + instId + "-" + (seq == null ? 1 : seq);
		}
		List<PaymentRow> old = payments(paymentNo);
		if (!old.isEmpty()) {
			PaymentRow payment = old.get(0);
			if (money(payment.amount).compareTo(amount) != 0 || CANCELLED.equals(payment.status)) {
				throw new ServiceException("付款单号已存在且金额/状态不一致：" + paymentNo);
			}
			recordEvent(instId, nodeKey, OP_RESERVE, "reuse=" + paymentNo);
			return "reserve ok: reuse " + paymentNo;
		}
		BigDecimal occupied = sumDraft(row.id, paymentNo);
		BigDecimal available = money(row.approvedAmount.subtract(row.paidAmount).subtract(occupied));
		if (available.compareTo(ZERO) <= 0 || amount.compareTo(available) > 0) {
			throw new ServiceException("付款占用失败：超出可继续付款额度，可付=" + available + "，申请=" + amount);
		}
		jdbc.update("INSERT INTO wf_travel_finance_payment "
				+ "(payment_no, reimburse_id, amount, status, idem_key, remark) VALUES (?,?,?,?,?,?)",
			paymentNo, row.id, amount, DRAFT, idemKey, nvl(str(p.get("remark"))));
		jdbc.update("UPDATE wf_travel_finance_reimburse SET occupied_amount=?, update_time=CURRENT_TIMESTAMP WHERE id=?",
			money(sumDraft(row.id, null)), row.id);
		projectInternal(instId, nodeKey, row.id, row.approvedAmount);
		recordEvent(instId, nodeKey, OP_RESERVE, "paymentNo=" + paymentNo + ",amount=" + amount);
		return "reserve ok: " + paymentNo + " " + amount;
	}

	/**
	 * 机制四：重复付款拒绝。先锁付款单本身，再锁来源；已确认付款重复确认直接幂等返回，
	 * 已取消付款再确认则拒绝。已确认付款不允许用普通回调撤销。
	 */
	private String confirm(Long instId, String nodeKey, Map<String, Object> p) {
		String paymentNo = nvl(str(p.get("paymentNo")));
		if (paymentNo.isEmpty()) {
			throw new ServiceException("付款确认失败：缺少 paymentNo");
		}
		List<PaymentRow> locked = jdbc.query(
			"SELECT id, payment_no, reimburse_id, amount, status FROM wf_travel_finance_payment WHERE payment_no=? FOR UPDATE",
			(this::paymentRow), paymentNo);
		if (locked.isEmpty()) {
			throw new ServiceException("付款确认失败：付款单不存在，" + paymentNo);
		}
		PaymentRow payment = locked.get(0);
		if (CONFIRMED.equals(payment.status)) {
			recordEvent(instId, nodeKey, OP_CONFIRM, "idempotent=" + paymentNo);
			return "confirm ok: idempotent " + paymentNo;
		}
		if (CANCELLED.equals(payment.status)) {
			throw new ServiceException("重复付款拒绝：付款单已取消，" + paymentNo);
		}
		ReimburseRow row = lockReimburse(instId);
		if (row.id != payment.reimburseId) {
			throw new ServiceException("付款确认失败：付款单不属于当前报销来源");
		}
		BigDecimal amount = money(payment.amount);
		BigDecimal occupied = sumDraft(row.id, paymentNo);
		BigDecimal available = money(row.approvedAmount.subtract(row.paidAmount).subtract(occupied));
		if (amount.compareTo(ZERO) <= 0 || amount.compareTo(available) > 0) {
			throw new ServiceException("重复付款拒绝：超出可继续付款额度，可付=" + available + "，本笔=" + amount);
		}
		jdbc.update("UPDATE wf_travel_finance_payment SET status='CONFIRMED', confirmed_time=CURRENT_TIMESTAMP, update_time=CURRENT_TIMESTAMP WHERE id=?",
			payment.id);
		BigDecimal paid = money(row.paidAmount.add(amount));
		String status = paid.compareTo(row.approvedAmount) >= 0 ? "PAID" : "PARTIALLY_PAID";
		jdbc.update("UPDATE wf_travel_finance_reimburse SET paid_amount=?, occupied_amount=?, status=?, update_time=CURRENT_TIMESTAMP WHERE id=?",
			paid, money(sumDraft(row.id, null)), status, row.id);
		projectInternal(instId, nodeKey, row.id, row.approvedAmount);
		recordEvent(instId, nodeKey, OP_CONFIRM, "paymentNo=" + paymentNo + ",amount=" + amount);
		return "confirm ok: " + paymentNo + " " + amount;
	}

	/**
	 * 确认当前实例全部 DRAFT 付款单，避免模板里写死 payment_no。
	 * 每笔仍走 {@link #confirm(Long, String, Map)} 的锁单、额度复核与重复付款拒绝逻辑。
	 */
	private String confirmAll(Long instId, String nodeKey) {
		ReimburseRow row = lockReimburse(instId);
		List<String> paymentNos = jdbc.queryForList(
			"SELECT payment_no FROM wf_travel_finance_payment WHERE reimburse_id=? AND status='DRAFT' ORDER BY id",
			String.class, row.id);
		if (paymentNos.isEmpty()) {
			throw new ServiceException("确认付款失败：没有待确认的付款单");
		}
		for (String paymentNo : paymentNos) {
			Map<String, Object> single = new LinkedHashMap<>();
			single.put("paymentNo", paymentNo);
			confirm(instId, nodeKey, single);
		}
		recordEvent(instId, nodeKey, OP_CONFIRM_ALL, "confirmed=" + paymentNos.size());
		return "confirmAll ok: " + paymentNos.size();
	}

	/**
	 * 机制五：回查投影。已付、占用、可继续付款均从付款事实重新聚合，不读客户端字段。
	 */
	private String project(Long instId, String nodeKey, Map<String, Object> p) {
		ReimburseRow row = lockReimburse(instId);
		projectInternal(instId, nodeKey, row.id, row.approvedAmount);
		return "project ok";
	}

	private void projectInternal(Long instId, String nodeKey, long reimburseId, BigDecimal approved) {
		BigDecimal paid = sumByStatus(reimburseId, CONFIRMED);
		BigDecimal occupied = sumByStatus(reimburseId, DRAFT);
		BigDecimal available = money(approved.subtract(paid).subtract(occupied)).max(ZERO);
		Timestamp now = new Timestamp(System.currentTimeMillis());
		Integer updated = jdbc.update("UPDATE wf_travel_finance_projection SET approved_amount=?, paid_amount=?, occupied_amount=?, available_amount=?, verified_time=?, update_time=CURRENT_TIMESTAMP WHERE reimburse_id=?",
			money(approved), money(paid), money(occupied), available, now, reimburseId);
		if (updated == null || updated == 0) {
			jdbc.update("INSERT INTO wf_travel_finance_projection "
					+ "(reimburse_id, approved_amount, paid_amount, occupied_amount, available_amount, verified_time) "
					+ "VALUES (?,?,?,?,?,?)",
				reimburseId, money(approved), money(paid), money(occupied), available, now);
		}
		recordEvent(instId, nodeKey, OP_PROJECT, "paid=" + paid + ",occupied=" + occupied + ",available=" + available);
	}

	/**
	 * 补偿：仅草稿付款可直接取消并重算投影；已确认付款必须通过退款/冲销流程处理，
	 * 不允许普通回调直接抹掉资金事实。
	 */
	private String compensate(Long instId, String nodeKey, Map<String, Object> p) {
		String paymentNo = nvl(str(p.get("paymentNo")));
		if (paymentNo.isEmpty()) {
			throw new ServiceException("补偿失败：缺少 paymentNo");
		}
		List<PaymentRow> rows = payments(paymentNo);
		if (rows.isEmpty()) {
			throw new ServiceException("补偿失败：付款单不存在，" + paymentNo);
		}
		PaymentRow payment = rows.get(0);
		if (CONFIRMED.equals(payment.status)) {
			throw new ServiceException("已确认付款不允许直接回滚，请走退款/冲销流程：" + paymentNo);
		}
		jdbc.update("UPDATE wf_travel_finance_payment SET status='CANCELLED', update_time=CURRENT_TIMESTAMP WHERE id=?",
			payment.id);
		ReimburseRow row = lockReimburse(instId);
		jdbc.update("UPDATE wf_travel_finance_reimburse SET occupied_amount=?, update_time=CURRENT_TIMESTAMP WHERE id=?",
			money(sumDraft(row.id, null)), row.id);
		projectInternal(instId, nodeKey, row.id, row.approvedAmount);
		jdbc.update("UPDATE wf_travel_finance_event SET status='COMPENSATED' WHERE op IN (?,?) AND idem_key LIKE ?",
			OP_RESERVE, OP_PROJECT, "%" + paymentNo + "%");
		recordEvent(instId, nodeKey, OP_COMPENSATE, "cancel=" + paymentNo);
		return "compensate ok: " + paymentNo;
	}

	// ------------------------------ 内部读取与工具 ------------------------------

	private ReimburseRow lockReimburse(Long instId) {
		List<ReimburseRow> rows = jdbc.query(
			"SELECT id, instance_id, apply_no, reimburse_no, client_total, detail_total, claim_amount, "
				+ "approved_amount, paid_amount, occupied_amount, payment_mode, actor_id, dept_id, company_id, book_id, "
				+ "source_hash, finance_id, status FROM wf_travel_finance_reimburse WHERE instance_id=? FOR UPDATE",
			(this::reimburseRow), instId);
		if (rows.isEmpty()) {
			throw new ServiceException("差旅业财联动台账未初始化，instId=" + instId);
		}
		return rows.get(0);
	}

	private ReimburseRow reimburseRow(ResultSet rs, int rowNum) throws SQLException {
		ReimburseRow r = new ReimburseRow();
		r.id = rs.getLong("id");
		r.instanceId = rs.getLong("instance_id");
		r.applyNo = rs.getString("apply_no");
		r.reimburseNo = rs.getString("reimburse_no");
		r.clientTotal = money(rs.getBigDecimal("client_total"));
		r.detailTotal = money(rs.getBigDecimal("detail_total"));
		r.claimAmount = money(rs.getBigDecimal("claim_amount"));
		r.approvedAmount = money(rs.getBigDecimal("approved_amount"));
		r.paidAmount = money(rs.getBigDecimal("paid_amount"));
		r.occupiedAmount = money(rs.getBigDecimal("occupied_amount"));
		r.paymentMode = rs.getString("payment_mode");
		r.actorId = (Long) rs.getObject("actor_id");
		r.deptId = (Long) rs.getObject("dept_id");
		r.companyId = rs.getString("company_id");
		r.bookId = rs.getString("book_id");
		r.sourceHash = rs.getString("source_hash");
		r.financeId = rs.getString("finance_id");
		r.status = rs.getString("status");
		return r;
	}

	private List<ItemRow> items(long reimburseId) {
		return jdbc.query("SELECT item_key, item_name, amount FROM wf_travel_finance_item WHERE reimburse_id=? ORDER BY item_key",
			(rs, n) -> new ItemRow(rs.getString("item_key"), rs.getString("item_name"),
				money(rs.getBigDecimal("amount"))), reimburseId);
	}

	private ReceiptRow receiptRow(ResultSet rs, int rowNum) throws SQLException {
		ReceiptRow r = new ReceiptRow();
		r.id = rs.getLong("id");
		r.payloadHash = rs.getString("payload_hash");
		r.financeId = rs.getString("finance_id");
		return r;
	}

	private PaymentRow paymentRow(ResultSet rs, int rowNum) throws SQLException {
		PaymentRow p = new PaymentRow();
		p.id = rs.getLong("id");
		p.paymentNo = rs.getString("payment_no");
		p.reimburseId = rs.getLong("reimburse_id");
		p.amount = money(rs.getBigDecimal("amount"));
		p.status = rs.getString("status");
		return p;
	}

	private List<PaymentRow> payments(String paymentNo) {
		return jdbc.query("SELECT id, payment_no, reimburse_id, amount, status FROM wf_travel_finance_payment WHERE payment_no=? FOR UPDATE",
			(this::paymentRow), paymentNo);
	}

	private BigDecimal sumDraft(long reimburseId, String excludePaymentNo) {
		String sql = "SELECT COALESCE(SUM(amount),0) FROM wf_travel_finance_payment WHERE reimburse_id=? AND status='DRAFT'";
		Object[] args = excludePaymentNo == null || excludePaymentNo.isEmpty()
			? new Object[]{reimburseId}
			: new Object[]{reimburseId, excludePaymentNo};
		if (excludePaymentNo != null && !excludePaymentNo.isEmpty()) {
			sql += " AND payment_no<>?";
		}
		BigDecimal v = jdbc.queryForObject(sql, BigDecimal.class, args);
		return money(v);
	}

	private BigDecimal sumByStatus(long reimburseId, String status) {
		BigDecimal v = jdbc.queryForObject(
			"SELECT COALESCE(SUM(amount),0) FROM wf_travel_finance_payment WHERE reimburse_id=? AND status=?",
			BigDecimal.class, reimburseId, status);
		return money(v);
	}

	private String sourceHash(ReimburseRow row, List<ItemRow> items) {
		StringBuilder sb = new StringBuilder();
		sb.append(row.applyNo).append('|').append(row.reimburseNo).append('|')
			.append(row.paymentMode).append('|').append(nvl(row.actorId)).append('|')
			.append(nvl(row.deptId)).append('|').append(nvl(row.companyId)).append('|')
			.append(money(row.clientTotal)).append('|').append(money(row.claimAmount));
		for (ItemRow item : items) {
			sb.append('|').append(item.itemKey).append(':').append(money(item.amount));
		}
		return DigestUtils.md5DigestAsHex(sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
	}

	/**
	 * 将权威台账金额同步回最新表单快照，供 BPMN 网关与前端表单读取。
	 * 没有快照时仅告警，不阻断业务规则；有快照但同步失败时抛出，保证流程与台账一致。
	 */
	private void syncFromLedger(Long instId) {
		if (snapshotMapper == null || instId == null) {
			return;
		}
		ReimburseRow row;
		try {
			List<ReimburseRow> rows = jdbc.query(
				"SELECT id, instance_id, apply_no, reimburse_no, client_total, detail_total, claim_amount, "
					+ "approved_amount, paid_amount, occupied_amount, payment_mode, actor_id, dept_id, company_id, book_id, "
					+ "source_hash, finance_id, status FROM wf_travel_finance_reimburse WHERE instance_id=?",
				(this::reimburseRow), instId);
			if (rows.isEmpty()) {
				return;
			}
			row = rows.get(0);
		} catch (Exception e) {
			log.warn("[差旅业财联动] 读取台账用于快照同步失败，忽略. instId={}, {}", instId, e.getMessage());
			return;
		}
		BigDecimal paid = sumByStatus(row.id, CONFIRMED);
		BigDecimal occupied = sumByStatus(row.id, DRAFT);
		BigDecimal available = money(row.approvedAmount.subtract(paid).subtract(occupied)).max(ZERO);
		Map<String, Object> values = new LinkedHashMap<>();
		values.put("apply_no", nvl(row.applyNo));
		values.put("reimburse_no", nvl(row.reimburseNo));
		values.put("payment_mode", nvl(row.paymentMode));
		values.put("finance_id", nvl(row.financeId));
		values.put("status", nvl(row.status));
		values.put("client_total", money(row.clientTotal));
		values.put("detail_total", money(row.detailTotal));
		values.put("claim_amount", money(row.claimAmount));
		values.put("approved_amount", money(row.approvedAmount));
		values.put("paid_amount", money(paid));
		values.put("occupied_amount", money(occupied));
		values.put("available_amount", available);
		values.put("source_hash", nvl(row.sourceHash));
		try {
			WfFormSnapshot snap = snapshotMapper.selectOne(Wrappers.<WfFormSnapshot>lambdaQuery()
				.eq(WfFormSnapshot::getInstId, instId)
				.orderByDesc(WfFormSnapshot::getId)
				.last("LIMIT 1"));
			if (snap == null || snap.getDataJson() == null || snap.getDataJson().isBlank()) {
				log.warn("[差旅业财联动] 实例无表单快照，跳过金额同步. instId={}", instId);
				return;
			}
			Map<String, Object> data = parseSnapshotData(snap.getDataJson());
			data.putAll(values);
			snap.setDataJson(JsonUtil.toJson(data));
			snapshotMapper.updateById(snap);
		} catch (Exception e) {
			throw new ServiceException("差旅业财联动金额同步回表单快照失败：" + e.getMessage());
		}
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> parseSnapshotData(String json) {
		Map<String, Object> data = JsonUtil.parse(json, Map.class);
		return data == null ? new LinkedHashMap<>() : new LinkedHashMap<>(data);
	}

	private void recordEvent(Long instId, String nodeKey, String op, String detail) {
		String idemKey = nvl(instId) + "|" + nvl(nodeKey) + "|" + op + "|" + detail;
		Integer count = jdbc.queryForObject(
			"SELECT COUNT(1) FROM wf_travel_finance_event WHERE op=? AND idem_key=?",
			Integer.class, op, idemKey);
		if (count != null && count > 0) {
			return;
		}
		jdbc.update("INSERT INTO wf_travel_finance_event (instance_id, node_key, op, idem_key, status, detail) VALUES (?,?,?,?,?,?)",
			instId, nvl(nodeKey), op, idemKey, "SUCCESS", detail);
	}

	private static Object firstNonNull(Object... values) {
		for (Object v : values) {
			if (v != null) {
				return v;
			}
		}
		return null;
	}

	private static String str(Object v) {
		return v == null ? null : String.valueOf(v);
	}

	private static String nvl(Object v) {
		return v == null ? "" : String.valueOf(v);
	}

	private static String nvl(Object v, String fallback) {
		String s = str(v);
		return s == null || s.isEmpty() ? fallback : s;
	}

	private static BigDecimal dec(Object v) {
		if (v == null) {
			return ZERO;
		}
		if (v instanceof BigDecimal) {
			return (BigDecimal) v;
		}
		String s = String.valueOf(v).trim();
		if (s.isEmpty()) {
			return ZERO;
		}
		try {
			return new BigDecimal(s);
		} catch (NumberFormatException e) {
			throw new ServiceException("金额格式非法：" + s);
		}
	}

	private static BigDecimal money(BigDecimal v) {
		return v == null ? ZERO : v.setScale(2, RoundingMode.HALF_UP);
	}

	private static final class ReimburseRow {
		private long id;
		private long instanceId;
		private String applyNo;
		private String reimburseNo;
		private BigDecimal clientTotal;
		private BigDecimal detailTotal;
		private BigDecimal claimAmount;
		private BigDecimal approvedAmount;
		private BigDecimal paidAmount;
		private BigDecimal occupiedAmount;
		private String paymentMode;
		private Long actorId;
		private Long deptId;
		private String companyId;
		private String bookId;
		private String sourceHash;
		private String financeId;
		private String status;
	}

	private static final class ItemRow {
		private final String itemKey;
		private final String itemName;
		private final BigDecimal amount;

		private ItemRow(String itemKey, String itemName, BigDecimal amount) {
			this.itemKey = itemKey;
			this.itemName = itemName;
			this.amount = amount;
		}
	}

	private static final class ReceiptRow {
		private long id;
		private String payloadHash;
		private String financeId;
	}

	private static final class PaymentRow {
		private long id;
		private String paymentNo;
		private long reimburseId;
		private BigDecimal amount;
		private String status;
	}
}
