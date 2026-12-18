package org.springblade.formmode.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springblade.core.boot.ctrl.BladeController;
import org.springblade.core.secure.annotation.PreAuth;
import org.springblade.core.tool.api.R;
import org.springblade.formmode.service.IFormStructureVersionService;
import org.springblade.formmode.vo.FormSnapshotInfoVO;
import org.springblade.formmode.vo.FormStructureDiffVO;
import org.springblade.formmode.vo.FormStructureLogVO;
import org.springblade.formmode.vo.FormStructureVersionVO;
import org.springblade.formmode.vo.FormVersionConfirmVO;
import org.springblade.formmode.vo.FormVersionPreviewVO;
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
	 * 运行期回显元信息：指定版本快照是否存在 + 快照字段名集合（供前端裁剪旧单字段）。
	 * 与布局运行时读取同口径，只要求已登录。
	 */
	@GetMapping("/snapshot-info/{formId}")
	@PreAuth(WorkflowConstant.HAS_AUTH)
	public R<FormSnapshotInfoVO> snapshotInfo(
		@PathVariable Long formId,
		@RequestParam(required = false) Integer versionNo) {
		return R.data(versionService.getSnapshotInfo(formId, versionNo));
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
		boolean ok = versionService.capture(formId, "UPDATE", summary);
		return ok ? R.data(true) : R.fail("表单结构版本捕获失败，请查看服务端日志（如 changed_fields_json 字段长度不足）");
	}

	/**
	 * 捕获预览（摘要锁）：只读返回字段变更方案、下一版本号与当前结构指纹。
	 * 确认接口必须原样回传 fingerprint / nextVersionNo / planHash，服务端加锁重算后不一致即拒绝。
	 */
	@GetMapping("/preview/{formId}")
	@PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)
	public R<FormVersionPreviewVO> preview(
		@PathVariable Long formId,
		@RequestParam(required = false, defaultValue = "保存表单结构") String summary) {
		try {
			return R.data(versionService.preview(formId, "UPDATE", summary));
		} catch (IllegalArgumentException e) {
			return R.fail(e.getMessage());
		}
	}

	/**
	 * 确认捕获（摘要锁）：冲突时返回 data.conflict=true 且不创建版本，调用方需重新预览。
	 */
	@PostMapping("/confirm/{formId}")
	@PreAuth(WorkflowConstant.HAS_ROLE_WORKFLOW)
	public R<FormVersionConfirmVO> confirm(
		@PathVariable Long formId,
		@RequestParam(required = false, defaultValue = "保存表单结构") String summary,
		@RequestParam String expectedFingerprint,
		@RequestParam Integer expectedNextVersionNo,
		@RequestParam String expectedPlanHash) {
		try {
			return R.data(versionService.confirm(formId, "UPDATE", summary,
				expectedFingerprint, expectedNextVersionNo, expectedPlanHash));
		} catch (IllegalArgumentException e) {
			return R.fail(e.getMessage());
		}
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
