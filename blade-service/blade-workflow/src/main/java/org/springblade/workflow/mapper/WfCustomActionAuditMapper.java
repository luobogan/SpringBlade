package org.springblade.workflow.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.springblade.workflow.entity.WfCustomActionAudit;

/**
 * 自定义接口动作审计日志 Mapper。
 *
 * <p>与 WfCustomActionMapper 同口径：流程模板类数据不做租户行隔离，避免 DataScope NPE。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface WfCustomActionAuditMapper extends BaseMapper<WfCustomActionAudit> {
}
