package org.springblade.workflow.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.springblade.workflow.entity.WfTimeoutRecalcSnapshot;

/**
 * 超时历史重算快照 Mapper（运维数据，不做租户行隔离；tenant_id 仅展示）。
 */
@InterceptorIgnore(tenantLine = "true")
public interface WfTimeoutRecalcSnapshotMapper extends BaseMapper<WfTimeoutRecalcSnapshot> {
}
