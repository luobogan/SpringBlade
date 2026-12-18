package org.springblade.formmode.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springblade.formmode.constant.FieldTypeMeta;
import org.springblade.formmode.dto.FieldDefinitionDTO;
import org.springblade.formmode.dto.FormModeDTO;
import org.springblade.formmode.entity.*;
import org.springblade.formmode.mapper.*;
import org.springblade.formmode.service.IFormModeService;
import org.springblade.formmode.service.IFormStructureVersionService;
import org.springblade.formmode.vo.FormModeVO;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 表单模块管理服务实现
 */
@Service
@RequiredArgsConstructor
public class FormModeServiceImpl extends ServiceImpl<ModeInfoMapper, ModeInfo> implements IFormModeService {

    private final ModeInfoMapper modeInfoMapper;
    private final WorkflowBillMapper workflowBillMapper;
    private final WorkflowBillFieldMapper workflowBillFieldMapper;
    private final ModeFormGroupMapper modeFormGroupMapper;
    private final ModeFormFieldMapper modeFormFieldMapper;
    private final ModeRightInfoMapper modeRightInfoMapper;
    private final ModeCustomSearchMapper modeCustomSearchMapper;
    private final ModeCustomTreeMapper modeCustomTreeMapper;
    private final JdbcTemplate jdbcTemplate;
    private final IFormStructureVersionService formStructureVersionService;
    private final FormStructureDdlLogger ddlLogger;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public FormModeVO createFormMode(FormModeDTO formModeDTO) {
        // 1. 创建表单定义（workflow_bill），ID 由数据库 bigint AUTO_INCREMENT 生成
        WorkflowBill bill = new WorkflowBill();
        bill.setFormName(formModeDTO.getBillname());
        // table_name 非空，先用占位值插入，拿到自增ID后再回填真实表名
        bill.setTableName("pending");
        bill.setStatus(0);
        bill.setDetailTableCount(0);
        workflowBillMapper.insert(bill);

        Long billId = bill.getId();
        String mainTableName = "formtable_main_" + billId;
        bill.setTableName(mainTableName);
        workflowBillMapper.updateById(bill);

        // 2. 创建表单字段定义（workflow_billfield）
        List<WorkflowBillField> fieldEntities = new ArrayList<>();
        if (formModeDTO.getFields() != null) {
            int order = 0;
            for (FieldDefinitionDTO fieldDTO : formModeDTO.getFields()) {
                WorkflowBillField field = toFieldEntity(fieldDTO, billId, ++order);
                fieldEntities.add(field);
                workflowBillFieldMapper.insert(field);
            }
        }

        // 3. 创建模块信息（modeinfo）
        ModeInfo modeInfo = new ModeInfo();
        modeInfo.setModename(formModeDTO.getModename());
        modeInfo.setModedescription(formModeDTO.getModedescription());
        modeInfo.setBillid(billId);
        modeInfo.setModetype(0);
        modeInfo.setStatus(formModeDTO.getStatus() != null ? formModeDTO.getStatus() : 1);
        if (formModeDTO.getModeTreeField() != null) {
            modeInfo.setModeTreeField(formModeDTO.getModeTreeField());
        }
        save(modeInfo);

        // 4. 动态创建数据表
        createDynamicTable(billId, fieldEntities);

        // 5. 记录初始结构版本
        formStructureVersionService.capture(billId, "CREATE", "创建表单模块：" + formModeDTO.getBillname());

        // 返回详情
        return getFormModeDetail(modeInfo.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public FormModeVO updateFormMode(Long modeId, FormModeDTO formModeDTO) {
        ModeInfo modeInfo = getById(modeId);
        if (modeInfo == null) {
            throw new RuntimeException("模块不存在");
        }

        // 更新模块基本信息
        modeInfo.setModename(formModeDTO.getModename());
        modeInfo.setModedescription(formModeDTO.getModedescription());
        modeInfo.setStatus(formModeDTO.getStatus() != null ? formModeDTO.getStatus() : modeInfo.getStatus());
        updateById(modeInfo);

        // 更新字段定义
        if (formModeDTO.getFields() != null && modeInfo.getBillid() != null) {
            // 删除旧字段
            workflowBillFieldMapper.delete(
                new LambdaQueryWrapper<WorkflowBillField>().eq(WorkflowBillField::getBillid, modeInfo.getBillid())
            );
            // 插入新字段
            int order = 0;
            for (FieldDefinitionDTO fieldDTO : formModeDTO.getFields()) {
                WorkflowBillField field = toFieldEntity(fieldDTO, modeInfo.getBillid(), ++order);
                workflowBillFieldMapper.insert(field);
            }
        }

        formStructureVersionService.capture(modeInfo.getBillid(), "UPDATE", "更新表单模块：" + formModeDTO.getModename());
        return getFormModeDetail(modeId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean deleteFormMode(Long modeId) {
        ModeInfo modeInfo = getById(modeId);
        if (modeInfo == null) {
            return false;
        }

        // modeinfo.billid 已按 bigint（V2026.10.20_003），直接取 Long
        Long billId = modeInfo.getBillid();

        // 删除相关配置
        if (billId != null) {
            workflowBillFieldMapper.delete(
                new LambdaQueryWrapper<WorkflowBillField>().eq(WorkflowBillField::getBillid, billId)
            );
            workflowBillMapper.deleteById(billId);
            dropDynamicTable(billId);
        }

        // 删除权限
        modeRightInfoMapper.delete(
            new LambdaQueryWrapper<ModeRightInfo>().eq(ModeRightInfo::getModeid, modeId)
        );

        // 删除自定义搜索/树
        modeCustomSearchMapper.delete(
            new LambdaQueryWrapper<ModeCustomSearch>().eq(ModeCustomSearch::getModeid, modeId.intValue())
        );
        modeCustomTreeMapper.delete(
            new LambdaQueryWrapper<ModeCustomTree>().eq(ModeCustomTree::getModeid, modeId.intValue())
        );

        // 删除模块
        return removeById(modeId);
    }

    @Override
    public FormModeVO getFormModeDetail(Long modeId) {
        ModeInfo modeInfo = getById(modeId);
        if (modeInfo == null) {
            return null;
        }

        FormModeVO vo = new FormModeVO();
        vo.setId(modeInfo.getId());
        vo.setModename(modeInfo.getModename());
        vo.setModedescription(modeInfo.getModedescription());
        vo.setBillid(modeInfo.getBillid());
        vo.setStatus(modeInfo.getStatus());

        if (modeInfo.getBillid() != null) {
            WorkflowBill bill = workflowBillMapper.selectById(modeInfo.getBillid());
            if (bill != null) {
                vo.setTablename(bill.getTableName());
            }

            // 查询字段定义
            List<WorkflowBillField> fields = workflowBillFieldMapper.selectByBillId(modeInfo.getBillid());
            List<FieldDefinitionDTO> fieldDTOs = fields.stream().map(f -> {
                FieldDefinitionDTO dto = new FieldDefinitionDTO();
                dto.setId(f.getId());
                dto.setFieldname(f.getFieldname());
                dto.setFielddbname(f.getFielddbname());
                dto.setFieldhtmltype(f.getFieldhtmltype());
                dto.setFieldtype(f.getFieldtype());
                dto.setFieldlen(f.getFieldlen());
                dto.setDecimaldigit(f.getDecimaldigit());
                dto.setRequired(f.getIsnull() != null && f.getIsnull() == 1);
                dto.setDefaultvalue(f.getDefaultvalue());
                dto.setDsporder(f.getDsporder());
                dto.setBrowtype(f.getBrowtype());
                return dto;
            }).collect(Collectors.toList());
            vo.setFields(fieldDTOs);

            // 明细表名
            List<String> detailTables = new ArrayList<>();
            if (bill != null && bill.getDetailTableCount() != null) {
                for (int i = 1; i <= bill.getDetailTableCount(); i++) {
                    detailTables.add("formtable_main_" + modeInfo.getBillid() + "_dt" + i);
                }
            }
            vo.setDetailTableNames(detailTables);
        }

        return vo;
    }

    @Override
    public List<FieldDefinitionDTO> getFieldDefinitions(Long modeId) {
        ModeInfo modeInfo = getById(modeId);
        if (modeInfo == null || modeInfo.getBillid() == null) {
            return List.of();
        }
        List<WorkflowBillField> fields = workflowBillFieldMapper.selectByBillId(modeInfo.getBillid());
        return fields.stream().map(f -> {
            FieldDefinitionDTO dto = new FieldDefinitionDTO();
            dto.setId(f.getId());
            dto.setFieldname(f.getFieldname());
            dto.setFielddbname(f.getFielddbname());
            dto.setFieldhtmltype(f.getFieldhtmltype());
            dto.setFieldtype(f.getFieldtype());
            dto.setFieldlen(f.getFieldlen());
            dto.setDecimaldigit(f.getDecimaldigit());
            dto.setRequired(f.getIsnull() != null && f.getIsnull() == 1);
            dto.setDefaultvalue(f.getDefaultvalue());
            dto.setDsporder(f.getDsporder());
            dto.setBrowtype(f.getBrowtype());
            return dto;
        }).collect(Collectors.toList());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean createDynamicTable(Long billId, List<WorkflowBillField> fields) {
        String tableName = "formtable_main_" + billId;

        // 构建建表SQL
        StringBuilder sql = new StringBuilder();
        sql.append("CREATE TABLE IF NOT EXISTS `").append(tableName).append("` (");
        sql.append("`id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '数据ID',");
        // 关联流程实例ID（wf_instance.id，19 位雪花）→ 必须 BIGINT
        sql.append("`requestId` BIGINT DEFAULT NULL COMMENT '关联流程实例ID（雪花）',");
        sql.append("`modedatacreater` BIGINT DEFAULT NULL COMMENT '创建人',");
        sql.append("`modedatacreatedate` VARCHAR(10) DEFAULT NULL COMMENT '创建日期',");
        sql.append("`modedatacreatetime` VARCHAR(8) DEFAULT NULL COMMENT '创建时间',");
        sql.append("`modedatamodifier` BIGINT DEFAULT NULL COMMENT '修改人',");
        sql.append("`modedatamodifydate` VARCHAR(10) DEFAULT NULL COMMENT '修改日期',");
        sql.append("`modedatamodifytime` VARCHAR(8) DEFAULT NULL COMMENT '修改时间',");
        sql.append("`MODEUUID` VARCHAR(100) DEFAULT NULL COMMENT '模块UUID',");
        sql.append("`lastModDate` CHAR(10) DEFAULT NULL,");
        sql.append("`lastModTime` CHAR(8) DEFAULT NULL,");
        sql.append("`tenant_id` VARCHAR(36) NOT NULL DEFAULT '000000' COMMENT '租户ID',");
        // 表单数据版本：新建表即带版本列，业务行写入时落当时的表单结构版本（方案 §5.1）
        sql.append("`form_version` INT DEFAULT 1 COMMENT '业务行对应的表单结构版本',");

        // 添加用户自定义字段
        if (fields != null) {
            for (WorkflowBillField field : fields) {
                String fieldDb = field.getFielddbname();
                if ("id".equalsIgnoreCase(fieldDb) || "tenant_id".equalsIgnoreCase(fieldDb)) {
                    continue;
                }
                String dbType = field.getFielddbtype();
                if (dbType == null) {
                    dbType = FieldTypeMeta.getDbType(field.getFieldhtmltype(), field.getFieldtype(), field.getBrowtype());
                }
                String colType = FieldTypeMeta.getSqlType(dbType, field.getFieldlen(), field.getDecimaldigit());
                sql.append("`").append(fieldDb).append("` ").append(colType).append(" DEFAULT NULL,");
            }
        }

        sql.append("PRIMARY KEY (`id`),");
        sql.append("KEY `idx_tenant_id` (`tenant_id`)");
        sql.append(") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='动态主数据表'");

        try {
            jdbcTemplate.execute(sql.toString());
        } catch (RuntimeException e) {
            ddlLogger.log(tableName, "创建模块动态表失败", java.util.Collections.singletonList(sql.toString()), false, e.getMessage());
            throw e;
        }
        ddlLogger.log(tableName, "创建模块动态表", java.util.Collections.singletonList(sql.toString()), true, null);
        return true;
    }

    @Override
    public boolean dropDynamicTable(Long billId) {
        String tableName = "formtable_main_" + billId;
        String sql = "DROP TABLE IF EXISTS `" + tableName + "`";
        try {
            jdbcTemplate.execute(sql);
        } catch (RuntimeException e) {
            ddlLogger.log(tableName, "删除模块动态表失败", java.util.Collections.singletonList(sql), false, e.getMessage());
            throw e;
        }
        ddlLogger.log(tableName, "删除模块动态表", java.util.Collections.singletonList(sql), true, null);
        return true;
    }

    @Override
    public synchronized Integer generateBillId() {
        // 从 workflow_bill 表中找到最小ID（负数），然后减1。
        // ⚠️ workflow_bill.id 是 bigint：既有迁移数据（雪花ID，正数）也可能存在
        // 负数自建ID。必须用 Long 读取，否则雪花ID 会超出 Integer 范围
        // 触发 "Value 'xxx' is outside of valid range for type java.lang.Integer" 导致创建模块 500。
        Long minId = jdbcTemplate.queryForObject(
            "SELECT COALESCE(MIN(id), 0) FROM workflow_bill", Long.class
        );
        int newId = (minId != null && minId < 0) ? (int) (minId - 1) : -2;
        return newId;
    }

    /** 将模块字段 DTO 统一转换为字段定义实体，保留 browType 并按权威口径推导数据库类型。 */
    private WorkflowBillField toFieldEntity(FieldDefinitionDTO fieldDTO, Long billId, int order) {
        WorkflowBillField field = new WorkflowBillField();
        field.setBillid(billId);
        field.setFieldname(fieldDTO.getFieldname());
        field.setFielddbname("field" + String.format("%04d", order));
        field.setFieldhtmltype(fieldDTO.getFieldhtmltype());
        field.setFieldtype(fieldDTO.getFieldtype());
        field.setBrowtype(fieldDTO.getBrowtype());
        field.setFielddbtype(FieldTypeMeta.getDbType(
            fieldDTO.getFieldhtmltype(), fieldDTO.getFieldtype(), fieldDTO.getBrowtype()));
        field.setFieldlen(fieldDTO.getFieldlen());
        field.setDecimaldigit(fieldDTO.getDecimaldigit());
        field.setIsnull(Boolean.TRUE.equals(fieldDTO.getRequired()) ? 1 : 0);
        field.setDefaultvalue(fieldDTO.getDefaultvalue());
        field.setDsporder(fieldDTO.getDsporder());
        field.setSelectitem(fieldDTO.getOptions() != null ? String.join(",", fieldDTO.getOptions()) : null);
        return field;
    }

}
