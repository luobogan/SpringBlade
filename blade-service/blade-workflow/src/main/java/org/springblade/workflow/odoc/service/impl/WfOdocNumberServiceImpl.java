package org.springblade.workflow.odoc.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.workflow.odoc.entity.WfOdocDict;
import org.springblade.workflow.odoc.entity.WfOdocNumber;
import org.springblade.workflow.odoc.mapper.WfOdocDictMapper;
import org.springblade.workflow.odoc.mapper.WfOdocNumberMapper;
import org.springblade.workflow.odoc.service.IWfOdocNumberAbbrService;
import org.springblade.workflow.odoc.service.IWfOdocNumberReservedService;
import org.springblade.workflow.odoc.service.IWfOdocNumberSeqService;
import org.springblade.workflow.odoc.service.IWfOdocNumberService;
import org.springblade.workflow.odoc.service.NumberDimension;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 文号服务实现：多维流水 + 分段编号组成。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WfOdocNumberServiceImpl implements IWfOdocNumberService {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final WfOdocNumberMapper numberMapper;
    private final IWfOdocNumberReservedService reservedService;
    private final WfOdocDictMapper dictMapper;
    private final IWfOdocNumberSeqService seqService;
    private final IWfOdocNumberAbbrService abbrService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String assign(Long defId) {
        return assign(defId, Collections.emptyMap());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String assign(Long defId, Map<String, Object> fieldValues) {
        WfOdocNumber rule = resolveRule(defId);
        if (rule == null) {
            throw new ServiceException("未找到可用的编号规则(defId=" + defId + ")");
        }
        NumberDimension dim = NumberDimension.defaults(defId, null);
        applyFieldDimension(rule, dim, fieldValues);
        Set<Integer> reserved = reservedService.activeSerialSet(rule.getId());
        int serial = seqService.nextSerial(rule, dim);
        int guard = 0;
        while (reserved.contains(serial) && guard < 100000) {
            guard += 1;
            serial = seqService.nextSerial(rule, dim);
        }
        String number = format(rule, serial, dim, fieldValues);
        log.info("编号取号完成 defId={} ruleId={} serial={} number={}", defId, rule.getId(), serial, number);
        return number;
    }

    @Override
    public String preview(Long defId) {
        WfOdocNumber rule = resolveRule(defId);
        if (rule == null) {
            throw new ServiceException("未找到可用的编号规则(defId=" + defId + ")");
        }
        NumberDimension dim = NumberDimension.defaults(defId, null);
        Set<Integer> reserved = reservedService.activeSerialSet(rule.getId());
        int serial = seqService.previewSerial(rule, dim);
        int guard = 0;
        while (reserved.contains(serial) && guard < 100000) {
            guard += 1;
            serial += 1;
        }
        return format(rule, serial, dim, null);
    }

    @Override
    public List<String> previewReserved(Long numberId, String flowCodes) {
        WfOdocNumber rule = numberMapper.selectById(numberId);
        if (rule == null) {
            throw new ServiceException("未找到编号规则(numberId=" + numberId + ")");
        }
        List<Integer> serials = expandFlowCodes(flowCodes);
        if (serials.isEmpty()) {
            return new ArrayList<>();
        }
        NumberDimension dim = NumberDimension.defaults(null, null);
        List<String> result = new ArrayList<>();
        for (Integer serial : serials) {
            result.add(format(rule, serial, dim, null));
        }
        return result;
    }

    /** 展开 5,6-10,23 这类流水号串；支持 05-06 前导零。 */
    private List<Integer> expandFlowCodes(String text) {
        List<Integer> serials = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return serials;
        }
        for (String token : text.split("[,，\\s]+")) {
            if (token.isBlank()) {
                continue;
            }
            java.util.regex.Matcher range = java.util.regex.Pattern.compile("^(\\d+)-(\\d+)$").matcher(token);
            if (range.matches()) {
                int from = Integer.parseInt(range.group(1));
                int to = Integer.parseInt(range.group(2));
                for (int n = from; n <= to && n > 0; n += 1) {
                    serials.add(n);
                }
                continue;
            }
            if (token.matches("^\\d+$")) {
                int n = Integer.parseInt(token);
                if (n > 0) {
                    serials.add(n);
                }
            }
        }
        return serials;
    }

    @Override
    public List<WfOdocNumber> listRules(Long defId) {
        List<WfOdocNumber> all = numberMapper.selectList(Wrappers.<WfOdocNumber>lambdaQuery()
            .eq(WfOdocNumber::getIsOpen, 1).orderByAsc(WfOdocNumber::getId));
        if (defId == null) {
            return all;
        }
        return all.stream()
            .filter(r -> matchesDef(r, defId) || r.getDefIds() == null || r.getDefIds().isBlank())
            .collect(Collectors.toList());
    }

    @Override
    public Long resolveRuleId(Long defId) {
        WfOdocNumber rule = resolveRule(defId);
        return rule == null ? null : rule.getId();
    }

    @Override
    public WfOdocNumber createRule(WfOdocNumber rule) {
        if (rule.getSerial() == null) {
            rule.setSerial(0);
        }
        if (rule.getIsOpen() == null) {
            rule.setIsOpen(1);
        }
        numberMapper.insert(rule);
        return rule;
    }

    @Override
    public WfOdocNumber updateRule(WfOdocNumber rule) {
        numberMapper.updateById(rule);
        return rule;
    }

    @Override
    public void removeRule(Long id) {
        numberMapper.deleteById(id);
    }

    /** 解析编号规则：优先绑定当前流程，其次全局规则。 */
    private WfOdocNumber resolveRule(Long defId) {
        List<WfOdocNumber> all = numberMapper.selectList(Wrappers.<WfOdocNumber>lambdaQuery()
            .eq(WfOdocNumber::getIsOpen, 1).orderByAsc(WfOdocNumber::getId));
        if (all.isEmpty()) {
            return null;
        }
        if (defId != null) {
            WfOdocNumber bound = all.stream().filter(r -> matchesDef(r, defId)).findFirst().orElse(null);
            if (bound != null) {
                return bound;
            }
        }
        return all.stream().filter(r -> r.getDefIds() == null || r.getDefIds().isBlank()).findFirst().orElse(null);
    }

    private boolean matchesDef(WfOdocNumber rule, Long defId) {
        String defIds = rule.getDefIds();
        if (defIds == null || defIds.isBlank()) {
            return false;
        }
        return Arrays.stream(defIds.split(","))
            .map(String::trim)
            .anyMatch(s -> s.equals(String.valueOf(defId)));
    }

    /**
     * 格式化：优先按编号组成分段拼接；未配置时回退旧格式。
     */
    private String format(WfOdocNumber rule, int serial, NumberDimension dim, Map<String, Object> fieldValues) {
        String compose = rule.getComposeJson();
        if (notBlank(compose)) {
            try {
                JsonNode items = MAPPER.readTree(compose);
                if (items.isArray()) {
                    StringBuilder composed = new StringBuilder();
                    for (JsonNode item : items) {
                        if (!item.path("enabled").asBoolean(true)) {
                            continue;
                        }
                        composed.append(resolveSegment(rule, item, serial, dim, fieldValues));
                    }
                    if (composed.length() > 0) {
                        return composed.toString();
                    }
                }
            } catch (Exception e) {
                log.warn("[wf-number] 编号组成解析失败，回退旧格式 ruleId={} err={}", rule.getId(), e.getMessage());
            }
        }
        StringBuilder sb = new StringBuilder();
        String prefix = resolvePrefix(rule);
        if (notBlank(prefix)) {
            sb.append(prefix);
        }
        if (Objects.equals(rule.getShowYear(), 1)) {
            sb.append(rule.getYearPre() == null ? "" : rule.getYearPre());
            sb.append(LocalDate.now().getYear());
            sb.append(rule.getYearEnd() == null ? "" : rule.getYearEnd());
        }
        if (notBlank(rule.getSerialPre())) {
            sb.append(rule.getSerialPre());
        }
        sb.append(pad(serial, rule.getDigit(), rule.getFillZero()));
        return sb.toString();
    }

    private String resolveSegment(WfOdocNumber rule, JsonNode item, int serial, NumberDimension dim,
                                  Map<String, Object> fieldValues) {
        String type = item.path("type").asText("");
        String value = item.path("value").asText("");
        boolean enableCode = item.path("enableCode").asBoolean(false);
        switch (type) {
            case "string":
            case "field":
                return value;
            case "year":
                return String.valueOf(LocalDate.now().getYear());
            case "month":
                return String.format("%02d", YearMonth.now().getMonthValue());
            case "day":
                return String.format("%02d", LocalDate.now().getDayOfMonth());
            case "serial":
                return pad(serial, rule.getDigit(), rule.getFillZero());
            case "select":
                return resolveFieldSegment(rule, item, fieldValues, "select", dim.getFieldValue(), enableCode);
            case "dept":
                return resolveFieldSegment(rule, item, fieldValues, "dept",
                    dim.getDepartmentId() == null ? null : String.valueOf(dim.getDepartmentId()), enableCode);
            case "subCompany":
                return resolveFieldSegment(rule, item, fieldValues, "subCompany",
                    dim.getSubCompanyId() == null ? null : String.valueOf(dim.getSubCompanyId()), enableCode);
            case "supSubCompany":
                return resolveFieldSegment(rule, item, fieldValues, "supSubCompany",
                    dim.getSupSubCompanyId() == null ? null : String.valueOf(dim.getSupSubCompanyId()), enableCode);
            default:
                return "";
        }
    }

    /**
     * 取「字段型」组成项（选择框 / 部门 / 分部 / 上级分部）的值。
     *
     * <p>取值优先级：</p>
     * <ol>
     *   <li>简称/编码：先按**运行值**（选择框选项值、机构ID）匹配，未命中再按**字段名**匹配
     *       （兼容既有按字段名配置的简称数据）；</li>
     *   <li>无简称配置时：直接使用运行值；无运行值时回退到维度值，最后回退字段名。</li>
     * </ol>
     */
    private String resolveFieldSegment(WfOdocNumber rule, JsonNode item, Map<String, Object> fieldValues,
                                       String abbrType, String dimFallback, boolean enableCode) {
        // 组成项里存的是「取值字段名」：fieldId 优先（编辑时更新），其次 value（新增时写入）
        String fieldName = firstNotBlank(item.path("fieldId").asText(""), item.path("value").asText(""));
        String runtime = runtimeValue(fieldValues, fieldName);
        String resolved = null;
        if (notBlank(runtime)) {
            resolved = abbrService.resolve(rule.getId(), abbrType, runtime, enableCode);
        }
        if (resolved == null && notBlank(fieldName)) {
            resolved = abbrService.resolve(rule.getId(), abbrType, fieldName, enableCode);
        }
        if (resolved != null) {
            return resolved;
        }
        return firstNotBlank(runtime, firstNotBlank(dimFallback, fieldName));
    }

    /** 运行期字段值：多选值（JSON 数组 / 逗号分隔）取首个。 */
    private String runtimeValue(Map<String, Object> fieldValues, String fieldName) {
        if (fieldValues == null || fieldValues.isEmpty() || !notBlank(fieldName)) {
            return "";
        }
        Object raw = fieldValues.get(fieldName);
        if (raw == null) {
            return "";
        }
        String text = String.valueOf(raw).trim();
        if (text.startsWith("[") && text.endsWith("]")) {
            text = text.substring(1, text.length() - 1).trim();
        }
        int comma = text.indexOf(',');
        if (comma > 0) {
            text = text.substring(0, comma).trim();
        }
        return text;
    }

    /**
     * 「选择框字段单独流水」维度：把对应选择框字段的运行值写入 fieldValue，
     * 使流水按选项值分维度计数（对齐 E9 的 fieldId + fieldValue 维度）。
     */
    private void applyFieldDimension(WfOdocNumber rule, NumberDimension dim, Map<String, Object> fieldValues) {
        JsonNode cfg = readJson(rule.getSerialRuleJson());
        if (!cfg.path("fieldIndependent").asBoolean(false)) {
            return;
        }
        String fieldKey = cfg.path("fieldKey").asText("");
        String runtime = runtimeValue(fieldValues, fieldKey);
        // fieldId 列是 bigint，组成项里存的是字段名，故此处只落 fieldValue 维度
        dim.setFieldId(NumberDimension.NONE_LONG);
        dim.setFieldValue(notBlank(runtime) ? runtime : NumberDimension.NONE_STRING);
    }

    private JsonNode readJson(String text) {
        try {
            return MAPPER.readTree(text == null || text.isBlank() ? "{}" : text);
        } catch (Exception e) {
            return MAPPER.createObjectNode();
        }
    }

    private String firstNotBlank(String left, String right) {
        if (left != null && !left.isBlank() && !"-1".equals(left)) {
            return left;
        }
        return right == null ? "" : right;
    }

    private String pad(int serial, Integer digit, Integer fillZero) {
        if (Objects.equals(fillZero, 1) && digit != null && digit > 0) {
            return String.format("%0" + digit + "d", serial);
        }
        return String.valueOf(serial);
    }

    /** 解析文号代字：机构代字字典优先，回退规则自由文本。 */
    private String resolvePrefix(WfOdocNumber rule) {
        Long orgAbbrId = rule.getOrgAbbrId();
        if (orgAbbrId != null) {
            WfOdocDict abbr = dictMapper.selectById(orgAbbrId);
            if (abbr != null && notBlank(abbr.getName())) {
                return abbr.getName();
            }
        }
        return rule.getPrefix();
    }

    private boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
