package org.springblade.formmode.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.core.secure.annotation.PreAuth;
import org.springblade.core.tool.api.R;
import org.springblade.workflow.constant.WorkflowConstant;
import org.springblade.formmode.entity.FieldDefinition;
import org.springblade.formmode.service.IFieldDefinitionService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 字段定义控制器
 * 提供字段定义的 CRUD 操作
 */
@RestController
@RequestMapping("/field-definition")
@PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)
@Tag(name = "字段定义管理", description = "字段定义管理")
@RequiredArgsConstructor
@Slf4j
public class FieldDefinitionController {

    private final IFieldDefinitionService fieldDefinitionService;

    /**
     * 获取字段列表
     */
    @GetMapping
    @Operation(summary = "获取字段列表", description = "根据表单ID获取字段定义列表")
    public R<List<FieldDefinition>> list(
            @Parameter(description = "表单ID") @RequestParam String formId) {
        List<FieldDefinition> list = fieldDefinitionService.getByFormId(formId);
        return R.data(list);
    }

    /**
     * 获取字段类型列表（权威 HTML 类型 + 详细类型）
     */
    @GetMapping("/field-types")
    @Operation(summary = "获取字段类型列表", description = "获取字段HTML类型与详细类型组合")
    public R<List<Map<String, Object>>> fieldTypes() {
        return R.data(org.springblade.formmode.constant.FieldTypeMeta.fieldTypes());
    }

    /**
     * 获取浏览框类型列表
     */
    @GetMapping("/browser-types")
    @Operation(summary = "获取浏览框类型列表", description = "获取浏览按钮类型列表")
    public R<List<Map<String, Object>>> browserTypes() {
        return R.data(org.springblade.formmode.constant.FieldTypeMeta.browserTypes());
    }

    /**
     * 获取字段详情
     */
    @GetMapping("/{id}")
    @Operation(summary = "获取字段详情", description = "根据ID获取字段定义详情")
    public R<FieldDefinition> getById(
            @Parameter(description = "字段ID") @PathVariable Long id) {
        FieldDefinition fieldDefinition = fieldDefinitionService.getById(id);
        return R.data(fieldDefinition);
    }

    /**
     * 创建字段
     */
    @PostMapping
    @Operation(summary = "创建字段", description = "创建新的字段定义")
    public R<FieldDefinition> create(
            @RequestBody FieldDefinition fieldDefinition,
            @RequestParam(required = false, defaultValue = "false") boolean skipVersion) {
        org.springblade.formmode.service.impl.FormStructureVersionServiceImpl.setSkipCapture(skipVersion);
        try {
            fieldDefinitionService.normalizeFieldDefinition(fieldDefinition);
            boolean result = fieldDefinitionService.createFieldWithColumn(fieldDefinition);
            return result ? R.data(fieldDefinition, "字段创建成功") : R.fail("字段创建失败");
        } catch (ServiceException e) {
            return R.fail(e.getMessage());
        } finally {
            org.springblade.formmode.service.impl.FormStructureVersionServiceImpl.clearSkipCapture();
        }
    }

    /**
     * 更新字段
     */
    @PutMapping("/{id}")
    @Operation(summary = "更新字段", description = "更新字段定义")
    public R<FieldDefinition> update(
            @Parameter(description = "字段ID") @PathVariable Long id,
            @RequestBody FieldDefinition fieldDefinition,
            @RequestParam(required = false, defaultValue = "false") boolean skipVersion) {
        org.springblade.formmode.service.impl.FormStructureVersionServiceImpl.setSkipCapture(skipVersion);
        try {
            fieldDefinition.setId(id);
            fieldDefinitionService.normalizeFieldDefinition(fieldDefinition);
            boolean result = fieldDefinitionService.updateFieldWithColumn(fieldDefinition);
            return result ? R.data(fieldDefinition, "字段更新成功") : R.fail("字段更新失败");
        } catch (ServiceException e) {
            return R.fail(e.getMessage());
        } finally {
            org.springblade.formmode.service.impl.FormStructureVersionServiceImpl.clearSkipCapture();
        }
    }

    /**
     * 删除字段
     */
    @DeleteMapping("/{id}")
    @Operation(summary = "删除字段", description = "删除字段定义")
    public R<Boolean> delete(
            @Parameter(description = "字段ID") @PathVariable Long id,
            @RequestParam(required = false, defaultValue = "false") boolean skipVersion) {
        org.springblade.formmode.service.impl.FormStructureVersionServiceImpl.setSkipCapture(skipVersion);
        try {
            boolean result = fieldDefinitionService.deleteFieldWithColumn(id);
            return result ? R.success("字段删除成功") : R.fail("字段删除失败");
        } finally {
            org.springblade.formmode.service.impl.FormStructureVersionServiceImpl.clearSkipCapture();
        }
    }

    /**
     * 批量删除字段
     * 前端传参格式：{"ids": ["1", "2"]}
     */
    @PostMapping("/batch-delete")
    @Operation(summary = "批量删除字段", description = "批量删除字段定义（逻辑删除）")
    public R<Boolean> batchDelete(@RequestBody Map<String, Object> request) {
        try {
            @SuppressWarnings("unchecked")
            List<Integer> idList = (List<Integer>) request.get("ids");
            if (idList == null || idList.isEmpty()) {
                return R.fail("请选择要删除的字段");
            }
            List<Long> longIds = idList.stream()
                    .map(id -> Long.valueOf(id.longValue()))
                    .collect(Collectors.toList());
            boolean result = fieldDefinitionService.batchDeleteFieldWithColumn(longIds);
            return result ? R.success("批量删除成功") : R.fail("批量删除失败");
        } catch (Exception e) {
            log.error("批量删除字段失败", e);
            return R.fail("批量删除失败：" + e.getMessage());
        }
    }

    /**
     * 根据表单ID获取字段列表（前端调用）
     */
    @GetMapping("/by-form/{formId}")
    @PreAuth(WorkflowConstant.HAS_AUTH)
    @Operation(summary = "根据表单ID获取字段", description = "根据表单ID获取字段定义列表")
    public R<List<FieldDefinition>> getByFormId(
            @Parameter(description = "表单ID") @PathVariable String formId) {
        try {
            List<FieldDefinition> list = fieldDefinitionService.getByFormId(formId);
            return R.data(list);
        } catch (Exception e) {
            log.error("获取字段失败: formId={}", formId, e);
            return R.fail("获取字段失败: " + e.getMessage());
        }
    }

    /**
     * 判断字段配置是否完成：至少存在一个可用字段。
     *
     * <p>数据编辑界面的操作按钮显示、新增/编辑/单元格更新写接口均以此口径为准。</p>
     */
    @GetMapping("/configured/{formId}")
    @PreAuth(WorkflowConstant.HAS_AUTH)
    @Operation(summary = "判断字段配置是否完成", description = "至少存在一个可用字段定义")
    public R<Boolean> configured(@PathVariable String formId) {
        try {
            return R.data(fieldDefinitionService.isConfigured(formId));
        } catch (Exception e) {
            log.error("判断字段配置失败: formId={}", formId, e);
            return R.data(false);
        }
    }

    /**
     * 根据表单ID和是否主表字段获取字段列表
     */
    @GetMapping("/by-form/{formId}/is-main/{isMain}")
    @PreAuth(WorkflowConstant.HAS_AUTH)
    @Operation(summary = "根据表单ID和isMain获取字段", description = "根据表单ID和是否主表字段获取字段定义列表")
    public R<List<FieldDefinition>> getByFormIdAndIsMain(
            @Parameter(description = "表单ID") @PathVariable String formId,
            @Parameter(description = "是否主表字段（1-主表，0-明细表）") @PathVariable Integer isMain) {
        try {
            List<FieldDefinition> list = fieldDefinitionService.getByFormIdAndIsMain(formId, isMain);
            return R.data(list);
        } catch (Exception e) {
            log.error("获取字段失败: formId={}, isMain={}", formId, isMain, e);
            return R.fail("获取字段失败: " + e.getMessage());
        }
    }
}
