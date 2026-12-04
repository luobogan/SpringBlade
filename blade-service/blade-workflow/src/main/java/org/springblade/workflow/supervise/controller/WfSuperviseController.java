package org.springblade.workflow.supervise.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springblade.core.tool.api.R;
import org.springblade.workflow.supervise.entity.WfSuperviseConfig;
import org.springblade.workflow.supervise.service.IWfSuperviseService;
import org.springblade.workflow.supervise.vo.SuperviseConfigVO;
import org.springblade.workflow.supervise.vo.SuperviseVO;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 流程督办控制器（对应 E9 {@code SuperviseSettingAction} + {@code RequestSuperviseAction}）。
 *
 * <p>路径 {@code /supervise}，网关前缀 {@code /blade-workflow/supervise/**}。</p>
 */
@RestController
@RequestMapping("/supervise")
@RequiredArgsConstructor
@Tag(name = "流程督办", description = "督办者设置/督办列表/督办推进/催办提醒")
public class WfSuperviseController {

	private final IWfSuperviseService superviseService;

	@GetMapping("/config")
	@Operation(summary = "取督办者设置", description = "按流程定义ID取结构化督办者设置列表")
	public R<List<SuperviseConfigVO>> listConfig(@RequestParam Long defId) {
		return R.data(superviseService.listConfigVO(defId));
	}

	@PostMapping("/config")
	@Operation(summary = "保存督办者设置", description = "按流程定义ID整表覆盖")
	public R<List<SuperviseConfigVO>> saveConfig(@RequestParam Long defId,
												  @RequestBody List<WfSuperviseConfig> configs) {
		return R.data(superviseService.saveConfig(defId, configs));
	}

	@DeleteMapping("/config/{id}")
	@Operation(summary = "删除督办者设置", description = "按流程定义ID与配置ID逻辑删除")
	public R<Boolean> deleteConfig(@RequestParam Long defId, @PathVariable Long id) {
		return R.data(superviseService.deleteConfig(defId, id));
	}

	@GetMapping("/list")
	@Operation(summary = "督办列表", description = "superviseType 0全部 1未督办 2已督办 3我被督办")
	public R<IPage<SuperviseVO>> list(@RequestParam(required = false) Integer superviseType,
									  @RequestParam(required = false) String title,
									  @RequestParam(defaultValue = "1") int current,
									  @RequestParam(defaultValue = "10") int size) {
		return R.data(superviseService.page(superviseType, title, current, size));
	}

	@GetMapping("/count")
	@Operation(summary = "我作为督办人的未督办数量", description = "用于角标")
	public R<Long> count() {
		return R.data(superviseService.countMine());
	}

	@PostMapping("/{id}/do")
	@Operation(summary = "督办", description = "以督办人身份代替当前处理人推进流程（E9 DoSuperviseCmd 语义）")
	public R<Boolean> doSupervise(@PathVariable Long id,
								  @RequestParam(required = false) String opinion) {
		return R.data(superviseService.doSupervise(id, opinion));
	}

	@PostMapping("/{id}/attention")
	@Operation(summary = "关注/取消关注", description = "E9 workflow_attention 语义；返回 true=已关注 false=已取消")
	public R<Boolean> toggleAttention(@PathVariable Long id) {
		return R.data(superviseService.toggleAttention(id));
	}

	@GetMapping("/attention/ids")
	@Operation(summary = "我关注的实例ID列表", description = "供督办列表打星标")
	public R<List<Long>> attentionIds() {
		return R.data(new java.util.ArrayList<>(superviseService.listMyAttentionIds()));
	}

	@PostMapping("/{id}/remind")
	@Operation(summary = "催办提醒", description = "推送消息中心给被督办人")
	public R<Boolean> remind(@PathVariable Long id,
							  @RequestParam(required = false) String opinion) {
		return R.data(superviseService.remind(id, opinion));
	}

}
