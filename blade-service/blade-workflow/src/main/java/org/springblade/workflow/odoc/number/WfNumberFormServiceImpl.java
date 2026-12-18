package org.springblade.workflow.odoc.number;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.springblade.workflow.service.helper.WfSeqIdGenerator;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.core.tool.api.R;
import org.springblade.formmode.dto.FormDataSaveDTO;
import org.springblade.formmode.feign.IFormmodeClient;
import org.springblade.formmode.vo.FormDataVO;
import org.springblade.workflow.entity.WfInstance;
import org.springblade.workflow.mapper.WfInstanceMapper;
import org.springblade.workflow.odoc.entity.WfOdocNumberRequest;
import org.springblade.workflow.odoc.entity.WfOdocNumberReserved;
import org.springblade.workflow.odoc.entity.WfOdocProcessSet;
import org.springblade.workflow.odoc.mapper.WfOdocNumberRequestMapper;
import org.springblade.workflow.odoc.mapper.WfOdocNumberReservedMapper;
import org.springblade.workflow.odoc.mapper.WfOdocProcessSetMapper;
import org.springblade.workflow.odoc.service.IWfOdocNumberReservedService;
import org.springblade.workflow.odoc.service.IWfOdocNumberService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 表单侧编号操作实现。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WfNumberFormServiceImpl implements IWfNumberFormService {

    private final WfSeqIdGenerator seqIdGenerator;
    private final WfInstanceMapper instanceMapper;
    private final WfOdocProcessSetMapper processSetMapper;
    private final WfOdocNumberRequestMapper requestMapper;
    private final WfOdocNumberReservedMapper reservedMapper;
    private final IFormmodeClient formmodeClient;
    private final IWfOdocNumberService numberService;
    private final IWfOdocNumberReservedService reservedService;
    private final WfNumberBizLogService bizLogService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String assignForForm(Long instanceId, boolean force, Long oldReservedId) {
        FormContext ctx = context(instanceId);
        // 取号要用业务表单的运行值（选择框选项值 / 机构ID），否则编号里会出现字段名
        Map<String, Object> fieldValues = businessValues(ctx);
        String existing = valueOf(fieldValues, ctx.fieldKey);
        if (!force && existing != null) {
            return existing;
        }
        String number = numberService.assign(ctx.instance.getDefId(), fieldValues);
        writeNumber(ctx, number);
        Long ruleId = numberService.resolveRuleId(ctx.instance.getDefId());
        if (ruleId != null && oldReservedId != null) {
            reservedService.markUsed(ruleId, oldReservedId, null);
        }
        saveRequest(ctx, number, null);
        bizLogService.log(WfNumberBizLogService.OP_FORM_CHANGE, WfNumberBizLogService.BIZ_FORM,
            String.valueOf(instanceId), String.format("表单侧重新取号 instanceId=%s number=%s", instanceId, number));
        return number;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String changeForForm(Long instanceId, String number, Long oldReservedId, Long newReservedId) {
        if (number == null || number.isBlank()) {
            throw new ServiceException("编号不能为空");
        }
        FormContext ctx = context(instanceId);
        writeNumber(ctx, number);
        Long ruleId = numberService.resolveRuleId(ctx.instance.getDefId());
        Integer serial = null;
        if (newReservedId != null) {
            WfOdocNumberReserved reserved = reservedMapper.selectById(newReservedId);
            serial = reserved == null ? null : reserved.getSerial();
        }
        if (ruleId != null) {
            reservedService.markUsed(ruleId, oldReservedId, newReservedId);
        }
        saveRequest(ctx, number, serial);
        bizLogService.log(WfNumberBizLogService.OP_FORM_CHANGE, WfNumberBizLogService.BIZ_FORM,
            String.valueOf(instanceId),
            String.format("表单侧改号 instanceId=%s number=%s reservedId=%s serial=%s",
                instanceId, number, newReservedId, serial));
        return number;
    }

    @Override
    public List<WfOdocNumberReserved> listAvailable(Long defId) {
        Long ruleId = numberService.resolveRuleId(defId);
        if (ruleId == null) {
            return Collections.emptyList();
        }
        return reservedService.listByNumberId(ruleId);
    }

    private FormContext context(Long instanceId) {
        if (instanceId == null) {
            throw new ServiceException("流程实例ID不能为空");
        }
        WfInstance inst = instanceMapper.selectById(instanceId);
        if (inst == null) {
            throw new ServiceException("流程实例不存在");
        }
        WfOdocProcessSet set = processSetMapper.selectOne(Wrappers.<WfOdocProcessSet>lambdaQuery()
            .eq(WfOdocProcessSet::getDefId, inst.getDefId()));
        if (set == null || set.getNumberFieldKey() == null || set.getNumberFieldKey().isBlank()) {
            throw new ServiceException("当前流程未配置流程编号");
        }
        if (inst.getFormId() == null || inst.getDataId() == null) {
            throw new ServiceException("实例未关联表单/业务数据，无法操作编号");
        }
        return new FormContext(inst, set.getNumberFieldKey());
    }

    /** 业务表单当前字段值（key=字段名）。 */
    private Map<String, Object> businessValues(FormContext ctx) {
        R<FormDataVO> res = formmodeClient.getBusinessData(ctx.instance.getFormId(), ctx.instance.getDataId());
        if (res == null || res.getData() == null || res.getData().getFieldValues() == null) {
            return new HashMap<>();
        }
        return res.getData().getFieldValues();
    }

    private String valueOf(Map<String, Object> fieldValues, String fieldKey) {
        Object value = fieldValues.get(fieldKey);
        return value == null || String.valueOf(value).isBlank() ? null : String.valueOf(value);
    }

    private void writeNumber(FormContext ctx, String number) {
        FormDataSaveDTO dto = new FormDataSaveDTO();
        dto.setFormId(ctx.instance.getFormId());
        dto.setDataId(ctx.instance.getDataId());
        // 编号回写沿用实例的表单结构版本，避免覆盖业务行原有 form_version
        dto.setFormVersion(ctx.instance.getFormVersion());
        Map<String, Object> values = new HashMap<>();
        values.put(ctx.fieldKey, number);
        dto.setFieldValues(values);
        R<Long> res = formmodeClient.saveBusinessData(dto);
        if (res == null || !res.isSuccess()) {
            throw new ServiceException("编号回写业务表失败：" + (res == null ? "null" : res.getMsg()));
        }
    }

    private void saveRequest(FormContext ctx, String number, Integer serial) {
        Long ruleId = numberService.resolveRuleId(ctx.instance.getDefId());
        if (ruleId == null) {
            return;
        }
        WfOdocNumberRequest exist = requestMapper.selectOne(Wrappers.<WfOdocNumberRequest>lambdaQuery()
            .eq(WfOdocNumberRequest::getInstanceId, ctx.instance.getId())
            .eq(WfOdocNumberRequest::getNumberId, ruleId)
            .last(" limit 1"));
        WfOdocNumberRequest row = exist == null ? new WfOdocNumberRequest() : exist;
        if (row.getId() == null) {
            row.setId(seqIdGenerator.nextId());
        }
        row.setDefId(ctx.instance.getDefId());
        row.setInstanceId(ctx.instance.getId());
        row.setNumberId(ruleId);
        row.setNumberName(number);
        row.setSerial(serial);
        if (exist == null) {
            requestMapper.insert(row);
        } else {
            requestMapper.updateById(row);
            // updateById 默认忽略 null；手工改号/重新取号必须把旧预留流水显式清空，
            // 否则该实例会继续占用已释放的预留号。
            requestMapper.update(null, Wrappers.<WfOdocNumberRequest>lambdaUpdate()
                .eq(WfOdocNumberRequest::getId, row.getId())
                .set(WfOdocNumberRequest::getSerial, serial));
        }
    }

    private static class FormContext {
        private final WfInstance instance;
        private final String fieldKey;

        private FormContext(WfInstance instance, String fieldKey) {
            this.instance = instance;
            this.fieldKey = fieldKey;
        }
    }
}
