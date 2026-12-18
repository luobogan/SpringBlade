package org.springblade.workflow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springblade.workflow.entity.WfInstance;

/**
 * 流程实例 Mapper
 */
public interface WfInstanceMapper extends BaseMapper<WfInstance> {

	/**
	 * 按主键读取表单结构版本（原生 SQL，绕过逻辑删除过滤）。
	 * ACT 读源下 ACT_HI_PROCINST 不带 form_version，测试实例/已软删实例也需按原版本回显。
	 */
	@Select("SELECT form_version FROM wf_instance WHERE id = #{id}")
	Integer selectFormVersionRaw(@Param("id") Long id);

}