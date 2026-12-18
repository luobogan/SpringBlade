package org.springblade.formmode.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.core.tool.utils.StringUtil;
import org.springblade.formmode.entity.FormIndex;
import org.springblade.formmode.entity.WorkflowBill;
import org.springblade.formmode.mapper.FormIndexMapper;
import org.springblade.formmode.service.IDynamicTableService;
import org.springblade.formmode.service.IFormIndexService;
import org.springblade.formmode.service.IWorkflowBillService;
import org.springblade.formmode.utils.TableNameUtil;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 表单索引配置服务实现
 *
 * <p>参考 JeeLowCode：索引配置存元数据，物理索引按“期望配置 vs 库中实际索引”差异同步。
 * 与参考实现不同：只删除“旧配置中存在、新配置中已消失”的索引，避免误删动态表自带的 idx_main_id 等索引。</p>
 */
@Slf4j
@Service
public class FormIndexServiceImpl extends ServiceImpl<FormIndexMapper, FormIndex>
        implements IFormIndexService {

    private static final Pattern SAFE_IDENT = Pattern.compile("^[A-Za-z0-9_-]+$");

    private final JdbcTemplate jdbcTemplate;
    private final IDynamicTableService dynamicTableService;
    private final IWorkflowBillService workflowBillService;
    private final FormStructureDdlLogger ddlLogger;

    public FormIndexServiceImpl(JdbcTemplate jdbcTemplate, IDynamicTableService dynamicTableService,
                                IWorkflowBillService workflowBillService,
                                FormStructureDdlLogger ddlLogger) {
        this.jdbcTemplate = jdbcTemplate;
        this.dynamicTableService = dynamicTableService;
        this.workflowBillService = workflowBillService;
        this.ddlLogger = ddlLogger;
    }

    @Override
    public List<FormIndex> getByFormId(String formId) {
        LambdaQueryWrapper<FormIndex> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(FormIndex::getFormId, Long.valueOf(formId));
        wrapper.ne(FormIndex::getIsDeleted, 1);
        wrapper.ne(FormIndex::getStatus, -1);
        wrapper.orderByAsc(FormIndex::getDetailTable, FormIndex::getIndexName);
        return this.list(wrapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean saveAll(String formId, List<FormIndex> list) {
        Long formIdLong = Long.valueOf(formId);
        List<FormIndex> oldList = getByFormId(formId);

        // 整体替换元数据
        LambdaQueryWrapper<FormIndex> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(FormIndex::getFormId, formIdLong);
        List<FormIndex> allOld = this.list(wrapper);
        if (!allOld.isEmpty()) {
            allOld.forEach(item -> {
                item.setIsDeleted(1);
                item.setStatus(-1);
            });
            this.updateBatchById(allOld);
        }

        List<FormIndex> normalized = normalize(formIdLong, list);
        if (!normalized.isEmpty()) {
            this.saveBatch(normalized);
        }

        syncPhysicalIndexes(formId, oldList, normalized);
        return true;
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    private List<FormIndex> normalize(Long formId, List<FormIndex> list) {
        List<FormIndex> result = new ArrayList<>();
        if (list == null || list.isEmpty()) {
            return result;
        }
        for (FormIndex source : list) {
            if (source == null) {
                continue;
            }
            String name = trim(source.getIndexName());
            String fields = trim(source.getIndexFieldCodeList());
            if (StringUtil.isBlank(name) || StringUtil.isBlank(fields)) {
                continue;
            }
            if (!SAFE_IDENT.matcher(name).matches()) {
                throw new ServiceException("索引名称仅支持字母、数字、下划线和短横线: " + name);
            }
            LinkedHashSet<String> fieldSet = new LinkedHashSet<>();
            for (String raw : fields.split(",")) {
                String field = trim(raw);
                if (StringUtil.isBlank(field)) {
                    continue;
                }
                if (!SAFE_IDENT.matcher(field).matches()) {
                    throw new ServiceException("索引字段仅支持字母、数字、下划线和短横线: " + field);
                }
                fieldSet.add(field);
            }
            if (fieldSet.isEmpty()) {
                continue;
            }
            FormIndex item = new FormIndex();
            item.setFormId(formId);
            item.setDetailTable(source.getDetailTable() == null || source.getDetailTable() < 0
                    ? 0 : source.getDetailTable());
            item.setIndexName(name);
            item.setIndexFieldCodeList(fieldSet.stream().collect(Collectors.joining(",")));
            item.setIndexType("unique".equalsIgnoreCase(source.getIndexType()) ? "unique" : "normal");
            item.setIsDeleted(0);
            item.setStatus(1);
            result.add(item);
        }
        return result;
    }

    private void syncPhysicalIndexes(String formId, List<FormIndex> oldList, List<FormIndex> newList) {
        Map<Integer, Set<String>> oldNamesByScope = groups(oldList);
        Map<Integer, Set<String>> newNamesByScope = groups(newList);

        // 1. 删除已从配置中移除的索引（仅处理本服务曾经管理过的名称）
        for (Map.Entry<Integer, Set<String>> entry : oldNamesByScope.entrySet()) {
            String tableName = resolveTable(formId, entry.getKey());
            if (StringUtil.isBlank(tableName) || !dynamicTableService.tableExists(tableName)) {
                continue;
            }
            Set<String> existing = existingIndexNames(tableName);
            for (String name : entry.getValue()) {
                if (!newNamesByScope.getOrDefault(entry.getKey(), new HashSet<>()).contains(name)
                        && existing.contains(name)) {
                    dropIndex(tableName, name);
                }
            }
        }

        // 2. 期望索引：存在则先删后建，保证字段/类型变更生效
        for (FormIndex index : newList) {
            String tableName = resolveTable(formId, index.getDetailTable());
            if (StringUtil.isBlank(tableName) || !dynamicTableService.tableExists(tableName)) {
                log.warn("[form-index] 物理表不存在，跳过索引同步: table={}, index={}", tableName, index.getIndexName());
                continue;
            }
            String name = index.getIndexName().toLowerCase(Locale.ROOT);
            if (existingIndexNames(tableName).contains(name)) {
                dropIndex(tableName, name);
            }
            createIndex(tableName, index, name);
        }
    }

    private Map<Integer, Set<String>> groups(List<FormIndex> list) {
        Map<Integer, Set<String>> map = new HashMap<>();
        if (list == null) {
            return map;
        }
        for (FormIndex item : list) {
            if (StringUtil.isBlank(item.getIndexName())) {
                continue;
            }
            int scope = item.getDetailTable() == null ? 0 : item.getDetailTable();
            map.computeIfAbsent(scope, k -> new HashSet<>())
                    .add(item.getIndexName().toLowerCase(Locale.ROOT));
        }
        return map;
    }

    private String resolveTable(String formId, Integer detailTable) {
        // billId 与物理表名不一定同号（如 billId=4 -> formtable_main_5），必须以表单定义的 tableName 为准
        WorkflowBill bill = workflowBillService.getById(Long.valueOf(formId));
        String mainTable = bill == null ? null : bill.getTableName();
        if (StringUtil.isBlank(mainTable)) {
            return null;
        }
        if (detailTable == null || detailTable == 0) {
            return mainTable;
        }
        return TableNameUtil.getDetailTableName(mainTable, detailTable);
    }

    private Set<String> existingIndexNames(String tableName) {
        List<String> names = jdbcTemplate.queryForList(
                "SELECT DISTINCT INDEX_NAME FROM information_schema.STATISTICS "
                        + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND INDEX_NAME <> 'PRIMARY'",
                String.class, tableName);
        return names.stream().map(n -> n.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
    }

    private void dropIndex(String tableName, String indexName) {
        String sql = "DROP INDEX `" + indexName + "` ON `" + tableName + "`";
        try {
            jdbcTemplate.execute(sql);
            log.info("[form-index] 已删除物理索引: {}.{}", tableName, indexName);
            ddlLogger.log(tableName, "删除索引 " + indexName, java.util.Collections.singletonList(sql), true, null);
        } catch (Exception e) {
            ddlLogger.log(tableName, "删除索引 " + indexName + " 失败", java.util.Collections.singletonList(sql), false, e.getMessage());
            throw new ServiceException("删除物理索引失败: " + tableName + "." + indexName + " - " + e.getMessage());
        }
    }

    private void createIndex(String tableName, FormIndex index, String indexName) {
        String columns = Arrays.stream(index.getIndexFieldCodeList().split(","))
                .map(FormIndexServiceImpl::trim)
                .filter(f -> !StringUtil.isBlank(f))
                .map(f -> "`" + f + "`")
                .collect(Collectors.joining(","));
        String type = "unique".equalsIgnoreCase(index.getIndexType()) ? "UNIQUE INDEX" : "INDEX";
        String sql = "CREATE " + type + " `" + indexName + "` ON `" + tableName + "` (" + columns + ")";
        try {
            jdbcTemplate.execute(sql);
            log.info("[form-index] 已创建物理索引: {}.{} ({})", tableName, indexName, columns);
            ddlLogger.log(tableName, "创建索引 " + indexName, java.util.Collections.singletonList(sql), true, null);
        } catch (Exception e) {
            ddlLogger.log(tableName, "创建索引 " + indexName + " 失败", java.util.Collections.singletonList(sql), false, e.getMessage());
            throw new ServiceException("创建物理索引失败: " + tableName + "." + indexName + " - " + e.getMessage());
        }
    }
}
