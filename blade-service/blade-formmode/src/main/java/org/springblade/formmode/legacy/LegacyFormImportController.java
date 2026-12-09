package org.springblade.formmode.legacy;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springblade.core.boot.ctrl.BladeController;
import org.springblade.core.secure.annotation.PreAuth;
import org.springblade.core.tool.api.R;
import org.springblade.workflow.constant.WorkflowConstant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 既有规范 表单导入控制器
 * <p>提供「列出可导入表单」与「导入指定表单」两个接口，供前端 formmanage 页面「导入」按钮调用。</p>
 */
@RestController
@RequestMapping("/form-definition/legacy")
@PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)
@Tag(name = "既有规范表单导入", description = "从 既有规范 库导入表单结构到 blade formmode")
public class LegacyFormImportController extends BladeController {

	@Autowired
	private LegacyFormImportService legacyFormImportService;

	/**
	 * 列出 既有规范 中可导入的自定义表单
	 */
	@GetMapping("/forms")
	@Operation(summary = "列出可导入的 既有规范 表单", description = "返回 既有规范 自定义表单(ID<0)列表，供前端勾选")
	public R<List<Map<String, Object>>> listForms() {
		return R.data(legacyFormImportService.listLegacyForms());
	}

	/**
	 * 导入指定 既有规范 表单
	 */
	@PostMapping("/import")
	@Operation(summary = "从 既有规范 导入指定表单", description = "按 既有规范 表单ID批量导入为 blade 表单（仅结构）")
	public R<List<Map<String, Object>>> importForms(@RequestBody Map<String, Object> body) {
		List<?> ids = body == null ? null : (List<?>) body.get("legacyFormIds");
		List<Long> longIds = new ArrayList<>();
		if (ids != null) {
			for (Object o : ids) {
				if (o instanceof Number) {
					longIds.add(((Number) o).longValue());
				} else if (o != null) {
					try {
						longIds.add(Long.parseLong(o.toString()));
					} catch (NumberFormatException ignore) {
						// ignore invalid
					}
				}
			}
		}
		return R.data(legacyFormImportService.importForms(longIds));
	}
}
