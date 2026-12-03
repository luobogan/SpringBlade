package org.springblade.workflow.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springblade.core.log.exception.ServiceException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TravelFinanceLedgerServiceTest {

	private static final long INST_ID = 9000000001L;

	private JdbcTemplate jdbc;
	private TravelFinanceLedgerService service;

	@BeforeEach
	void setUp() {
		DriverManagerDataSource ds = new DriverManagerDataSource(
			"jdbc:h2:mem:travel_finance_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
		jdbc = new JdbcTemplate(ds);
		createSchema();
		service = new TravelFinanceLedgerService(jdbc, null);
	}

	@Test
	void fiveMechanismsShouldWorkEndToEnd() {
		// 0. 节点后操作可直接初始化验收台账
		String initResult = service.apply(INST_ID, "Task_Create", TravelFinanceLedgerService.OP_INIT,
			params("applyNo", "TRIP-001", "reimburseNo", "BX-001", "clientTotal", "9999.00",
				"paymentMode", "FINANCE", "actorId", "676", "deptId", "2000000003",
				"companyId", "COMPANY-1", "bookId", "BOOK-1",
				"items", "[{\"itemKey\":\"transport\",\"itemName\":\"交通费\",\"amount\":\"600.00\"},"
					+ "{\"itemKey\":\"hotel\",\"itemName\":\"住宿费\",\"amount\":\"400.00\"}]"),
			new LinkedHashMap<>(), 676L);
		assertEquals("init ok: 1", initResult);
		long reimburseId = 1L;

		// 1. 后端重算：客户端传 9999，权威金额按明细得到 1000
		service.apply(INST_ID, "Task_Submit", TravelFinanceLedgerService.OP_RECALC,
			params("targetStatus", "SUBMITTED"), new LinkedHashMap<>(), 676L);
		assertEquals(money("1000.00"), money(service.snapshot(INST_ID).get("claim_amount")));

		// 2. 同源幂等：重复交接复用同一财务单
		String first = service.apply(INST_ID, "Task_Deliver", TravelFinanceLedgerService.OP_DELIVER,
			new LinkedHashMap<>(), new LinkedHashMap<>(), 676L);
		String second = service.apply(INST_ID, "Task_Deliver", TravelFinanceLedgerService.OP_DELIVER,
			new LinkedHashMap<>(), new LinkedHashMap<>(), 676L);
		assertEquals("deliver ok: create FIN-1", first);
		assertEquals("deliver ok: reuse FIN-1", second);
		assertEquals(1, count("wf_travel_finance_receipt"));

		// 来源身份变化后再次交接必须拒绝
		jdbc.update("UPDATE wf_travel_finance_reimburse SET company_id='COMPANY-2' WHERE id=?", reimburseId);
		assertThrows(ServiceException.class, () -> service.apply(INST_ID, "Task_Deliver",
			TravelFinanceLedgerService.OP_DELIVER, new LinkedHashMap<>(), new LinkedHashMap<>(), 676L));
		jdbc.update("UPDATE wf_travel_finance_reimburse SET company_id='COMPANY-1' WHERE id=?", reimburseId);

		// 财务核准
		service.apply(INST_ID, "Task_FinReview", TravelFinanceLedgerService.OP_APPROVE,
			params("approvedAmount", "1000.00"), new LinkedHashMap<>(), 676L);

		// 3. 占用锁：600 + 400 可占用，第三笔超额被拒
		service.apply(INST_ID, "Task_PaymentDraft", TravelFinanceLedgerService.OP_RESERVE,
			params("paymentNo", "PAY-1", "amount", "600.00"), new LinkedHashMap<>(), 676L);
		service.apply(INST_ID, "Task_PaymentDraft", TravelFinanceLedgerService.OP_RESERVE,
			params("paymentNo", "PAY-2", "amount", "400.00"), new LinkedHashMap<>(), 676L);
		assertEquals(money("1000.00"), money(service.snapshot(INST_ID).get("occupied_amount")));
		assertThrows(ServiceException.class, () -> service.apply(INST_ID, "Task_PaymentDraft",
			TravelFinanceLedgerService.OP_RESERVE,
			params("paymentNo", "PAY-3", "amount", "1.00"), new LinkedHashMap<>(), 676L));

		// 4. 重复付款拒绝：重复确认不重复累加
		service.apply(INST_ID, "Task_Cashier", TravelFinanceLedgerService.OP_CONFIRM,
			params("paymentNo", "PAY-1"), new LinkedHashMap<>(), 676L);
		service.apply(INST_ID, "Task_Cashier", TravelFinanceLedgerService.OP_CONFIRM,
			params("paymentNo", "PAY-1"), new LinkedHashMap<>(), 676L);
		assertEquals(money("600.00"), money(service.snapshot(INST_ID).get("paid_amount")));

		service.apply(INST_ID, "Task_Cashier", TravelFinanceLedgerService.OP_CONFIRM,
			params("paymentNo", "PAY-2"), new LinkedHashMap<>(), 676L);

		// 5. 回查投影：已付 1000，占用 0，可继续付款 0
		service.apply(INST_ID, "Task_OaProgress", TravelFinanceLedgerService.OP_PROJECT,
			new LinkedHashMap<>(), new LinkedHashMap<>(), 676L);
		Map<String, Object> snap = service.snapshot(INST_ID);
		assertEquals(money("1000.00"), money(snap.get("paid_amount")));
		assertEquals(money("0.00"), money(snap.get("occupied_amount")));
		assertEquals(money("0.00"), money(snap.get("available_amount")));
		assertEquals("PAID", snap.get("status"));

		// 已确认付款不允许用普通补偿动作抹掉资金事实
		assertThrows(ServiceException.class, () -> service.apply(INST_ID, "Task_Compensate",
			TravelFinanceLedgerService.OP_COMPENSATE,
			params("paymentNo", "PAY-1"), new LinkedHashMap<>(), 676L));
	}

	@Test
	void draftPaymentCanBeCompensated() {
		long reimburseId = service.initReimburse(INST_ID, "TRIP-002", "BX-002",
			new BigDecimal("1000.00"), "FINANCE", 676L, 2000000003L, "COMPANY-1", "BOOK-1");
		service.addItem(reimburseId, "transport", "交通费", new BigDecimal("1000.00"));
		service.apply(INST_ID, "Task_Submit", TravelFinanceLedgerService.OP_RECALC,
			new LinkedHashMap<>(), new LinkedHashMap<>(), 676L);
		service.apply(INST_ID, "Task_Deliver", TravelFinanceLedgerService.OP_DELIVER,
			new LinkedHashMap<>(), new LinkedHashMap<>(), 676L);
		service.apply(INST_ID, "Task_FinReview", TravelFinanceLedgerService.OP_APPROVE,
			params("approvedAmount", "1000.00"), new LinkedHashMap<>(), 676L);
		service.apply(INST_ID, "Task_PaymentDraft", TravelFinanceLedgerService.OP_RESERVE,
			params("paymentNo", "PAY-9", "amount", "1000.00"), new LinkedHashMap<>(), 676L);
		assertEquals(money("1000.00"), money(service.snapshot(INST_ID).get("occupied_amount")));

		service.apply(INST_ID, "Task_Compensate", TravelFinanceLedgerService.OP_COMPENSATE,
			params("paymentNo", "PAY-9"), new LinkedHashMap<>(), 676L);

		Map<String, Object> snap = service.snapshot(INST_ID);
		assertEquals(money("0.00"), money(snap.get("occupied_amount")));
		assertEquals(money("1000.00"), money(snap.get("available_amount")));
		List<String> statuses = jdbc.queryForList(
			"SELECT status FROM wf_travel_finance_payment WHERE payment_no='PAY-9'", String.class);
		assertEquals(List.of("CANCELLED"), statuses);
		assertNotEquals(null, snap.get("verified_time"));
	}

	private void createSchema() {
		jdbc.execute("DROP TABLE IF EXISTS wf_travel_finance_event");
		jdbc.execute("DROP TABLE IF EXISTS wf_travel_finance_projection");
		jdbc.execute("DROP TABLE IF EXISTS wf_travel_finance_payment");
		jdbc.execute("DROP TABLE IF EXISTS wf_travel_finance_receipt");
		jdbc.execute("DROP TABLE IF EXISTS wf_travel_finance_item");
		jdbc.execute("DROP TABLE IF EXISTS wf_travel_finance_reimburse");
		jdbc.execute("CREATE TABLE wf_travel_finance_reimburse ("
			+ "id BIGINT AUTO_INCREMENT PRIMARY KEY, instance_id BIGINT NOT NULL, apply_no VARCHAR(64), "
			+ "reimburse_no VARCHAR(64), client_total DECIMAL(18,2), detail_total DECIMAL(18,2), "
			+ "claim_amount DECIMAL(18,2), approved_amount DECIMAL(18,2), paid_amount DECIMAL(18,2), "
			+ "occupied_amount DECIMAL(18,2), payment_mode VARCHAR(20), actor_id BIGINT, dept_id BIGINT, "
			+ "company_id VARCHAR(64), book_id VARCHAR(64), source_hash VARCHAR(64), finance_id VARCHAR(64), "
			+ "status VARCHAR(32), verified_time TIMESTAMP, create_time TIMESTAMP, update_time TIMESTAMP)");
		jdbc.execute("CREATE TABLE wf_travel_finance_item ("
			+ "id BIGINT AUTO_INCREMENT PRIMARY KEY, reimburse_id BIGINT, item_key VARCHAR(64), "
			+ "item_name VARCHAR(100), amount DECIMAL(18,2), create_time TIMESTAMP)");
		jdbc.execute("CREATE TABLE wf_travel_finance_receipt ("
			+ "id BIGINT AUTO_INCREMENT PRIMARY KEY, reimburse_id BIGINT, payload_hash VARCHAR(64), "
			+ "finance_id VARCHAR(64), actor_id BIGINT, dept_id BIGINT, company_id VARCHAR(64), "
			+ "book_id VARCHAR(64), status VARCHAR(32), create_time TIMESTAMP, update_time TIMESTAMP)");
		jdbc.execute("CREATE TABLE wf_travel_finance_payment ("
			+ "id BIGINT AUTO_INCREMENT PRIMARY KEY, payment_no VARCHAR(64), reimburse_id BIGINT, "
			+ "amount DECIMAL(18,2), status VARCHAR(16), idem_key VARCHAR(128), confirmed_time TIMESTAMP, "
			+ "remark VARCHAR(500), create_time TIMESTAMP, update_time TIMESTAMP)");
		jdbc.execute("CREATE TABLE wf_travel_finance_projection ("
			+ "reimburse_id BIGINT PRIMARY KEY, approved_amount DECIMAL(18,2), paid_amount DECIMAL(18,2), "
			+ "occupied_amount DECIMAL(18,2), available_amount DECIMAL(18,2), verified_time TIMESTAMP, "
			+ "update_time TIMESTAMP)");
		jdbc.execute("CREATE TABLE wf_travel_finance_event ("
			+ "id BIGINT AUTO_INCREMENT PRIMARY KEY, instance_id BIGINT, node_key VARCHAR(64), op VARCHAR(32), "
			+ "idem_key VARCHAR(160), status VARCHAR(16), detail VARCHAR(1000), create_time TIMESTAMP)");
	}

	private int count(String table) {
		Integer n = jdbc.queryForObject("SELECT COUNT(1) FROM " + table, Integer.class);
		return n == null ? 0 : n;
	}

	private Map<String, Object> params(Object... kv) {
		Map<String, Object> map = new LinkedHashMap<>();
		for (int i = 0; i < kv.length; i += 2) {
			map.put(String.valueOf(kv[i]), kv[i + 1]);
		}
		return map;
	}

	private BigDecimal money(Object v) {
		if (v == null) {
			return BigDecimal.ZERO.setScale(2);
		}
		if (v instanceof BigDecimal) {
			return ((BigDecimal) v).setScale(2);
		}
		return new BigDecimal(String.valueOf(v)).setScale(2);
	}
}
