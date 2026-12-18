package org.springblade.formmode.service.impl;

import lombok.RequiredArgsConstructor;
import org.springblade.formmode.entity.ModeBrowser;
import org.springblade.formmode.mapper.ModeBrowserMapper;
import org.springblade.formmode.service.IBrowserService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 浏览框服务实现
 *
 * 对应 既有规范 的 FormModeBrowserUtil
 */
@Service
@RequiredArgsConstructor
public class BrowserServiceImpl implements IBrowserService {

    private final ModeBrowserMapper modeBrowserMapper;
    private final JdbcTemplate jdbcTemplate;

    private static final Pattern SAFE_IDENT = Pattern.compile("^[A-Za-z0-9_]+$");
    private static final Pattern DANGEROUS_SQL = Pattern.compile(
        "(?i)(;|\\b(insert|update|delete|drop|alter|create|truncate|grant|revoke|call|replace|merge|rename|exec|execute)\\s|\\binto\\s+(outfile|dumpfile)\\b|\\bload_file\\s*\\()");

    /**
     * 浏览框配置 SQL 仅允许单条只读 SELECT，防止配置被篡改后执行写操作/多语句。
     */
    private static void assertSelectOnly(String sql, String source) {
        if (sql == null || sql.isBlank()) {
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

    private static String safeIdent(String ident, String fallback) {
        if (ident != null && !ident.isBlank() && SAFE_IDENT.matcher(ident.trim()).matches()) {
            return ident.trim();
        }
        return fallback;
    }

    @Override
    public List<Map<String, Object>> queryBrowserData(Long browserId, Map<String, Object> params) {
        ModeBrowser browser = modeBrowserMapper.selectById(browserId);
        if (browser == null) {
            return List.of();
        }

        // SQL数据源
        if ("0".equals(browser.getDatafrom()) && browser.getSqltext() != null && !browser.getSqltext().isBlank()) {
            assertSelectOnly(browser.getSqltext(), "浏览框数据 SQL");
            return jdbcTemplate.queryForList(browser.getSqltext());
        }

        return List.of();
    }

    @Override
    public Map<String, Object> getBrowserDataById(Long browserId, String value) {
        ModeBrowser browser = modeBrowserMapper.selectById(browserId);
        if (browser == null || browser.getSqltext() == null) {
            return null;
        }
        assertSelectOnly(browser.getSqltext(), "浏览框数据 SQL");

        // 添加WHERE条件查询单条
        String sql = browser.getSqltext();
        String keyField = browser.getKeyfield() != null ? browser.getKeyfield() : "id";
        sql = "SELECT * FROM (" + sql + ") _b WHERE " + safeIdent(keyField, "id") + " = ?";

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql, value);
        return rows.isEmpty() ? null : rows.get(0);
    }

    @Override
    public List<Map<String, Object>> searchBrowserDataByName(Long browserId, String keyword, Map<String, Object> params) {
        ModeBrowser browser = modeBrowserMapper.selectById(browserId);
        if (browser == null || browser.getSqltext() == null) {
            return List.of();
        }
        assertSelectOnly(browser.getSqltext(), "浏览框数据 SQL");

        String showField = browser.getShowfield() != null ? browser.getShowfield() : "name";
        String sql = browser.getSqltext();
        String field = safeIdent(showField, "name");

        // 添加LIKE搜索条件（参数绑定，避免拼接注入）
        if (keyword != null && !keyword.isBlank()) {
            boolean hasWhere = sql.toUpperCase().contains("WHERE");
            sql += (hasWhere ? " AND " : " WHERE ") + field + " LIKE ?";
            return jdbcTemplate.queryForList(sql, "%" + keyword + "%");
        }

        return jdbcTemplate.queryForList(sql);
    }

    @Override
    public List<Map<String, Object>> executeBrowserSql(String sqlText, Map<String, Object> params) {
        assertSelectOnly(sqlText, "浏览框数据 SQL");
        return jdbcTemplate.queryForList(sqlText);
    }

    @Override
    public List<Map<String, Object>> getBrowserTypes() {
        List<Map<String, Object>> result = new ArrayList<>();

        // ========== 人员类别 ==========
        Map<String, Object> category1 = new HashMap<>();
        category1.put("categoryId", "personnel");
        category1.put("categoryName", "人员");
        List<Map<String, Object>> personnelTypes = new ArrayList<>();
        addType(personnelTypes, 1, "人力资源", "personnel");
        addType(personnelTypes, 161, "多人力资源", "personnel");
        addType(personnelTypes, 162, "应聘人", "personnel");
        addType(personnelTypes, 163, "多角色", "personnel");
        addType(personnelTypes, 165, "人力资源条件", "personnel");
        addType(personnelTypes, 166, "角色人员", "personnel");
        addType(personnelTypes, 167, "分权单人力资源", "personnel");
        addType(personnelTypes, 168, "分权多人力资源", "personnel");
        category1.put("types", personnelTypes);
        result.add(category1);

        // ========== 组织类别 ==========
        Map<String, Object> category2 = new HashMap<>();
        category2.put("categoryId", "organization");
        category2.put("categoryName", "组织");
        List<Map<String, Object>> orgTypes = new ArrayList<>();
        addType(orgTypes, 2, "部门", "organization");
        addType(orgTypes, 17, "多部门", "organization");
        addType(orgTypes, 18, "分部", "organization");
        addType(orgTypes, 19, "分权单部门", "organization");
        addType(orgTypes, 20, "分权多部门", "organization");
        addType(orgTypes, 21, "分权单分部", "organization");
        addType(orgTypes, 22, "分权多分部", "organization");
        addType(orgTypes, 23, "多分部", "organization");
        addType(orgTypes, 25, "办公地点", "organization");
        category2.put("types", orgTypes);
        result.add(category2);

        // ========== 流程类别 ==========
        Map<String, Object> category3 = new HashMap<>();
        category3.put("categoryId", "workflow");
        category3.put("categoryName", "流程");
        List<Map<String, Object>> workflowTypes = new ArrayList<>();
        addType(workflowTypes, 30, "流程", "workflow");
        addType(workflowTypes, 31, "多流程", "workflow");
        addType(workflowTypes, 32, "归档流程", "workflow");
        category3.put("types", workflowTypes);
        result.add(category3);

        // ========== 文档类别 ==========
        Map<String, Object> category4 = new HashMap<>();
        category4.put("categoryId", "document");
        category4.put("categoryName", "文档");
        List<Map<String, Object>> docTypes = new ArrayList<>();
        addType(docTypes, 24, "文档", "document");
        addType(docTypes, 26, "多文档", "document");
        category4.put("types", docTypes);
        result.add(category4);

        // ========== 系统类别 ==========
        Map<String, Object> category5 = new HashMap<>();
        category5.put("categoryId", "system");
        category5.put("categoryName", "系统");
        List<Map<String, Object>> sysTypes = new ArrayList<>();
        addType(sysTypes, 98, "日期", "system");
        addType(sysTypes, 99, "时间", "system");
        addType(sysTypes, 100, "省份", "system");
        addType(sysTypes, 101, "币种", "system");
        addType(sysTypes, 102, "城市", "system");
        addType(sysTypes, 103, "区县", "system");
        addType(sysTypes, 104, "年份", "system");
        addType(sysTypes, 105, "语言", "system");
        addType(sysTypes, 106, "省市区联动", "system");
        category5.put("types", sysTypes);
        result.add(category5);

        // ========== 客户类别 ==========
        Map<String, Object> category6 = new HashMap<>();
        category6.put("categoryId", "customer");
        category6.put("categoryName", "客户");
        List<Map<String, Object>> customerTypes = new ArrayList<>();
        addType(customerTypes, 16, "相关客户", "customer");
        category6.put("types", customerTypes);
        result.add(category6);

        // ========== 项目类别 ==========
        Map<String, Object> category7 = new HashMap<>();
        category7.put("categoryId", "project");
        category7.put("categoryName", "项目");
        List<Map<String, Object>> projectTypes = new ArrayList<>();
        addType(projectTypes, 8, "项目", "project");
        category7.put("types", projectTypes);
        result.add(category7);

        // ========== 资产类别 ==========
        Map<String, Object> category8 = new HashMap<>();
        category8.put("categoryId", "asset");
        category8.put("categoryName", "资产");
        List<Map<String, Object>> assetTypes = new ArrayList<>();
        addType(assetTypes, 7, "资产", "asset");
        addType(assetTypes, 57, "附件", "asset");
        category8.put("types", assetTypes);
        result.add(category8);

        // ========== 自定义类别 ==========
        Map<String, Object> category9 = new HashMap<>();
        category9.put("categoryId", "custom");
        category9.put("categoryName", "自定义");
        List<Map<String, Object>> customTypes = new ArrayList<>();
        addType(customTypes, 162, "应聘人", "custom");
        addType(customTypes, 164, "自定义浏览按钮", "custom");
        addType(customTypes, 165, "人力资源条件", "custom");
        addType(customTypes, 256, "自定义树形单选", "custom");
        addType(customTypes, 257, "自定义树形多选", "custom");
        category9.put("types", customTypes);
        result.add(category9);

        // ========== 公文类别（odoc） ==========
        // 与前端 components/FormMode/personOrg.ts 的 BROWSER_TYPE_META（258~264）一一对应：
        // 收发文单位 / 多收发文单位 / 秘密等级 / 紧急程度 / 公文类型(doc_type) / 主题分类 / 发文字号。
        // 此前后端硬编码的分类缺这一组，导致表单设计器「浏览按钮类型选择」里选不到任何 odoc 类型。
        Map<String, Object> categoryOdoc = new HashMap<>();
        categoryOdoc.put("categoryId", "odoc");
        categoryOdoc.put("categoryName", "公文");
        List<Map<String, Object>> odocTypes = new ArrayList<>();
        addType(odocTypes, 258, "收发文单位", "odoc");
        addType(odocTypes, 259, "多收发文单位", "odoc");
        addType(odocTypes, 260, "秘密等级", "odoc");
        addType(odocTypes, 261, "紧急程度", "odoc");
        addType(odocTypes, 262, "公文类型", "odoc");
        addType(odocTypes, 263, "主题分类", "odoc");
        addType(odocTypes, 264, "发文字号", "odoc");
        categoryOdoc.put("types", odocTypes);
        result.add(categoryOdoc);

        return result;
    }

    /**
     * 辅助方法：添加浏览按钮类型
     */
    private void addType(List<Map<String, Object>> list, Integer typeId, String label, String categoryId) {
        Map<String, Object> type = new HashMap<>();
        type.put("typeId", typeId);
        type.put("label", label);
        type.put("categoryId", categoryId);
        list.add(type);
    }

}
