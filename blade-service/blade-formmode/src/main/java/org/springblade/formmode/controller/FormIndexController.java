package org.springblade.formmode.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springblade.core.tool.api.R;
import org.springblade.formmode.entity.FormIndex;
import org.springblade.formmode.service.IFormIndexService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 表单索引配置控制器
 */
@RestController
@RequestMapping("/form-index")
@Tag(name = "表单索引配置", description = "表单开发索引配置及物理索引同步")
@RequiredArgsConstructor
public class FormIndexController {

    private final IFormIndexService formIndexService;

    @GetMapping("/by-form/{formId}")
    @Operation(summary = "按表单查询索引配置")
    public R<List<FormIndex>> getByFormId(
            @Parameter(description = "表单ID") @PathVariable String formId) {
        return R.data(formIndexService.getByFormId(formId));
    }

    @PostMapping("/save")
    @Operation(summary = "保存索引配置并同步物理索引（整体替换）")
    public R<Boolean> save(
            @Parameter(description = "表单ID") @RequestParam String formId,
            @RequestBody List<FormIndex> list) {
        return formIndexService.saveAll(formId, list)
                ? R.success("保存成功") : R.fail("保存失败");
    }
}
