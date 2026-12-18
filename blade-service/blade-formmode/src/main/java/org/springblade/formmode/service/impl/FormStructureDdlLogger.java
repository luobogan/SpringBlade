package org.springblade.formmode.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.secure.BladeUser;
import org.springblade.core.secure.utils.AuthUtil;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 动态表 DDL 执行日志记录器。
 *
 * <p>MySQL 的 DDL 会隐式提交且无法随业务事务回滚，因此 DDL 与版本快照事务天然分离。
 * 本记录器把每次 DDL 执行的语句与结果写入 {@code form_structure_version_log}
 * （action=DDL_EXEC），供版本抽屉查询与故障对账。日志写入使用 REQUIRES_NEW 独立事务，
 * 保证外层事务回滚时 DDL 日志仍然保留。</p>
 */
@Slf4j
@Component
public class FormStructureDdlLogger {

	public static final String ACTION = "DDL_EXEC";

	private static final int SUMMARY_MAX = 500;
	private static final int DETAIL_MAX = 60000;
	private static final Pattern DETAIL_SUFFIX = Pattern.compile("_dt\\d+$");

	/** 批量 DDL（syncTableStructure 等）由调用方汇总记录，抑制单条原语重复记日志。 */
	private static final ThreadLocal<Boolean> SUPPRESS = ThreadLocal.withInitial(() -> Boolean.FALSE);

	private final JdbcTemplate jdbcTemplate;
	private final TransactionTemplate requiresNew;
	private final ObjectMapper objectMapper = new ObjectMapper();

	public FormStructureDdlLogger(JdbcTemplate jdbcTemplate, PlatformTransactionManager transactionManager) {
		this.jdbcTemplate = jdbcTemplate;
		this.requiresNew = new TransactionTemplate(transactionManager);
		this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	public static void beginBatch() {
		SUPPRESS.set(Boolean.TRUE);
	}

	public static void endBatch() {
		SUPPRESS.remove();
	}

	private boolean suppressed() {
		return Boolean.TRUE.equals(SUPPRESS.get());
	}

	/**
	 * 记录一次 DDL 执行。
	 *
	 * @param tableName  物理表名（用于反查所属表单，明细表会去掉 _dtN 后缀）
	 * @param summary    操作摘要
	 * @param statements 实际执行的 DDL 语句（可为空，但 error 非空时也会记录）
	 * @param success    是否成功
	 * @param error      失败原因（成功传 null）
	 */
	public void log(String tableName, String summary, List<String> statements, boolean success, String error) {
		if (suppressed()) {
			return;
		}
		writeLog(tableName, summary, statements, success, error);
	}

	/**
	 * 批量 DDL 的汇总记录：不受 {@link #beginBatch()} 抑制影响。
	 */
	public void logBatch(String tableName, String summary, List<String> statements, boolean success, String error) {
		writeLog(tableName, summary, statements, success, error);
	}

	private void writeLog(String tableName, String summary, List<String> statements, boolean success, String error) {
		if ((statements == null || statements.isEmpty()) && error == null) {
			return;
		}
		try {
			Map<String, Object> form = resolveForm(tableName);
			if (form == null) {
				log.debug("[formmode][DDL] 未找到表 {} 对应的表单，跳过 DDL 日志. summary={}", tableName, summary);
				return;
			}
			Long formId = form.get("id") instanceof Number ? ((Number) form.get("id")).longValue() : null;
			String tenantId = form.get("tenant_id") == null ? null : String.valueOf(form.get("tenant_id"));
			if (formId == null || tenantId == null || tenantId.isBlank()) {
				return;
			}
			String detailJson = buildDetail(statements, success, error);
			Long operatorId = currentUserId();
			String operatorName = currentUserName();
			requiresNew.executeWithoutResult(status -> jdbcTemplate.update(
				"INSERT INTO form_structure_version_log "
					+ "(form_id, version_id, version_no, action, change_summary, detail_json, "
					+ "operator_id, operator_name, tenant_id, create_time) "
					+ "VALUES (?, NULL, NULL, ?, ?, ?, ?, ?, ?, ?)",
				formId, ACTION, truncate(summary, SUMMARY_MAX), detailJson,
				operatorId, operatorName, tenantId, LocalDateTime.now()));
		} catch (Exception e) {
			// 日志记录失败不能影响 DDL 本身的结果
			log.warn("[formmode][DDL] 记录 DDL 执行日志失败 table={}, summary={}: {}", tableName, summary, e.getMessage());
		}
	}

	private Map<String, Object> resolveForm(String tableName) {
		if (tableName == null || tableName.isBlank()) {
			return null;
		}
		String main = DETAIL_SUFFIX.matcher(tableName.trim()).replaceFirst("");
		try {
			List<Map<String, Object>> rows = jdbcTemplate.queryForList(
				"SELECT id, tenant_id FROM workflow_bill WHERE table_name = ? AND is_deleted = 0 LIMIT 1", main);
			return rows.isEmpty() ? null : rows.get(0);
		} catch (Exception e) {
			return null;
		}
	}

	private String buildDetail(List<String> statements, boolean success, String error) {
		Map<String, Object> detail = new LinkedHashMap<>();
		detail.put("success", success);
		if (statements != null) {
			detail.put("statements", statements);
		}
		if (error != null) {
			detail.put("error", truncate(error, 1000));
		}
		String json = toJson(detail);
		if (json != null && json.length() > DETAIL_MAX) {
			detail.put("statements", "共 " + (statements == null ? 0 : statements.size()) + " 条 DDL，内容超长已截断");
			json = toJson(detail);
		}
		if (json != null && json.length() > DETAIL_MAX) {
			json = json.substring(0, DETAIL_MAX);
		}
		return json;
	}

	private String toJson(Object value) {
		try {
			return objectMapper.writeValueAsString(value);
		} catch (Exception e) {
			return null;
		}
	}

	private static String truncate(String value, int max) {
		if (value == null) {
			return null;
		}
		return value.length() <= max ? value : value.substring(0, max);
	}

	private Long currentUserId() {
		try {
			BladeUser user = AuthUtil.getUser();
			return user == null ? null : user.getUserId();
		} catch (Exception e) {
			return null;
		}
	}

	private String currentUserName() {
		try {
			BladeUser user = AuthUtil.getUser();
			return user == null ? "system" : user.getUserName();
		} catch (Exception e) {
			return "system";
		}
	}
}
