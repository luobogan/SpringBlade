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


import cn.idev.excel.FastExcel;
import cn.idev.excel.read.builder.ExcelReaderBuilder;
import com.baomidou.mybatisplus.core.metadata.IPage;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Parameters;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.AllArgsConstructor;
import lombok.SneakyThrows;
import org.springblade.core.mp.support.Condition;
import org.springblade.core.mp.support.Query;
import org.springblade.core.secure.BladeUser;
import org.springblade.core.secure.annotation.PreAuth;
import org.springblade.core.swagger.annotation.ApiOrder;
import org.springblade.core.tool.api.R;
import org.springblade.core.tool.constant.RoleConstant;
import org.springblade.core.tool.jackson.BladeView;
import org.springblade.core.tool.jackson.Views;
import org.springblade.core.tool.utils.Func;
import org.springblade.core.tool.utils.StringUtil;
import org.springblade.system.excel.UserExcel;
import org.springblade.system.excel.UserImportListener;
import org.springblade.system.service.IUserService;
import org.springblade.system.user.entity.User;
import org.springblade.system.user.vo.UserVO;
import org.springblade.system.vo.UserFormSchemaVO;
import org.springblade.system.wrapper.UserWrapper;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 控制器
 *
 * @author Chill
 */
@RestController
@RequestMapping("/user")
@AllArgsConstructor
@ApiOrder
@Tag(name = "用户管理", description = "接口")
public class UserController {

	private IUserService userService;

	/**
	 * 查询单条
	 */
	@Operation(summary = "查看详情", description = "传入id")
	@GetMapping("/detail")
	@BladeView(Views.Admin.class)
	@PreAuth(RoleConstant.HAS_ROLE_ADMIN)
	public R<UserVO> detail(User user) {
		User detail = userService.getOne(Condition.getQueryWrapper(user));
		return R.data(detail == null ? null : UserWrapper.build().entityVO(detail));
	}

	/**
	 * 按主键批量查询用户基础信息（id → 姓名反查）
	 * <p>
	 * 与 {@code /detail} 的区别：/detail 限管理员（@PreAuth(HAS_ROLE_ADMIN)），
	 * 而审批意见里的历史处理人可能是普通业务角色，因此提供这个只需登录的只读反查接口。
	 * 仅返回 id/姓名/账号/部门/角色等展示所需字段。
	 *
	 * @param ids 逗号分隔的用户主键，如 {@code 3,11,37}
	 */
	@Operation(summary = "按主键批量查询用户", description = "传入ids，逗号分隔")
	@GetMapping("/names")
	@PreAuth
	public R<List<UserVO>> names(@RequestParam String ids) {
		return R.data(userService.selectByIds(ids));
	}

	/**
	 * 查询单条
	 */
	@Operation(summary = "查看详情", description = "传入id")
	@GetMapping("/info")
	@BladeView
	public R<UserVO> info(BladeUser user) {
		User detail = userService.getById(user.getUserId());
		return R.data(detail == null ? null : UserWrapper.build().entityVO(detail));
	}

	/**
	 * 保存当前登录用户的主题设置
	 * <p>前端「主题设置」抽屉点击保存时调用，将布局主题配置（navTheme/colorPrimary/layout 等）以 JSON 字符串持久化到用户表，
	 * 登录时由 {@link #info(BladeUser)} 随用户信息返回并应用到布局。</p>
	 */
	@Operation(summary = "保存主题设置", description = "保存当前登录用户的布局主题配置（JSON 字符串）")
	@PostMapping("/theme-setting")
	public R<Boolean> saveThemeSetting(@RequestBody Map<String, String> body, BladeUser bladeUser) {
		String themeSetting = body.get("themeSetting");
		boolean updated = userService.lambdaUpdate()
			.eq(User::getId, bladeUser.getUserId())
			.set(User::getThemeSetting, themeSetting)
			.update();
		return R.status(updated);
	}

	/**
	 * 用户列表
	 */
	@GetMapping("/list")
	@BladeView(Views.Admin.class)
	@Parameters({
		@Parameter(name = "account", description = "账号名", in = ParameterIn.QUERY, schema = @Schema(type = "string")),
		@Parameter(name = "realName", description = "姓名", in = ParameterIn.QUERY, schema = @Schema(type = "string")),
		@Parameter(name = "keyword", description = "浏览按钮搜索：姓名/拼音（其他条件暂不启用）", in = ParameterIn.QUERY, schema = @Schema(type = "string"))
	})
	@Operation(summary = "列表", description = "传入account和realName")
	public R<IPage<UserVO>> list(@Parameter(hidden = true) @RequestParam Map<String, Object> user, Query query) {
		return R.data(userService.selectPage(user, query));
	}

	/**
	 * 新增或修改
	 */
	@PostMapping("/submit")
	@Operation(summary = "新增或修改", description = "传入User")
	@PreAuth(RoleConstant.HAS_ROLE_ADMIN)
	public R submit(@Valid @RequestBody User user) {
		return R.status(userService.submit(user));
	}

	/**
	 * 修改
	 */
	@PostMapping("/update")
	@Operation(summary = "修改", description = "传入User")
	@PreAuth(RoleConstant.HAS_ROLE_ADMIN)
	public R update(@Valid @RequestBody User user) {
		return R.status(userService.update(user));
	}

	/**
	 * 删除
	 */
	@PostMapping("/remove")
	@Operation(summary = "删除", description = "传入地基和")
	@PreAuth(RoleConstant.HAS_ROLE_ADMIN)
	public R remove(@RequestParam String ids) {
		return R.status(userService.remove(Func.toLongList(ids)));
	}


	/**
	 * 设置菜单权限
	 */
	@PostMapping("/grant")
	@Operation(summary = "权限设置", description = "传入roleId集合以及menuId集合")
	@PreAuth(RoleConstant.HAS_ROLE_ADMIN)
	public R grant(@Parameter(description = "userId集合", required = true) @RequestParam String userIds,
				   @Parameter(description = "roleId集合", required = true) @RequestParam String roleIds) {
		boolean temp = userService.grant(userIds, roleIds);
		return R.status(temp);
	}

	@PostMapping("/reset-password")
	@Operation(summary = "初始化密码", description = "传入userId集合")
	@PreAuth(RoleConstant.HAS_ROLE_ADMIN)
	public R resetPassword(@Parameter(description = "userId集合", required = true) @RequestParam String userIds) {
		boolean temp = userService.resetPassword(userIds);
		return R.status(temp);
	}

	/**
	 * 用户字段唯一性预检（按外部系统同类唯一性校验 的提交前校验）
	 */
	@PostMapping("/check")
	@Operation(summary = "字段唯一性预检", description = "传入field(account/workCode/certificateNum)、value、tenantId(仅超管可指定)、excludeId(编辑场景)")
	@PreAuth(RoleConstant.HAS_ROLE_ADMIN)
	public R<Boolean> check(@Parameter(description = "字段名", required = true) @RequestParam String field,
							@Parameter(description = "字段值", required = true) @RequestParam String value,
							@Parameter(description = "租户编号(仅超管可指定)") @RequestParam(required = false) String tenantId,
							@Parameter(description = "排除的用户主键(编辑场景排除自身)") @RequestParam(required = false) Long excludeId) {
		return R.data(userService.checkUserFieldUnique(field, value, tenantId, excludeId));
	}

	/**
	 * 按编码规则生成下一个工号（按CodeRuleManager.generateRuleCode）
	 */
	@GetMapping("/work-code/next")
	@Operation(summary = "生成下一个工号", description = "传入tenantId(仅超管可指定)、deptId(预留)")
	@PreAuth(RoleConstant.HAS_ROLE_ADMIN)
	public R<String> nextWorkCode(@Parameter(description = "租户编号(仅超管可指定)") @RequestParam(required = false) String tenantId,
								  @Parameter(description = "部门主键(预留:按部门维度取码)") @RequestParam(required = false) Long deptId) {
		return R.data(userService.nextWorkCode(tenantId));
	}

	/**
	 * 用户新增表单 schema（P2：字段配置驱动，按getHrmResourceAddForm）
	 */
	@GetMapping("/add-form-schema")
	@Operation(summary = "用户表单schema", description = "传入tenantId(仅超管可指定)")
	@PreAuth(RoleConstant.HAS_ROLE_ADMIN)
	public R<List<UserFormSchemaVO>> addFormSchema(@Parameter(description = "租户编号(仅超管可指定)") @RequestParam(required = false) String tenantId) {
		return R.data(userService.formSchema(tenantId));
	}

	/**
	 * 用户自定义字段值（P2：按cus_fielddata 回显）
	 */
	@GetMapping("/ext-data")
	@Operation(summary = "用户自定义字段值", description = "传入userId")
	@PreAuth(RoleConstant.HAS_ROLE_ADMIN)
	public R<Map<Long, String>> extData(@Parameter(description = "用户主键", required = true) @RequestParam Long userId) {
		return R.data(userService.getExtData(userId));
	}

	/**
	 * 用户信息完善度（P3-3，按HrmInfoStatus）
	 */
	@GetMapping("/complete-status")
	@Operation(summary = "用户信息完善度", description = "传入userId")
	@PreAuth(RoleConstant.HAS_ROLE_ADMIN)
	public R<Map<String, Integer>> completeStatus(@Parameter(description = "用户主键", required = true) @RequestParam Long userId) {
		return R.data(userService.getCompleteStatus(userId));
	}

	/**
	 * 修改密码
	 */
	@PostMapping("/update-password")
	@Operation(summary = "修改密码", description = "传入密码")
	public R updatePassword(BladeUser user, @Parameter(description = "旧密码", required = true) @RequestParam String oldPassword,
							@Parameter(description = "新密码", required = true) @RequestParam String newPassword,
							@Parameter(description = "新密码", required = true) @RequestParam String newPassword1) {
		boolean temp = userService.updatePassword(user.getUserId(), oldPassword, newPassword, newPassword1);
		return R.status(temp);
	}

	/**
	 * 用户列表
	 */
	@GetMapping("/user-list")
	@BladeView(Views.Admin.class)
	@PreAuth(RoleConstant.HAS_ROLE_ADMIN)
	@Operation(summary = "用户列表", description = "传入user")
	public R<List<UserVO>> userList(User user) {
		List<User> list = userService.list(Condition.getQueryWrapper(user));
		return R.data(UserWrapper.build().listVO(list));
	}


	/**
	 * 导入用户
	 */
	@PostMapping("import-user")
	@Operation(summary = "导入用户", description = "传入excel")
	@PreAuth(RoleConstant.HAS_ROLE_ADMIN)
	public R importUser(MultipartFile file, Integer isCovered) {
		String filename = file.getOriginalFilename();
		if (StringUtil.isBlank(filename)) {
			throw new RuntimeException("请上传文件!");
		}
		if ((!StringUtils.endsWithIgnoreCase(filename, ".xls") && !StringUtils.endsWithIgnoreCase(filename, ".xlsx"))) {
			throw new RuntimeException("请上传正确的excel文件!");
		}
		UserImportListener importListener = new UserImportListener(userService);
		InputStream inputStream;
		try {
			inputStream = new BufferedInputStream(file.getInputStream());
			ExcelReaderBuilder builder = FastExcel.read(inputStream, UserExcel.class, importListener);
			builder.doReadAll();
		} catch (IOException e) {
			e.printStackTrace();
		}
		// 逐行失败明细（按 P0-8：重复工号/账号/证件号要报错到行）
		List<String> errors = importListener.getErrors();
		if (errors.isEmpty()) {
			return R.success("操作成功");
		}
		return R.data(errors, "导入完成，失败 " + errors.size() + " 行");
	}

	/**
	 * 导出用户
	 */
	@SneakyThrows
	@GetMapping("export-user")
	@Operation(summary = "导出用户", description = "传入user")
	@PreAuth(RoleConstant.HAS_ROLE_ADMIN)
	public void exportUser(@Parameter(hidden = true) @RequestParam Map<String, Object> user, HttpServletResponse response) {
		List<UserExcel> list = userService.exportUser(user);
		response.setContentType("application/vnd.ms-excel");
		response.setCharacterEncoding(StandardCharsets.UTF_8.name());
		String fileName = URLEncoder.encode("用户数据导出", StandardCharsets.UTF_8);
		response.setHeader("Content-disposition", "attachment;filename=" + fileName + ".xlsx");
		FastExcel.write(response.getOutputStream(), UserExcel.class).sheet("用户数据表").doWrite(list);
	}

	/**
	 * 导出模板
	 */
	@SneakyThrows
	@GetMapping("export-template")
	@Operation(summary = "导出模板")
	public void exportUser(HttpServletResponse response) {
		List<UserExcel> list = new ArrayList<>();
		response.setContentType("application/vnd.ms-excel");
		response.setCharacterEncoding(StandardCharsets.UTF_8.name());
		String fileName = URLEncoder.encode("用户数据模板", StandardCharsets.UTF_8);
		response.setHeader("Content-disposition", "attachment;filename=" + fileName + ".xlsx");
		FastExcel.write(response.getOutputStream(), UserExcel.class).sheet("用户数据表").doWrite(list);
	}

	/**
	 * 第三方注册用户
	 */
	@PostMapping("/register-guest")
	@Operation(summary = "第三方注册用户", description = "传入user")
	public R registerGuest(User user, Long oauthId) {
		return R.status(userService.registerGuest(user, oauthId));
	}


	/**
	 * 用户解锁
	 */
	@PostMapping("/unlock")
	@Operation(summary = "账号解锁")
	@PreAuth(RoleConstant.HAS_ROLE_ADMIN)
	public R unlock(String userIds) {
		if (StringUtil.isBlank(userIds)) {
			return R.fail("请至少选择一个用户");
		}
		return R.status(userService.unlock(Func.toLongList(userIds)));
	}

	/**
	 * 修改基本信息
	 */
	@PostMapping("/update-info")
	@Operation(summary = "修改基本信息", description = "传入User")
	public R updateInfo(@RequestBody User user) {
		return R.status(userService.updateUserInfo(user));
	}

}
