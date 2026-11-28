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
package org.springblade.system.utils;

import java.util.regex.Pattern;

/**
 * 建模生成菜单的统一判定工具。
 *
 * <p>菜单编号由表单建模按 formId/schemeId 生成，历史共享菜单与方案专属菜单使用同一套前缀。
 * 菜单管理、数据权限等通用管理页面只做识别与限制，不允许直接改写这类菜单。</p>
 *
 * @author CodeBuddy
 * @date 2026-11-28
 */
public final class ModelMenuUtil {

	public static final String TAG = "建模生成";

	public static final String DENY_MENU_MESSAGE = "建模生成的菜单由表单建模维护，不能在菜单管理中编辑或删除";

	public static final String DENY_SCOPE_MESSAGE = "建模生成的菜单由表单建模维护，不能配置数据权限";

	private static final Pattern VIEW_CODE = Pattern.compile("^formdata_view_\\d+(?:_scheme_\\d+)?$");

	private static final Pattern AAE_CODE = Pattern.compile("^formdata_aae_\\d+(?:_scheme_\\d+)?$");

	private ModelMenuUtil() {
	}

	public static boolean isModelMenu(String code) {
		return isModelViewMenu(code) || isModelAaeMenu(code);
	}

	public static boolean isModelViewMenu(String code) {
		return matches(VIEW_CODE, code);
	}

	public static boolean isModelAaeMenu(String code) {
		return matches(AAE_CODE, code);
	}

	private static boolean matches(Pattern pattern, String code) {
		return code != null && pattern.matcher(code.trim()).matches();
	}
}
