package org.springblade.formmode.service;

import com.baomidou.mybatisplus.spring.service.IService;
import org.springblade.formmode.entity.FormForeignKey;

import java.util.List;

/**
 * 表单外键配置服务（元数据，不生成物理外键约束）
 */
public interface IFormForeignKeyService extends IService<FormForeignKey> {

    /** 按表单ID查询有效外键配置 */
    List<FormForeignKey> getByFormId(String formId);

    /** 整体替换某表单的外键配置 */
    boolean saveAll(String formId, List<FormForeignKey> list);
}
