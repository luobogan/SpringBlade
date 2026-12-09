package org.springblade.workflow.odoc.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springblade.workflow.service.helper.WfSeqIdGenerator;
import lombok.extern.slf4j.Slf4j;
import org.springblade.workflow.odoc.entity.WfOdocNumber;
import org.springblade.workflow.odoc.entity.WfOdocNumberSeq;
import org.springblade.workflow.odoc.mapper.WfOdocNumberSeqMapper;
import org.springblade.workflow.odoc.number.WfNumberBizLogService;
import org.springblade.workflow.odoc.service.IWfOdocNumberSeqService;
import org.springblade.workflow.odoc.service.NumberDimension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 流程编号多维流水计数器实现：对齐 E9 workflow_codeSeq 的 12 维计数模型。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WfOdocNumberSeqServiceImpl implements IWfOdocNumberSeqService {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final WfSeqIdGenerator seqIdGenerator;
    private final WfOdocNumberSeqMapper seqMapper;
    private final WfNumberBizLogService bizLogService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int nextSerial(WfOdocNumber rule, NumberDimension dimension) {
        NumberDimension dim = applyDimension(rule, dimension);
        int start = startSerial(rule, dim);
        WfOdocNumberSeq row = selectOne(rule, dim);
        if (row != null) {
            seqMapper.update(null, Wrappers.<WfOdocNumberSeq>lambdaUpdate()
                .eq(WfOdocNumberSeq::getId, row.getId())
                .setSql("serial = serial + 1"));
            return row.getSerial() == null ? start : row.getSerial() + 1;
        }
        int next = start;
        insert(rule, dim, start + 1);
        return next;
    }

    @Override
    public int previewSerial(WfOdocNumber rule, NumberDimension dimension) {
        NumberDimension dim = applyDimension(rule, dimension);
        WfOdocNumberSeq row = selectOne(rule, dim);
        if (row != null && row.getSerial() != null) {
            return row.getSerial();
        }
        return startSerial(rule, dim);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveStartSerial(WfOdocNumber rule, NumberDimension dimension, int serial) {
        NumberDimension dim = applyDimension(rule, dimension);
        WfOdocNumberSeq row = selectOne(rule, dim);
        if (row != null) {
            seqMapper.update(null, Wrappers.<WfOdocNumberSeq>lambdaUpdate()
                .eq(WfOdocNumberSeq::getId, row.getId())
                .set(WfOdocNumberSeq::getSerial, serial));
            return;
        }
        insert(rule, dim, serial);
    }

    @Override
    public List<WfOdocNumberSeq> listByNumberId(Long numberId) {
        return seqMapper.selectList(Wrappers.<WfOdocNumberSeq>lambdaQuery()
            .eq(WfOdocNumberSeq::getNumberId, numberId)
            .eq(WfOdocNumberSeq::getIsDeleted, 0)
            .orderByAsc(WfOdocNumberSeq::getYearId, WfOdocNumberSeq::getMonthId,
                WfOdocNumberSeq::getDayId, WfOdocNumberSeq::getFieldValue,
                WfOdocNumberSeq::getDepartmentId, WfOdocNumberSeq::getSubCompanyId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void save(WfOdocNumberSeq seq) {
        if (seq == null || seq.getNumberId() == null) {
            return;
        }
        normalize(seq);
        bizLogService.log(WfNumberBizLogService.OP_SEQ_SAVE, WfNumberBizLogService.BIZ_SEQ,
            String.valueOf(seq.getNumberId()),
            String.format("起始流水保存 numberId=%s serial=%s year=%s month=%s day=%s fieldValue=%s",
                seq.getNumberId(), seq.getSerial(), seq.getYearId(), seq.getMonthId(), seq.getDayId(),
                seq.getFieldValue()));
        if (seq.getId() != null) {
            seqMapper.updateById(seq);
            return;
        }
        WfOdocNumberSeq exists = seqMapper.selectOne(Wrappers.<WfOdocNumberSeq>lambdaQuery()
            .eq(WfOdocNumberSeq::getNumberId, seq.getNumberId())
            .eq(WfOdocNumberSeq::getDefId, seq.getDefId())
            .eq(WfOdocNumberSeq::getFormId, seq.getFormId())
            .eq(WfOdocNumberSeq::getYearId, seq.getYearId())
            .eq(WfOdocNumberSeq::getMonthId, seq.getMonthId())
            .eq(WfOdocNumberSeq::getDayId, seq.getDayId())
            .eq(WfOdocNumberSeq::getFieldId, seq.getFieldId())
            .eq(WfOdocNumberSeq::getFieldValue, seq.getFieldValue())
            .eq(WfOdocNumberSeq::getSupSubCompanyId, seq.getSupSubCompanyId())
            .eq(WfOdocNumberSeq::getSubCompanyId, seq.getSubCompanyId())
            .eq(WfOdocNumberSeq::getDepartmentId, seq.getDepartmentId())
            .eq(WfOdocNumberSeq::getIsDeleted, 0)
            .last(" limit 1"));
        if (exists != null) {
            seq.setId(exists.getId());
            seqMapper.updateById(seq);
        } else {
            seq.setId(seqIdGenerator.nextId());
            seqMapper.insert(seq);
        }
    }

    private void normalize(WfOdocNumberSeq seq) {
        if (seq.getDefId() == null) seq.setDefId(NumberDimension.NONE_LONG);
        if (seq.getFormId() == null) seq.setFormId(NumberDimension.NONE_LONG);
        if (seq.getYearId() == null) seq.setYearId(NumberDimension.NONE_INT);
        if (seq.getMonthId() == null) seq.setMonthId(NumberDimension.NONE_INT);
        if (seq.getDayId() == null) seq.setDayId(NumberDimension.NONE_INT);
        if (seq.getFieldId() == null) seq.setFieldId(NumberDimension.NONE_LONG);
        if (seq.getFieldValue() == null) seq.setFieldValue(NumberDimension.NONE_STRING);
        if (seq.getSupSubCompanyId() == null) seq.setSupSubCompanyId(NumberDimension.NONE_LONG);
        if (seq.getSubCompanyId() == null) seq.setSubCompanyId(NumberDimension.NONE_LONG);
        if (seq.getDepartmentId() == null) seq.setDepartmentId(NumberDimension.NONE_LONG);
        if (seq.getSerial() == null || seq.getSerial() < 1) seq.setSerial(1);
    }

    private WfOdocNumberSeq selectOne(WfOdocNumber rule, NumberDimension dim) {
        return seqMapper.selectOne(query(rule, dim).last(" limit 1"));
    }

    private void insert(WfOdocNumber rule, NumberDimension dim, int serial) {
        WfOdocNumberSeq row = new WfOdocNumberSeq();
        row.setId(seqIdGenerator.nextId());
        row.setNumberId(rule.getId());
        row.setDefId(dim.getDefId());
        row.setFormId(dim.getFormId());
        row.setYearId(dim.getYear());
        row.setMonthId(dim.getMonth());
        row.setDayId(dim.getDay());
        row.setFieldId(dim.getFieldId());
        row.setFieldValue(dim.getFieldValue());
        row.setSupSubCompanyId(dim.getSupSubCompanyId());
        row.setSubCompanyId(dim.getSubCompanyId());
        row.setDepartmentId(dim.getDepartmentId());
        row.setSerial(serial);
        try {
            seqMapper.insert(row);
        } catch (DuplicateKeyException e) {
            WfOdocNumberSeq exists = selectOne(rule, dim);
            if (exists != null) {
                seqMapper.update(null, Wrappers.<WfOdocNumberSeq>lambdaUpdate()
                    .eq(WfOdocNumberSeq::getId, exists.getId())
                    .set(WfOdocNumberSeq::getSerial, serial));
            }
        }
    }

    private LambdaQueryWrapper<WfOdocNumberSeq> query(WfOdocNumber rule, NumberDimension dim) {
        return Wrappers.<WfOdocNumberSeq>lambdaQuery()
            .eq(WfOdocNumberSeq::getNumberId, rule.getId())
            .eq(WfOdocNumberSeq::getDefId, dim.getDefId())
            .eq(WfOdocNumberSeq::getFormId, dim.getFormId())
            .eq(WfOdocNumberSeq::getYearId, dim.getYear())
            .eq(WfOdocNumberSeq::getMonthId, dim.getMonth())
            .eq(WfOdocNumberSeq::getDayId, dim.getDay())
            .eq(WfOdocNumberSeq::getFieldId, dim.getFieldId())
            .eq(WfOdocNumberSeq::getFieldValue, dim.getFieldValue())
            .eq(WfOdocNumberSeq::getSupSubCompanyId, dim.getSupSubCompanyId())
            .eq(WfOdocNumberSeq::getSubCompanyId, dim.getSubCompanyId())
            .eq(WfOdocNumberSeq::getDepartmentId, dim.getDepartmentId())
            .eq(WfOdocNumberSeq::getIsDeleted, 0);
    }

    /** 按流水规则开关裁剪维度，未启用的维度统一写 -1。 */
    private NumberDimension applyDimension(WfOdocNumber rule, NumberDimension source) {
        NumberDimension dim = source == null ? NumberDimension.defaults(null, null) : source;
        JsonNode cfg = readJson(rule.getSerialRuleJson());
        boolean flowIndependent = cfg.path("flowIndependent").asBoolean(false);
        boolean dateIndependent = cfg.path("dateIndependent").asBoolean(false);
        boolean fieldIndependent = cfg.path("fieldIndependent").asBoolean(false);
        boolean struIndependent = cfg.path("struIndependent").asBoolean(false);
        String dateUnit = cfg.path("dateUnit").asText("year");
        String struUnit = cfg.path("struUnit").asText("");

        NumberDimension result = NumberDimension.builder()
            .defId(flowIndependent ? nvl(dim.getDefId()) : NumberDimension.NONE_LONG)
            .formId(flowIndependent ? NumberDimension.NONE_LONG : nvl(dim.getFormId()))
            .year(NumberDimension.NONE_INT)
            .month(NumberDimension.NONE_INT)
            .day(NumberDimension.NONE_INT)
            .fieldId(NumberDimension.NONE_LONG)
            .fieldValue(NumberDimension.NONE_STRING)
            .supSubCompanyId(NumberDimension.NONE_LONG)
            .subCompanyId(NumberDimension.NONE_LONG)
            .departmentId(NumberDimension.NONE_LONG)
            .build();
        if (dateIndependent) {
            result.setYear(dim.getYear() == null ? NumberDimension.NONE_INT : dim.getYear());
            if ("month".equals(dateUnit)) {
                result.setMonth(dim.getMonth() == null ? NumberDimension.NONE_INT : dim.getMonth());
            } else if ("day".equals(dateUnit)) {
                result.setMonth(dim.getMonth() == null ? NumberDimension.NONE_INT : dim.getMonth());
                result.setDay(dim.getDay() == null ? NumberDimension.NONE_INT : dim.getDay());
            }
        }
        if (fieldIndependent) {
            result.setFieldId(nvl(dim.getFieldId()));
            result.setFieldValue(dim.getFieldValue() == null ? NumberDimension.NONE_STRING : dim.getFieldValue());
        }
        if (struIndependent) {
            if ("supSubCompany".equals(struUnit)) {
                result.setSupSubCompanyId(nvl(dim.getSupSubCompanyId()));
            } else if ("subCompany".equals(struUnit)) {
                result.setSubCompanyId(nvl(dim.getSubCompanyId()));
            } else if ("department".equals(struUnit)) {
                result.setDepartmentId(nvl(dim.getDepartmentId()));
                result.setSubCompanyId(nvl(dim.getSubCompanyId()));
            }
        }
        return result;
    }

    /** 从 start_serial_json 中按已启用维度匹配起始流水。 */
    private int startSerial(WfOdocNumber rule, NumberDimension dim) {
        if (rule.getStartSerialJson() == null || rule.getStartSerialJson().isBlank()) {
            return 1;
        }
        try {
            JsonNode rows = MAPPER.readTree(rule.getStartSerialJson());
            for (JsonNode row : rows) {
                if (!match(row, "year", dim.getYear())
                    || !match(row, "month", dim.getMonth())
                    || !match(row, "day", dim.getDay())
                    || !match(row, "fieldId", dim.getFieldId())
                    || !match(row, "fieldValue", dim.getFieldValue())
                    || !match(row, "supSubCompanyId", dim.getSupSubCompanyId())
                    || !match(row, "subCompanyId", dim.getSubCompanyId())
                    || !match(row, "departmentId", dim.getDepartmentId())) {
                    continue;
                }
                int serial = row.path("serial").asInt(1);
                return serial > 0 ? serial : 1;
            }
        } catch (Exception e) {
            log.warn("[wf-number] 起始编号解析失败 ruleId={} err={}", rule.getId(), e.getMessage());
        }
        return 1;
    }

    private boolean match(JsonNode row, String key, Object expected) {
        String actual = row.path(key).asText("");
        if (actual.isEmpty()) {
            return true;
        }
        if (expected == null || NumberDimension.NONE_LONG.equals(expected) || NumberDimension.NONE_INT.equals(expected)
            || NumberDimension.NONE_STRING.equals(expected)) {
            return "-1".equals(actual) || "0".equals(actual);
        }
        if (expected instanceof Number) {
            try {
                return Integer.parseInt(actual) == ((Number) expected).intValue();
            } catch (NumberFormatException ignored) {
                return false;
            }
        }
        return String.valueOf(expected).equals(actual);
    }

    private JsonNode readJson(String text) {
        try {
            return MAPPER.readTree(text == null || text.isBlank() ? "{}" : text);
        } catch (Exception e) {
            return MAPPER.createObjectNode();
        }
    }

    private Long nvl(Long value) {
        return value == null ? NumberDimension.NONE_LONG : value;
    }
}
