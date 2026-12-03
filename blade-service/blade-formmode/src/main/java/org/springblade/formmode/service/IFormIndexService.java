package org.springblade.formmode.service;

import com.baomidou.mybatisplus.spring.service.IService;
import org.springblade.formmode.entity.FormIndex;

import java.util.List;

/**
 * 表单索引配置服务：保存元数据并把索引差异同步到物理表
 */
public interface IFormIndexService extends IService<FormIndex> {

    /** 按表单ID查询有效索引配置 */
    List<FormIndex> getByFormId(String formId);

    /** 整体替换索引配置，并把变更同步到主表/明细表 DDL */
    boolean saveAll(String formId, List<FormIndex> list);
}
