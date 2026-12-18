/**
 * Copyright (c) 2018-2099, Chill Zhuang 庄骞 (bladejava@qq.com).
 * <p>
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * <p>
 * http://www.apache.org/licenses/LICENSE-2.0
 * <p>
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.springblade.system.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Parameters;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.AllArgsConstructor;
import org.springblade.core.boot.ctrl.BladeController;
import org.springblade.core.mp.support.Condition;
import org.springblade.core.secure.annotation.PreAuth;
import org.springblade.core.swagger.annotation.ApiOrder;
import org.springblade.core.tool.api.R;
import org.springblade.core.tool.constant.RoleConstant;
import org.springblade.core.tool.utils.Func;
import org.springblade.system.entity.Dept;
import org.springblade.system.service.IDeptService;
import org.springblade.system.vo.DeptVO;
import org.springblade.system.wrapper.DeptWrapper;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 控制器
 *
 * @author Chill
 */
@RestController
@AllArgsConstructor
@RequestMapping("/dept")
@ApiOrder
@Tag(name = "部门", description = "部门")
public class DeptController extends BladeController {

	private IDeptService deptService;

	/**
	 * 详情
	 */
	@GetMapping("/detail")
	@Operation(summary = "详情", description = "传入dept")
	public R<DeptVO> detail(Dept dept) {
		Dept detail = deptService.getOne(Condition.getQueryWrapper(dept));
		return R.data(detail == null ? null : DeptWrapper.build().entityVO(detail));
	}

	/**
	 * 列表
	 */
	@GetMapping("/list")
	@Parameters({
		@Parameter(name = "deptName", description = "部门名称", in = ParameterIn.QUERY, schema = @Schema(type = "string")),
		@Parameter(name = "fullName", description = "部门全称", in = ParameterIn.QUERY, schema = @Schema(type = "string"))
	})
	@Operation(summary = "列表", description = "传入dept")
	public R<List<DeptVO>> list(@Parameter(hidden = true) @RequestParam Map<String, Object> dept) {
		return R.data(deptService.selectList(dept));
	}

	/**
	 * 获取部门树形结构
	 */
	@GetMapping("/tree")
	@Operation(summary = "树形结构", description = "树形结构")
	public R<List<DeptVO>> tree(String tenantId) {
		return R.data(deptService.tree(tenantId));
	}

	/**
	 * 带数据权限的部门树（按DepartmentBrowser3 rightLevel）
	 * 超管返回全量；非超管仅返回当前用户可见部门子树，供用户创建/编辑表单的部门选择器裁剪。
	 */
	@GetMapping("/tree-scope")
	@Operation(summary = "带数据权限的部门树", description = "非超管按当前用户可见部门范围裁剪")
	public R<List<DeptVO>> treeScope(String tenantId) {
		return R.data(deptService.treeScope(tenantId));
	}

	/**
	 * 新增或修改
	 */
	@PostMapping("/submit")
	@Operation(summary = "新增或修改", description = "传入dept")
	@PreAuth(RoleConstant.HAS_ROLE_ADMIN)
	public R submit(@Valid @RequestBody Dept dept) {
		return R.status(deptService.submit(dept));
	}

	/**
	 * 删除
	 */
	@PostMapping("/remove")
	@Operation(summary = "删除", description = "传入ids")
	@PreAuth(RoleConstant.HAS_ROLE_ADMIN)
	public R remove(@Parameter(description = "主键集合", required = true) @RequestParam String ids) {
		return R.status(deptService.remove(Func.toLongList(ids)));
	}

	/**
	 * 封存组织（按canceled：前置校验「无在职人员、无未封存子组织」，可解封）
	 */
	@PostMapping("/cancel")
	@Operation(summary = "封存组织", description = "传入ids")
	@PreAuth(RoleConstant.HAS_ROLE_ADMIN)
	public R cancel(@Parameter(description = "主键集合", required = true) @RequestParam String ids) {
		return R.status(deptService.cancel(Func.toLongList(ids)));
	}

	/**
	 * 解封组织
	 */
	@PostMapping("/is-canceled")
	@Operation(summary = "解封组织", description = "传入ids")
	@PreAuth(RoleConstant.HAS_ROLE_ADMIN)
	public R isCanceled(@Parameter(description = "主键集合", required = true) @RequestParam String ids) {
		return R.status(deptService.isCanceled(Func.toLongList(ids)));
	}

	/**
	 * 取某组织节点所属「分部(division)」节点ID（供工作流矩阵 -13「创建人分部」条件使用）。
	 * 经网关 Feign 调用时由请求拦截器注入租户，无需额外入参。
	 */
	@GetMapping("/division-id-by-dept")
	@Operation(summary = "取组织节点的所属分部ID", description = "部门节点取 subcompanyId；本身是分部则返回自身；无归属返回 null")
	public R<Long> divisionIdByDept(@RequestParam Long deptId) {
		return R.data(deptService.divisionId(deptId));
	}

	/**
	 * 组织子树 ID 集合（含自身与全部子孙）。供工作流矩阵条件按范围「含下级(bhxj=1)」展开。
	 */
	@GetMapping("/child-ids")
	@Operation(summary = "组织子树ID集合", description = "含自身与全部子孙；节点不存在返回空集合")
	public R<List<Long>> childIds(@RequestParam Long deptId) {
		return R.data(deptService.getDeptChildIds(deptId));
	}

	/**
	 * 组织祖先链 ID 集合（根 → 父 → 自身）。供矩阵条件按范围「含上级(bhxj=2)/逐级向上(bhxj=3)」展开。
	 */
	@GetMapping("/ancestor-ids")
	@Operation(summary = "组织祖先链ID集合", description = "根→父→自身；节点不存在返回空集合")
	public R<List<Long>> ancestorIds(@RequestParam Long deptId) {
		return R.data(deptService.getDeptAncestorIds(deptId));
	}


}
