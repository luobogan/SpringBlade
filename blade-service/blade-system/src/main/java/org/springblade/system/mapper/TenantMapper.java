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
package org.springblade.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springblade.system.entity.Tenant;

import java.util.List;

/**
 *  Mapper 接口
 *
 * @author Chill
 */
public interface TenantMapper extends BaseMapper<Tenant> {

	/**
	 * 自定义分页
	 *
	 * @param page   分页参数
	 * @param tenant 租户查询条件
	 * @return 租户分页数据
	 */
	List<Tenant> selectTenantPage(IPage page, Tenant tenant);

	/**
	 * 查询全部租户编号（含已逻辑删除行），用于生成新租户编号时禁止复用历史编号
	 */
	@Select("SELECT tenant_id FROM blade_tenant")
	List<String> selectAllTenantIds();

	/**
	 * 查询指定租户的有效子租户 ID
	 */
	@Select("SELECT id FROM blade_tenant WHERE parent_id = #{parentId} AND COALESCE(is_deleted, 0) = 0")
	List<Long> selectActiveChildIds(@Param("parentId") Long parentId);

	/**
	 * 递增租户认证版本（显式更新，不受逻辑删除条件影响）
	 */
	@Update("UPDATE blade_tenant SET auth_version = #{version} WHERE id = #{id}")
	int updateAuthVersion(@Param("id") Long id, @Param("version") Long version);

}
