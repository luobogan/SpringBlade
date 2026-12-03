package org.springblade.formmode.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.springblade.formmode.entity.FormForeignKey;

/**
 * 表单外键配置 Mapper
 */
@Mapper
public interface FormForeignKeyMapper extends BaseMapper<FormForeignKey> {
}
