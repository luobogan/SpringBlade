package org.springblade.formmode.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springblade.core.boot.ctrl.BladeController;
import org.springblade.core.secure.annotation.PreAuth;
import org.springblade.core.tool.api.R;
import org.springblade.formmode.service.IFormStructureVersionService;
import org.springblade.formmode.vo.FormStructureDiffVO;
import org.springblade.formmode.vo.FormStructureLogVO;
import org.springblade.formmode.vo.FormStructureVersionVO;
import org.springblade.workflow.constant.WorkflowConstant;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 表单建模结构版本与变更日志接口。
 */
@RestController
@RequestMapping({"/api/blade-formmode/form-structure-version", "/form-structure-version"})
@Tag(name = "表单结构版本", description = "表单建模的版本历史、差异对比、回滚与日志")
@RequiredArgsConstructor
public class FormStructureVersionController extends BladeController {

	private final IFormStructureVersionService versionService;

	@GetMapping("/list/{formId}")
	@PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)
	public R<IPage<FormStructureVersionVO>> list(
		@PathVariable Long formId,
		@RequestParam(defaultValue = "1") Integer current,
		@RequestParam(defaultValue = "20") Integer size) {
		return R.data(versionService.listVersions(formId, current, size));
	}

	@GetMapping("/{versionId}")
	@PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)
	public R<FormStructureVersionVO> detail(@PathVariable Long versionId) {
		FormStructureVersionVO vo = versionService.getVersion(versionId);
		return vo == null ? R.fail("版本不存在") : R.data(vo);
	}

	@GetMapping("/diff")
	@PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)
	public R<FormStructureDiffVO> diff(
		@RequestParam Long fromId,
		@RequestParam Long toId) {
		return R.data(versionService.diff(fromId, toId));
	}

	/**
	 * 表单设置整体保存完成后统一捕获版本。
	 * 前端逐字段保存时通过 skipVersion 抑制字段级捕获，最后调用本接口生成一个版本。
	 */
	@PostMapping("/capture/{formId}")
	@PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)
	public R<Boolean> capture(
		@PathVariable Long formId,
		@RequestParam(required = false, defaultValue = "保存表单结构") String summary) {
		versionService.capture(formId, "UPDATE", summary);
		return R.data(true);
	}

	@PostMapping("/{versionId}/rollback")
	@PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)
	public R<Boolean> rollback(@PathVariable Long versionId) {
		return versionService.rollback(versionId)
			? R.data(true, "已回滚到目标版本")
			: R.fail("版本不存在");
	}

	@GetMapping("/logs/{formId}")
	@PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)
	public R<IPage<FormStructureLogVO>> logs(
		@PathVariable Long formId,
		@RequestParam(defaultValue = "1") Integer current,
		@RequestParam(defaultValue = "20") Integer size,
		@RequestParam(required = false) String action) {
		return R.data(versionService.listLogs(formId, current, size, action));
	}
}
