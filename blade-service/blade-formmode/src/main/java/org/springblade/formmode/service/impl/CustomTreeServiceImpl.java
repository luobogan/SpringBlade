package org.springblade.formmode.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springblade.core.secure.utils.SecureUtil;
import org.springblade.core.tool.utils.Func;
import org.springblade.core.tool.utils.StringUtil;
import org.springblade.formmode.entity.ModeCustomTree;
import org.springblade.formmode.mapper.ModeCustomTreeMapper;
import org.springblade.formmode.service.ICustomTreeService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 自定义树服务实现
 */
@Service
@RequiredArgsConstructor
public class CustomTreeServiceImpl implements ICustomTreeService {

    private final ModeCustomTreeMapper customTreeMapper;
    private final JdbcTemplate jdbcTemplate;

    private static final Pattern SAFE_IDENT = Pattern.compile("^[A-Za-z0-9_]+$");
    private static final Pattern DANGEROUS_SQL = Pattern.compile(
        "(?i)(;|\\b(insert|update|delete|drop|alter|create|truncate|grant|revoke|call|replace|merge|rename|exec|execute)\\s|\\binto\\s+(outfile|dumpfile)\\b|\\bload_file\\s*\\()");

    private static String currentTenant() {
        return Func.toStr(SecureUtil.getTenantId(), "000000");
    }

    /**
     * 数据 SQL 只允许单条只读 SELECT，防止配置表被篡改后执行写操作/多语句。
     */
    private static void assertSelectOnly(String sql, String source) {
        if (StringUtil.isBlank(sql)) {
            throw new IllegalArgumentException(source + " SQL 为空");
        }
        String trimmed = sql.trim();
        String upper = trimmed.toUpperCase();
        if (!(upper.startsWith("SELECT") || upper.startsWith("WITH"))) {
            throw new IllegalArgumentException(source + " 仅允许只读 SELECT 查询语句");
        }
        if (DANGEROUS_SQL.matcher(trimmed).find()) {
            throw new IllegalArgumentException(source + " 包含禁止的 SQL 片段");
        }
    }

    @Override
    public List<ModeCustomTree> getCustomTrees(Long modeId) {
        return customTreeMapper.selectList(
            new LambdaQueryWrapper<ModeCustomTree>()
                .eq(ModeCustomTree::getModeid, modeId.intValue())
                .orderByAsc(ModeCustomTree::getDsporder)
        );
    }

    @Override
    public boolean saveCustomTree(ModeCustomTree customTree) {
        String tenantId = currentTenant();
        if (customTree.getId() != null) {
            ModeCustomTree existing = customTreeMapper.selectById(customTree.getId());
            if (existing == null || !tenantId.equals(Func.toStr(existing.getTenantId(), "000000"))) {
                return false;
            }
            customTree.setTenantId(Func.toStr(existing.getTenantId(), "000000"));
            return customTreeMapper.updateById(customTree) > 0;
        }
        // 新增强制写入当前租户，忽略请求体 tenantId
        customTree.setTenantId(tenantId);
        return customTreeMapper.insert(customTree) > 0;
    }

    @Override
    public boolean deleteCustomTree(Long treeId) {
        ModeCustomTree existing = customTreeMapper.selectById(treeId);
        if (existing == null) {
            return false;
        }
        if (!currentTenant().equals(Func.toStr(existing.getTenantId(), "000000"))) {
            return false;
        }
        return customTreeMapper.deleteById(treeId) > 0;
    }

    @Override
    public List<Map<String, Object>> getTreeData(Long treeId) {
        ModeCustomTree tree = customTreeMapper.selectById(treeId);
        if (tree == null || tree.getDatasql() == null) {
            return List.of();
        }
        assertSelectOnly(tree.getDatasql(), "自定义树数据 SQL");
        // 执行自定义SQL查询树数据
        return jdbcTemplate.queryForList(tree.getDatasql());
    }

}
