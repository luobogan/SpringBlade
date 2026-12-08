package org.springblade.workflow.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.springblade.workflow.entity.WfNodeConfigAudit;

/**
 * 流程节点配置变更审计日志 Mapper。
 *
 * <p>与流程模板类数据同口径：不做租户行隔离，避免 DataScope NPE。
 * 审计记录本身带 tenant_id 字段，仅用于展示。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface WfNodeConfigAuditMapper extends BaseMapper<WfNodeConfigAudit> {
}
