package org.springblade.formmode.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springblade.core.secure.utils.SecureUtil;
import org.springblade.core.tool.utils.Func;
import org.springblade.formmode.entity.ModeCustomSearch;
import org.springblade.formmode.mapper.ModeCustomSearchMapper;
import org.springblade.formmode.service.ICustomSearchService;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 自定义搜索服务实现
 */
@Service
@RequiredArgsConstructor
public class CustomSearchServiceImpl implements ICustomSearchService {

    private final ModeCustomSearchMapper customSearchMapper;

    private static String currentTenant() {
        return Func.toStr(SecureUtil.getTenantId(), "000000");
    }

    @Override
    public List<ModeCustomSearch> getCustomSearches(Long modeId) {
        return customSearchMapper.selectList(
            new LambdaQueryWrapper<ModeCustomSearch>()
                .eq(ModeCustomSearch::getModeid, modeId.intValue())
                .orderByAsc(ModeCustomSearch::getDsporder)
        );
    }

    @Override
    public boolean saveCustomSearch(ModeCustomSearch customSearch) {
        String tenantId = currentTenant();
        if (customSearch.getId() != null) {
            ModeCustomSearch existing = customSearchMapper.selectById(customSearch.getId());
            if (existing == null || !tenantId.equals(Func.toStr(existing.getTenantId(), "000000"))) {
                return false;
            }
            customSearch.setTenantId(Func.toStr(existing.getTenantId(), "000000"));
            return customSearchMapper.updateById(customSearch) > 0;
        }
        // 新增强制写入当前租户，忽略请求体 tenantId
        customSearch.setTenantId(tenantId);
        return customSearchMapper.insert(customSearch) > 0;
    }

    @Override
    public boolean deleteCustomSearch(Long searchId) {
        ModeCustomSearch existing = customSearchMapper.selectById(searchId);
        if (existing == null) {
            return false;
        }
        if (!currentTenant().equals(Func.toStr(existing.getTenantId(), "000000"))) {
            return false;
        }
        return customSearchMapper.deleteById(searchId) > 0;
    }

}
