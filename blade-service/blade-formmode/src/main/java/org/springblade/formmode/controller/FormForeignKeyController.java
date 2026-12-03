package org.springblade.formmode.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springblade.core.tool.api.R;
import org.springblade.formmode.entity.FormForeignKey;
import org.springblade.formmode.service.IFormForeignKeyService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 表单外键配置控制器
 */
@RestController
@RequestMapping("/form-foreign-key")
@Tag(name = "表单外键配置", description = "表单开发外键元数据配置")
@RequiredArgsConstructor
public class FormForeignKeyController {

    private final IFormForeignKeyService formForeignKeyService;

    @GetMapping("/by-form/{formId}")
    @Operation(summary = "按表单查询外键配置")
    public R<List<FormForeignKey>> getByFormId(
            @Parameter(description = "表单ID") @PathVariable String formId) {
        return R.data(formForeignKeyService.getByFormId(formId));
    }

    @PostMapping("/save")
    @Operation(summary = "保存表单外键配置（整体替换）")
    public R<Boolean> save(
            @Parameter(description = "表单ID") @RequestParam String formId,
            @RequestBody List<FormForeignKey> list) {
        return formForeignKeyService.saveAll(formId, list)
                ? R.success("保存成功") : R.fail("保存失败");
    }
}
