package org.springblade.formmode.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.secure.BladeUser;
import org.springblade.core.secure.utils.AuthUtil;
import org.springblade.core.secure.utils.SecureUtil;
import org.springblade.formmode.entity.FieldDefinition;
import org.springblade.formmode.entity.FormStructureVersion;
import org.springblade.formmode.entity.FormStructureVersionLog;
import org.springblade.formmode.mapper.FormStructureVersionLogMapper;
import org.springblade.formmode.mapper.FormStructureVersionMapper;
import org.springblade.formmode.service.IDynamicTableService;
import org.springblade.formmode.service.IFormStructureVersionService;
import org.springblade.formmode.vo.FormFieldChangeVO;
import org.springblade.formmode.vo.FormFieldPropertyChangeVO;
import org.springblade.formmode.vo.FormStructureDiffEntryVO;
import org.springblade.formmode.vo.FormStructureDiffVO;
import org.springblade.formmode.vo.FormStructureLogVO;
import org.springblade.formmode.vo.FormStructureVersionVO;
import org.springframework.beans.BeanUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * 表单结构版本控制服务实现。
 *
 * <p>快照以 workflow_bill.id 为维度，覆盖表单基本属性、字段、选项、扩展、
 * 布局、明细表组、外键与索引。比较时剔除数据库代理主键与审计时间，
 * 并把 option/extend 的 fieldid 归一为字段名，避免字段删插导致误报差异。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FormStructureVersionServiceImpl implements IFormStructureVersionService {

	private static final Set<String> VOLATILE_KEYS = new HashSet<>(Arrays.asList(
		"id", "create_time", "update_time", "create_user", "update_user", "create_dept",
		"createdate", "createtime", "modifydate", "modifytime", "is_deleted"
	));

	private static final Set<String> LARGE_TEXT_KEYS = new HashSet<>(Arrays.asList(
		"layout_json", "layout_config", "structure_json", "selectitem", "expendattr", "showcondition"
	));

	private static final List<String> BASIC_COLUMNS = Arrays.asList(
		"form_name", "table_name", "form_type", "description", "status",
		"detail_table_count", "detailtablecount", "module_id"
	);

	/** 字段属性中文名（输出形式的一部分；未列出的属性原样输出数据库列名）。 */
	private static final Map<String, String> FIELD_PROPERTY_LABELS = new HashMap<>();
	static {
		FIELD_PROPERTY_LABELS.put("fieldname", "字段编码");
		FIELD_PROPERTY_LABELS.put("fieldlabel", "字段名称");
		FIELD_PROPERTY_LABELS.put("fielddbname", "数据库列名");
		FIELD_PROPERTY_LABELS.put("fieldhtmltype", "字段类型");
		FIELD_PROPERTY_LABELS.put("fieldtype", "字段细类");
		FIELD_PROPERTY_LABELS.put("fielddbtype", "数据库类型");
		FIELD_PROPERTY_LABELS.put("fieldlen", "字段长度");
		FIELD_PROPERTY_LABELS.put("decimaldigit", "小数位");
		FIELD_PROPERTY_LABELS.put("defaultvalue", "默认值");
		FIELD_PROPERTY_LABELS.put("browtype", "浏览按钮类型");
		FIELD_PROPERTY_LABELS.put("selectitem", "选项");
		FIELD_PROPERTY_LABELS.put("detailtable", "明细表序号");
		FIELD_PROPERTY_LABELS.put("ismain", "主表标记");
		FIELD_PROPERTY_LABELS.put("isnull", "允许为空");
		FIELD_PROPERTY_LABELS.put("uniquevalue", "唯一值");
		FIELD_PROPERTY_LABELS.put("isreadonly", "只读");
		FIELD_PROPERTY_LABELS.put("ismand", "必填");
		FIELD_PROPERTY_LABELS.put("dsorder", "显示顺序");
		FIELD_PROPERTY_LABELS.put("status", "状态");
	}

	private final FormStructureVersionMapper versionMapper;
	private final FormStructureVersionLogMapper logMapper;
	private final JdbcTemplate jdbcTemplate;
	private final IDynamicTableService dynamicTableService;

	private final ObjectMapper objectMapper = new ObjectMapper()
		.configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
		.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

	private final Map<String, Set<String>> columnCache = new ConcurrentHashMap<>();

	/**
	 * 一次「保存表单设置」会由前端逐字段调用多个接口；此时抑制字段级捕获，
	 * 全部保存完成后由前端统一调用 capture 接口生成单个版本。
	 */
	private static final ThreadLocal<Boolean> SKIP_CAPTURE = ThreadLocal.withInitial(() -> Boolean.FALSE);

	public static void setSkipCapture(boolean skip) {
		SKIP_CAPTURE.set(skip);
	}

	public static void clearSkipCapture() {
		SKIP_CAPTURE.remove();
	}

	private boolean skipCapture() {
		return Boolean.TRUE.equals(SKIP_CAPTURE.get());
	}

	// ------------------------------------------------------------------
	// 版本捕获
	// ------------------------------------------------------------------

	@Override
	public void capture(Long formId, String changeType, String summary) {
		captureInternal(formId, changeType, summary, false);
	}

	@Override
	public void captureForced(Long formId, String changeType, String summary) {
		captureInternal(formId, changeType, summary, true);
	}

	private void captureInternal(Long formId, String changeType, String summary, boolean forced) {
		if (formId == null || skipCapture()) {
			return;
		}
		try {
			// 表单归属校验：跨租户 formId 不允许捕获/读取结构快照
			String tenant = currentTenant();
			Long owned = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM workflow_bill WHERE id = ? AND tenant_id = ? AND is_deleted = 0",
				Long.class, formId, tenant);
			if (owned == null || owned == 0) {
				log.warn("[formmode][VERSION] 表单不存在或不属于当前租户，跳过版本捕获. formId={}, tenant={}",
					formId, tenant);
				return;
			}
			Map<String, Object> snapshot = buildSnapshot(formId);
			String json = objectMapper.writeValueAsString(snapshot);
			FormStructureVersion latest = latestVersion(formId);
			String currentFingerprint = fingerprint(json);
			if (!forced && latest != null && currentFingerprint.equals(fingerprint(latest.getStructureJson()))) {
				return;
			}

			// 根据与上一版本的快照差异生成字段级摘要，让版本列表/日志直接显示改了哪些字段
			String finalSummary = summary;
			List<FormFieldChangeVO> fieldChanges;
			if (latest != null) {
				List<FormStructureDiffEntryVO> entries = computeDiffEntries(latest.getStructureJson(), json);
				fieldChanges = computeFieldChanges(entries, latest.getStructureJson(), json);
				finalSummary = buildChangeSummary(summary, entries);
			} else {
				// 首个版本没有可对比的上一版：全部字段都算新增
				fieldChanges = computeInitialFieldChanges(snapshot);
				finalSummary = buildInitialSummary(summary, snapshot.get("fields"));
			}

			int nextNo = latest == null ? 1 : latest.getVersionNo() + 1;
			FormStructureVersion version = new FormStructureVersion();
			version.setFormId(formId);
			version.setVersionNo(nextNo);
			version.setVersionLabel("v" + nextNo);
			version.setChangeType(changeType == null ? "UPDATE" : changeType);
			version.setChangeSummary(finalSummary);
			version.setChangedFieldsJson(toJson(fieldChanges));
			version.setStructureJson(json);
			version.setTenantId(currentTenant());
			version.setOperatorId(currentUserId());
			version.setOperatorName(currentUserName());
			version.setStatus(1);
			version.setIsDeleted(0);
			versionMapper.insert(version);

			addLog(formId, version.getId(), nextNo, "VERSION_CREATE", finalSummary, null);
		} catch (Exception e) {
			// 版本记录失败不能阻断业务保存
			log.error("[formmode][VERSION] 捕获表单结构版本失败 formId={}, type={}", formId, changeType, e);
		}
	}

	private FormStructureVersion latestVersion(Long formId) {
		return versionMapper.selectOne(
			Wrappers.<FormStructureVersion>lambdaQuery()
				.eq(FormStructureVersion::getTenantId, currentTenant())
				.eq(FormStructureVersion::getFormId, formId)
				.orderByDesc(FormStructureVersion::getVersionNo)
				.last("LIMIT 1")
		);
	}

	private Map<String, Object> buildSnapshot(Long formId) {
		Map<String, Object> snapshot = new LinkedHashMap<>();
		snapshot.put("form", firstOrEmpty(querySafely(
			"SELECT * FROM workflow_bill WHERE id = ? AND is_deleted = 0", formId)));
		snapshot.put("fields", querySafely(
			"SELECT * FROM workflow_billfield WHERE billid = ? AND is_deleted = 0 ORDER BY detailtable, dsporder", formId));
		snapshot.put("fieldOptions", querySafely(
			"SELECT * FROM mode_form_field_option WHERE formid = ? AND is_deleted = 0 ORDER BY fieldid, listorder", formId));
		snapshot.put("fieldExtends", querySafely(
			"SELECT * FROM mode_form_field_extend WHERE formid = ? AND is_deleted = 0 ORDER BY fieldid", formId));
		snapshot.put("layouts", querySafely(
			"SELECT * FROM form_layout WHERE form_id = ? ORDER BY layout_type, node_key", formId));
		snapshot.put("layoutTypeNames", querySafely(
			"SELECT * FROM form_layout_type_name WHERE form_id = ? ORDER BY layout_type", formId));
		snapshot.put("groups", querySafely(
			"SELECT * FROM modeformgroup WHERE form_id = ? ORDER BY grouptype, dsporder", formId));
		snapshot.put("foreignKeys", querySafely(
			"SELECT * FROM lowcode_dbform_field_foreignkey WHERE dbform_id = ? AND is_deleted = 0 ORDER BY detail_table, field_code", formId));
		snapshot.put("indexes", querySafely(
			"SELECT * FROM lowcode_dbform_index WHERE dbform_id = ? AND is_deleted = 0 ORDER BY detail_table, index_name", formId));
		return snapshot;
	}

	private List<Map<String, Object>> querySafely(String sql, Object... args) {
		try {
			List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql, args);
			List<Map<String, Object>> normalized = new ArrayList<>();
			for (Map<String, Object> row : rows) {
				normalized.add(normalizeRow(row));
			}
			return normalized;
		} catch (Exception e) {
			log.warn("[formmode][VERSION] 快照查询失败（表可能尚未创建）: {}", e.getMessage());
			return new ArrayList<>();
		}
	}

	/**
	 * 把 JDBC 返回的时间类型统一转成字符串，避免快照 JSON 序列化时
	 * LocalDateTime 缺少 JSR-310 模块导致整个版本捕获失败。
	 */
	private Map<String, Object> normalizeRow(Map<String, Object> row) {
		Map<String, Object> out = new LinkedHashMap<>();
		if (row == null) {
			return out;
		}
		for (Map.Entry<String, Object> entry : row.entrySet()) {
			out.put(entry.getKey(), normalizeValue(entry.getValue()));
		}
		return out;
	}

	private Object normalizeValue(Object value) {
		if (value instanceof Map) {
			return normalizeRow((Map<String, Object>) value);
		}
		if (value instanceof List) {
			List<Object> list = new ArrayList<>();
			for (Object item : (List<?>) value) {
				list.add(normalizeValue(item));
			}
			return list;
		}
		if (value instanceof LocalDateTime || value instanceof java.sql.Timestamp || value instanceof java.util.Date) {
			return String.valueOf(value);
		}
		return value;
	}

	private Map<String, Object> firstOrEmpty(List<Map<String, Object>> rows) {
		return rows == null || rows.isEmpty() ? new LinkedHashMap<>() : rows.get(0);
	}

	// ------------------------------------------------------------------
	// 查询 / 对比
	// ------------------------------------------------------------------

	@Override
	public IPage<FormStructureVersionVO> listVersions(Long formId, Integer current, Integer size) {
		Page<FormStructureVersion> page = new Page<>(current == null ? 1 : current, size == null ? 20 : size);
		IPage<FormStructureVersion> raw = versionMapper.selectPage(page,
			Wrappers.<FormStructureVersion>lambdaQuery()
				.eq(FormStructureVersion::getTenantId, currentTenant())
				.eq(FormStructureVersion::getFormId, formId)
				.orderByDesc(FormStructureVersion::getVersionNo));
		IPage<FormStructureVersionVO> result = new Page<>(raw.getCurrent(), raw.getSize(), raw.getTotal());
		List<FormStructureVersionVO> records = new ArrayList<>();
		for (FormStructureVersion item : raw.getRecords()) {
			FormStructureVersionVO vo = new FormStructureVersionVO();
			BeanUtils.copyProperties(item, vo);
			vo.setChangedFields(parseChangedFields(item.getChangedFieldsJson()));
			records.add(vo);
		}
		result.setRecords(records);
		return result;
	}

	@Override
	public FormStructureVersionVO getVersion(Long versionId) {
		FormStructureVersion entity = getOwnedVersion(versionId);
		if (entity == null) {
			return null;
		}
		addLog(entity.getFormId(), entity.getId(), entity.getVersionNo(), "VIEW",
			"查看版本 v" + entity.getVersionNo(), null);
		FormStructureVersionVO vo = new FormStructureVersionVO();
		BeanUtils.copyProperties(entity, vo);
		vo.setChangedFields(parseChangedFields(entity.getChangedFieldsJson()));
		return vo;
	}

	@Override
	public FormStructureDiffVO diff(Long fromVersionId, Long toVersionId) {
		FormStructureVersion from = getOwnedVersion(fromVersionId);
		FormStructureVersion to = getOwnedVersion(toVersionId);
		if (from == null || to == null) {
			throw new IllegalArgumentException("版本不存在");
		}

		List<FormStructureDiffEntryVO> entries = computeDiffEntries(from.getStructureJson(), to.getStructureJson());
		int added = 0;
		int removed = 0;
		int changed = 0;
		for (FormStructureDiffEntryVO entry : entries) {
			if ("added".equals(entry.getChangeType())) added++;
			else if ("removed".equals(entry.getChangeType())) removed++;
			else changed++;
		}

		FormStructureDiffVO vo = new FormStructureDiffVO();
		vo.setFromVersionId(from.getId());
		vo.setFromVersionNo(from.getVersionNo());
		vo.setToVersionId(to.getId());
		vo.setToVersionNo(to.getVersionNo());
		vo.setAddedCount(added);
		vo.setRemovedCount(removed);
		vo.setChangedCount(changed);
		vo.setEntries(entries);

		Map<String, Object> detail = new LinkedHashMap<>();
		detail.put("fromVersionId", String.valueOf(from.getId()));
		detail.put("toVersionId", String.valueOf(to.getId()));
		addLog(from.getFormId(), to.getId(), to.getVersionNo(), "DIFF",
			"对比 v" + from.getVersionNo() + " 与 v" + to.getVersionNo(),
			toJson(detail));
		return vo;
	}

	/** 计算两份快照的差异明细（不写日志，供 diff 与版本摘要复用）。 */
	private List<FormStructureDiffEntryVO> computeDiffEntries(String fromJson, String toJson) {
		Map<String, String> fromFlat = flatten(canonical(parse(fromJson)));
		Map<String, String> toFlat = flatten(canonical(parse(toJson)));
		TreeSet<String> keys = new TreeSet<>(fromFlat.keySet());
		keys.addAll(toFlat.keySet());

		List<FormStructureDiffEntryVO> entries = new ArrayList<>();
		for (String key : keys) {
			String[] parts = key.split("\\|", 3);
			if (parts.length < 3) {
				continue;
			}
			String oldValue = fromFlat.get(key);
			String newValue = toFlat.get(key);
			FormStructureDiffEntryVO entry = new FormStructureDiffEntryVO();
			entry.setSection(parts[0]);
			entry.setKey(parts[1]);
			entry.setField(parts[2]);
			if (oldValue == null) {
				entry.setChangeType("added");
				entry.setNewValue(displayValue(parts[2], newValue));
			} else if (newValue == null) {
				entry.setChangeType("removed");
				entry.setOldValue(displayValue(parts[2], oldValue));
			} else if (!Objects.equals(oldValue, newValue)) {
				entry.setChangeType("changed");
				entry.setOldValue(displayValue(parts[2], oldValue));
				entry.setNewValue(displayValue(parts[2], newValue));
			} else {
				continue;
			}
			entries.add(entry);
		}
		return entries;
	}

	/** 把字段级差异拼成人类可读摘要，如「保存表单结构：新增字段 f1、修改字段 f2.fieldLabel」。 */
	private String buildChangeSummary(String baseSummary, List<FormStructureDiffEntryVO> entries) {
		if (entries == null || entries.isEmpty()) {
			return baseSummary;
		}
		Map<String, String> actions = new LinkedHashMap<>();
		for (FormStructureDiffEntryVO entry : entries) {
			if (!"FIELD".equals(entry.getSection())) {
				continue;
			}
			String fieldName = entry.getKey().split("@", 2)[0];
			String label = "added".equals(entry.getChangeType()) ? "新增"
				: "removed".equals(entry.getChangeType()) ? "删除" : "修改";
			actions.putIfAbsent(fieldName, label);
		}
		if (actions.isEmpty()) {
			return baseSummary;
		}
		StringBuilder sb = new StringBuilder(baseSummary == null || baseSummary.isBlank() ? "保存表单结构" : baseSummary);
		sb.append("：");
		int i = 0;
		for (Map.Entry<String, String> action : actions.entrySet()) {
			if (i >= 10) {
				sb.append("等").append(actions.size()).append("个字段");
				break;
			}
			if (i > 0) {
				sb.append("、");
			}
			sb.append(action.getValue()).append("字段 ").append(action.getKey());
			i++;
		}
		return sb.toString();
	}

	/** 首个版本：按当前字段列表生成「新增字段 xxx」摘要。 */
	private String buildInitialSummary(String baseSummary, Object fieldsObj) {
		if (!(fieldsObj instanceof List)) {
			return baseSummary;
		}
		List<String> names = new ArrayList<>();
		for (Object item : (List<?>) fieldsObj) {
			if (item instanceof Map) {
				Object fieldName = ((Map<String, Object>) item).get("fieldname");
				if (fieldName != null) {
					names.add(String.valueOf(fieldName));
				}
			}
		}
		if (names.isEmpty()) {
			return baseSummary;
		}
		StringBuilder sb = new StringBuilder(baseSummary == null || baseSummary.isBlank() ? "保存表单结构" : baseSummary);
		sb.append("：新增字段 ").append(String.join("、", names.subList(0, Math.min(10, names.size()))));
		if (names.size() > 10) {
			sb.append(" 等").append(names.size()).append("个字段");
		}
		return sb.toString();
	}

	/**
	 * 把字段差异明细按字段分组，生成「本次变化字段」列表。
	 * 未出现在 entries 中的字段（即值未变化）不会进入结果。
	 */
	private List<FormFieldChangeVO> computeFieldChanges(List<FormStructureDiffEntryVO> entries,
		String fromJson, String toJson) {
		Map<String, String> labels = buildFieldLabelMap(fromJson, toJson);
		Map<String, FormFieldChangeVO> grouped = new LinkedHashMap<>();
		for (FormStructureDiffEntryVO entry : entries) {
			if (!"FIELD".equals(entry.getSection())) {
				continue;
			}
			String key = entry.getKey();
			FormFieldChangeVO change = grouped.get(key);
			if (change == null) {
				change = new FormFieldChangeVO();
				String[] parts = key.split("@", 2);
				change.setFieldName(parts[0]);
				try {
					change.setDetailTable(parts.length > 1 ? Integer.valueOf(parts[1]) : 0);
				} catch (Exception e) {
					change.setDetailTable(0);
				}
				change.setFieldLabel(labels.get(key));
				change.setChangeType(entry.getChangeType());
				change.setChanges(new ArrayList<>());
				grouped.put(key, change);
			}
			FormFieldPropertyChangeVO property = new FormFieldPropertyChangeVO();
			property.setProperty(entry.getField());
			property.setPropertyLabel(FIELD_PROPERTY_LABELS.getOrDefault(entry.getField(), entry.getField()));
			property.setOldValue(entry.getOldValue());
			property.setNewValue(entry.getNewValue());
			change.getChanges().add(property);
		}
		return new ArrayList<>(grouped.values());
	}

	private Map<String, String> buildFieldLabelMap(String... jsons) {
		Map<String, String> labels = new HashMap<>();
		for (String json : jsons) {
			Map<String, Object> snapshot = parse(json);
			if (!(snapshot.get("fields") instanceof List)) {
				continue;
			}
			for (Object item : (List<?>) snapshot.get("fields")) {
				if (!(item instanceof Map)) {
					continue;
				}
				Map<String, Object> row = (Map<String, Object>) item;
				String key = String.valueOf(row.get("fieldname")) + "@" + row.get("detailtable");
				Object label = row.get("fieldlabel") == null ? row.get("fieldname") : row.get("fieldlabel");
				labels.putIfAbsent(key, String.valueOf(label));
			}
		}
		return labels;
	}

	/** 首版：当前所有字段均为新增，属性旧值为空。 */
	private List<FormFieldChangeVO> computeInitialFieldChanges(Map<String, Object> snapshot) {
		List<FormFieldChangeVO> result = new ArrayList<>();
		if (!(snapshot.get("fields") instanceof List)) {
			return result;
		}
		for (Object item : (List<?>) snapshot.get("fields")) {
			if (!(item instanceof Map)) {
				continue;
			}
			Map<String, Object> row = (Map<String, Object>) item;
			FormFieldChangeVO change = new FormFieldChangeVO();
			change.setFieldName(String.valueOf(row.get("fieldname")));
			Object label = row.get("fieldlabel") == null ? row.get("fieldname") : row.get("fieldlabel");
			change.setFieldLabel(String.valueOf(label));
			change.setChangeType("added");
			try {
				change.setDetailTable(row.get("detailtable") == null ? 0 : Integer.valueOf(String.valueOf(row.get("detailtable"))));
			} catch (Exception e) {
				change.setDetailTable(0);
			}
			List<FormFieldPropertyChangeVO> props = new ArrayList<>();
			for (Map.Entry<String, Object> entry : row.entrySet()) {
				if (VOLATILE_KEYS.contains(entry.getKey())) {
					continue;
				}
				FormFieldPropertyChangeVO property = new FormFieldPropertyChangeVO();
				property.setProperty(entry.getKey());
				property.setPropertyLabel(FIELD_PROPERTY_LABELS.getOrDefault(entry.getKey(), entry.getKey()));
				property.setOldValue(null);
				property.setNewValue(String.valueOf(entry.getValue()));
				props.add(property);
			}
			change.setChanges(props);
			result.add(change);
		}
		return result;
	}

	private List<FormFieldChangeVO> parseChangedFields(String json) {
		if (json == null || json.isBlank()) {
			return new ArrayList<>();
		}
		try {
			return objectMapper.readValue(json, new TypeReference<List<FormFieldChangeVO>>() { });
		} catch (Exception e) {
			log.warn("[formmode][VERSION] 解析变化字段列表失败: {}", e.getMessage());
			return new ArrayList<>();
		}
	}

	@Override
	public IPage<FormStructureLogVO> listLogs(Long formId, Integer current, Integer size, String action) {
		Page<FormStructureVersionLog> page = new Page<>(current == null ? 1 : current, size == null ? 20 : size);
		IPage<FormStructureVersionLog> raw = logMapper.selectPage(page,
			Wrappers.<FormStructureVersionLog>lambdaQuery()
				.eq(FormStructureVersionLog::getTenantId, currentTenant())
				.eq(FormStructureVersionLog::getFormId, formId)
				.eq(action != null && !action.isBlank(), FormStructureVersionLog::getAction, action)
				.orderByDesc(FormStructureVersionLog::getCreateTime));
		IPage<FormStructureLogVO> result = new Page<>(raw.getCurrent(), raw.getSize(), raw.getTotal());
		List<FormStructureLogVO> records = new ArrayList<>();
		for (FormStructureVersionLog item : raw.getRecords()) {
			FormStructureLogVO vo = new FormStructureLogVO();
			BeanUtils.copyProperties(item, vo);
			records.add(vo);
		}
		result.setRecords(records);
		return result;
	}

	// ------------------------------------------------------------------
	// 回滚
	// ------------------------------------------------------------------

	/** 按租户读取版本，跨租户/不存在统一返回 null */
	private FormStructureVersion getOwnedVersion(Long versionId) {
		if (versionId == null) {
			return null;
		}
		List<FormStructureVersion> rows = versionMapper.selectList(
			Wrappers.<FormStructureVersion>lambdaQuery()
				.eq(FormStructureVersion::getTenantId, currentTenant())
				.eq(FormStructureVersion::getId, versionId)
				.last("LIMIT 1"));
		return rows == null || rows.isEmpty() ? null : rows.get(0);
	}

	@Override
	@Transactional(rollbackFor = Exception.class)
	public boolean rollback(Long versionId) {
		FormStructureVersion target = getOwnedVersion(versionId);
		if (target == null) {
			return false;
		}
		Map<String, Object> snapshot = parse(target.getStructureJson());
		Long formId = target.getFormId();

		restoreBasic(formId, snapshot.get("form"));
		restoreList("workflow_billfield", "billid", formId, snapshot.get("fields"));
		restoreList("mode_form_field_option", "formid", formId, snapshot.get("fieldOptions"));
		restoreList("mode_form_field_extend", "formid", formId, snapshot.get("fieldExtends"));
		restoreList("form_layout_type_name", "form_id", formId, snapshot.get("layoutTypeNames"));
		restoreList("modeformgroup", "form_id", formId, snapshot.get("groups"));
		restoreList("lowcode_dbform_field_foreignkey", "dbform_id", formId, snapshot.get("foreignKeys"));
		restoreList("lowcode_dbform_index", "dbform_id", formId, snapshot.get("indexes"));
		restoreLayouts(formId, snapshot.get("layouts"));
		syncPhysicalTable(formId, snapshot);

		String summary = "回滚到版本 v" + target.getVersionNo();
		captureForced(formId, "ROLLBACK", summary);
		addLog(formId, target.getId(), target.getVersionNo(), "ROLLBACK", summary,
			toJson(java.util.Collections.singletonMap("sourceVersionNo", target.getVersionNo())));
		return true;
	}

	private void restoreBasic(Long formId, Object formObj) {
		if (!(formObj instanceof Map)) {
			return;
		}
		Map<String, Object> form = (Map<String, Object>) formObj;
		Set<String> columns = columnsOf("workflow_bill");
		List<String> use = new ArrayList<>();
		List<Object> values = new ArrayList<>();
		for (String column : BASIC_COLUMNS) {
			if (columns.contains(column) && form.containsKey(column)) {
				use.add(column);
				values.add(form.get(column));
			}
		}
		if (use.isEmpty()) {
			return;
		}
		StringBuilder sql = new StringBuilder("UPDATE workflow_bill SET ");
		for (int i = 0; i < use.size(); i++) {
			if (i > 0) {
				sql.append(", ");
			}
			sql.append(use.get(i)).append(" = ?");
		}
		sql.append(" WHERE id = ?");
		values.add(formId);
		jdbcTemplate.update(sql.toString(), values.toArray());
	}

	private void restoreList(String table, String formColumn, Long formId, Object listObj) {
		if (!(listObj instanceof List)) {
			return;
		}
		jdbcTemplate.update("DELETE FROM " + table + " WHERE " + formColumn + " = ?", formId);
		for (Object item : (List<?>) listObj) {
			if (item instanceof Map) {
				insertMap(table, (Map<String, Object>) item);
			}
		}
	}

	private void restoreLayouts(Long formId, Object listObj) {
		if (!(listObj instanceof List)) {
			return;
		}
		for (Object item : (List<?>) listObj) {
			if (!(item instanceof Map)) {
				continue;
			}
			Map<String, Object> row = (Map<String, Object>) item;
			Object nodeKey = row.get("node_key");
			int type = row.get("layout_type") == null ? 0 : ((Number) row.get("layout_type")).intValue();
			List<Long> existing = jdbcTemplate.queryForList(
				"SELECT id FROM form_layout WHERE form_id = ? AND layout_type = ? "
					+ "AND ((node_key IS NULL AND ? IS NULL) OR node_key = ?)",
				Long.class, formId, type, nodeKey, nodeKey);
			if (existing.isEmpty()) {
				insertMap("form_layout", row);
			} else {
				updateMap("form_layout", existing.get(0), row);
			}
		}
	}

	private void syncPhysicalTable(Long formId, Map<String, Object> snapshot) {
		try {
			Object formObj = snapshot.get("form");
			Object tableName = formObj instanceof Map ? ((Map<String, Object>) formObj).get("table_name") : null;
			List<FieldDefinition> fields = new ArrayList<>();
			if (snapshot.get("fields") instanceof List) {
				for (Object item : (List<?>) snapshot.get("fields")) {
					if (item instanceof Map) {
						fields.add(objectMapper.convertValue(item, FieldDefinition.class));
					}
				}
			}
			if (tableName != null) {
				dynamicTableService.syncTableStructure(String.valueOf(formId), String.valueOf(tableName), fields);
			}
		} catch (Exception e) {
			// 动态表 DDL 与元数据表不在同一事务，DDL 失败只告警，不回滚已恢复的结构定义
			log.warn("[formmode][VERSION] 回滚后同步物理表失败 formId={}: {}", formId, e.getMessage());
		}
	}

	private void insertMap(String table, Map<String, Object> raw) {
		Set<String> columns = columnsOf(table);
		List<String> use = new ArrayList<>();
		List<Object> values = new ArrayList<>();
		for (Map.Entry<String, Object> entry : raw.entrySet()) {
			if (columns.contains(entry.getKey())) {
				use.add(entry.getKey());
				values.add(entry.getValue());
			}
		}
		if (use.isEmpty()) {
			return;
		}
		StringBuilder sql = new StringBuilder("INSERT INTO ").append(table).append(" (")
			.append(String.join(",", use)).append(") VALUES (");
		for (int i = 0; i < use.size(); i++) {
			if (i > 0) {
				sql.append(", ");
			}
			sql.append("?");
		}
		sql.append(")");
		jdbcTemplate.update(sql.toString(), values.toArray());
	}

	private void updateMap(String table, Long id, Map<String, Object> raw) {
		Set<String> columns = columnsOf(table);
		List<String> use = new ArrayList<>();
		List<Object> values = new ArrayList<>();
		for (Map.Entry<String, Object> entry : raw.entrySet()) {
			if (!"id".equals(entry.getKey()) && columns.contains(entry.getKey())) {
				use.add(entry.getKey());
				values.add(entry.getValue());
			}
		}
		if (use.isEmpty()) {
			return;
		}
		StringBuilder sql = new StringBuilder("UPDATE ").append(table).append(" SET ");
		for (int i = 0; i < use.size(); i++) {
			if (i > 0) {
				sql.append(", ");
			}
			sql.append(use.get(i)).append(" = ?");
		}
		sql.append(" WHERE id = ?");
		values.add(id);
		jdbcTemplate.update(sql.toString(), values.toArray());
	}

	private Set<String> columnsOf(String table) {
		return columnCache.computeIfAbsent(table, t -> new HashSet<>(jdbcTemplate.queryForList(
			"SELECT COLUMN_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?",
			String.class, t)));
	}

	// ------------------------------------------------------------------
	// 快照归一化与差异计算
	// ------------------------------------------------------------------

	private Map<String, Object> parse(String json) {
		try {
			return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() { });
		} catch (Exception e) {
			log.error("[formmode][VERSION] 解析版本快照失败: {}", e.getMessage());
			return new LinkedHashMap<>();
		}
	}

	private String fingerprint(String json) {
		try {
			return objectMapper.writeValueAsString(canonical(parse(json)));
		} catch (Exception e) {
			return String.valueOf(json == null ? "" : json.hashCode());
		}
	}

	private Map<String, Object> canonical(Map<String, Object> raw) {
		Map<Object, String> fieldNames = new HashMap<>();
		if (raw.get("fields") instanceof List) {
			for (Object o : (List<?>) raw.get("fields")) {
				if (o instanceof Map) {
					Map<String, Object> field = (Map<String, Object>) o;
					fieldNames.put(field.get("id"),
						String.valueOf(field.get("fieldname")) + "@" + field.get("detailtable"));
				}
			}
		}
		return canonical(raw, fieldNames);
	}

	private Map<String, Object> canonical(Map<String, Object> raw, Map<Object, String> fieldNames) {
		Map<String, Object> out = new TreeMap<>();
		if (raw == null) {
			return out;
		}
		for (Map.Entry<String, Object> entry : raw.entrySet()) {
			String key = entry.getKey();
			if (VOLATILE_KEYS.contains(key)) {
				continue;
			}
			Object value = entry.getValue();
			if ("fieldid".equals(key) && fieldNames.containsKey(value)) {
				value = fieldNames.get(value);
			}
			out.put(key, canonicalValue(value, fieldNames));
		}
		return out;
	}

	private Object canonicalValue(Object value, Map<Object, String> fieldNames) {
		if (value instanceof Map) {
			return canonical((Map<String, Object>) value, fieldNames);
		}
		if (value instanceof List) {
			List<Object> list = new ArrayList<>();
			for (Object item : (List<?>) value) {
				list.add(canonicalValue(item, fieldNames));
			}
			return list;
		}
		if (value instanceof LocalDateTime) {
			return value.toString();
		}
		return value;
	}

	private Map<String, String> flatten(Map<String, Object> canonical) {
		Map<String, String> flat = new LinkedHashMap<>();
		if (canonical.get("form") instanceof Map) {
			for (Map.Entry<String, Object> entry : ((Map<String, Object>) canonical.get("form")).entrySet()) {
				flat.put("BASIC|表单属性|" + entry.getKey(), String.valueOf(entry.getValue()));
			}
		}
		addList(flat, "FIELD", canonical.get("fields"),
			row -> String.valueOf(row.get("fieldname")) + "@" + row.get("detailtable"));
		addList(flat, "OPTION", canonical.get("fieldOptions"),
			row -> String.valueOf(row.get("fieldid")) + "@" + row.get("listorder"));
		addList(flat, "EXTEND", canonical.get("fieldExtends"),
			row -> String.valueOf(row.get("fieldid")));
		addList(flat, "LAYOUT", canonical.get("layouts"),
			row -> row.get("layout_type") + "@" + row.get("node_key"));
		addList(flat, "LAYOUT_TYPE_NAME", canonical.get("layoutTypeNames"),
			row -> String.valueOf(row.get("layout_type")));
		addList(flat, "GROUP", canonical.get("groups"),
			row -> row.get("grouptype") + "@" + row.get("dsporder"));
		addList(flat, "FOREIGN_KEY", canonical.get("foreignKeys"),
			row -> row.get("field_code") + "@" + row.get("detail_table"));
		addList(flat, "INDEX", canonical.get("indexes"),
			row -> row.get("index_name") + "@" + row.get("detail_table"));
		return flat;
	}

	private void addList(Map<String, String> flat, String section, Object listObj,
		Function<Map<String, Object>, String> keyFn) {
		if (!(listObj instanceof List)) {
			return;
		}
		for (Object item : (List<?>) listObj) {
			if (!(item instanceof Map)) {
				continue;
			}
			Map<String, Object> row = (Map<String, Object>) item;
			String key = keyFn.apply(row);
			for (Map.Entry<String, Object> entry : row.entrySet()) {
				flat.put(section + "|" + key + "|" + entry.getKey(), String.valueOf(entry.getValue()));
			}
		}
	}

	private String displayValue(String field, String value) {
		if (value == null) {
			return "-";
		}
		if (LARGE_TEXT_KEYS.contains(field)) {
			return "<内容长度 " + value.length() + ">";
		}
		return value.length() > 200 ? value.substring(0, 200) + "…" : value;
	}

	// ------------------------------------------------------------------
	// 日志与操作人
	// ------------------------------------------------------------------

	private void addLog(Long formId, Long versionId, Integer versionNo, String action,
		String summary, String detailJson) {
		try {
			FormStructureVersionLog logEntity = new FormStructureVersionLog();
			logEntity.setFormId(formId);
			logEntity.setVersionId(versionId);
			logEntity.setVersionNo(versionNo);
			logEntity.setAction(action);
			logEntity.setChangeSummary(summary);
			logEntity.setDetailJson(detailJson);
			logEntity.setOperatorId(currentUserId());
			logEntity.setOperatorName(currentUserName());
			logEntity.setTenantId(currentTenant());
			logEntity.setCreateTime(LocalDateTime.now());
			logMapper.insert(logEntity);
		} catch (Exception e) {
			log.warn("[formmode][VERSION] 写入版本日志失败 formId={}: {}", formId, e.getMessage());
		}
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
			if (user == null) {
				return "system";
			}
			return user.getUserName();
		} catch (Exception e) {
			return "system";
		}
	}

	private String currentTenant() {
		String tenant = SecureUtil.getTenantId();
		if (tenant == null || tenant.isBlank()) {
			throw new IllegalStateException("表单结构版本写入缺少租户上下文，拒绝落到默认租户");
		}
		return tenant;
	}

	private String toJson(Object value) {
		try {
			return objectMapper.writeValueAsString(value);
		} catch (Exception e) {
			return null;
		}
	}
}
