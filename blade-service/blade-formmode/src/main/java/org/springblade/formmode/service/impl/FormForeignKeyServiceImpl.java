package org.springblade.formmode.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.springblade.formmode.entity.FormForeignKey;
import org.springblade.formmode.mapper.FormForeignKeyMapper;
import org.springblade.formmode.service.IFormForeignKeyService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springblade.core.tool.utils.StringUtil;

import java.util.List;

/**
 * 表单外键配置服务实现
 */
@Slf4j
@Service
public class FormForeignKeyServiceImpl extends ServiceImpl<FormForeignKeyMapper, FormForeignKey>
        implements IFormForeignKeyService {

    @Override
    public List<FormForeignKey> getByFormId(String formId) {
        LambdaQueryWrapper<FormForeignKey> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(FormForeignKey::getFormId, Long.valueOf(formId));
        wrapper.ne(FormForeignKey::getIsDeleted, 1);
        wrapper.orderByAsc(FormForeignKey::getDetailTable, FormForeignKey::getFieldCode);
        return this.list(wrapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean saveAll(String formId, List<FormForeignKey> list) {
        Long formIdLong = Long.valueOf(formId);
        // 整体替换：逻辑删除旧配置
        LambdaQueryWrapper<FormForeignKey> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(FormForeignKey::getFormId, formIdLong);
        List<FormForeignKey> oldList = this.list(wrapper);
        if (!oldList.isEmpty()) {
            oldList.forEach(item -> {
                item.setIsDeleted(1);
                item.setStatus(-1);
            });
            this.updateBatchById(oldList);
        }

        if (list == null || list.isEmpty()) {
            return true;
        }
        for (FormForeignKey item : list) {
            if (StringUtil.isBlank(item.getFieldCode()) || StringUtil.isBlank(item.getMainTable())) {
                continue;
            }
            item.setId(IdWorker.getId());
            item.setFormId(formIdLong);
            item.setDetailTable(item.getDetailTable() == null ? 0 : item.getDetailTable());
            item.setMainField(StringUtil.isBlank(item.getMainField()) ? "id" : item.getMainField());
            item.setIsDeleted(0);
            item.setStatus(1);
        }
        return this.saveBatch(list);
    }
}
