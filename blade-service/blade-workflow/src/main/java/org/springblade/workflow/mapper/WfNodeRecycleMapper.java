package org.springblade.workflow.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.springblade.workflow.entity.WfNodeRecycle;

/**
 * 流程节点回收站 Mapper（不做租户行隔离，与流程模板类数据同口径）。
 */
@InterceptorIgnore(tenantLine = "true")
public interface WfNodeRecycleMapper extends BaseMapper<WfNodeRecycle> {
}
