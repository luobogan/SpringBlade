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
package org.springblade.system.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springblade.core.tool.utils.StringUtil;
import org.springblade.core.mp.base.BaseServiceImpl;
import org.springblade.core.cache.utils.CacheUtil;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.core.mp.support.Condition;
import org.springblade.core.mp.support.Query;
import org.springblade.core.redis.cache.BladeRedis;
import org.springblade.core.secure.utils.SecureUtil;
import org.springblade.core.tenant.TenantId;
import org.springblade.core.tenant.TenantUtil;
import org.springblade.core.tool.constant.BladeConstant;
import org.springblade.core.tool.utils.DigestUtil;
import org.springblade.core.tool.utils.Func;
import org.springblade.common.tenant.TenantAuthSnapshot;
import org.springblade.system.entity.*;
import org.springblade.system.mapper.DeptMapper;
import org.springblade.system.mapper.RoleMapper;
import org.springblade.system.mapper.RoleMenuMapper;
import org.springblade.system.mapper.TenantMapper;
import org.springblade.system.mapper.UserMapper;
import org.springblade.system.service.IPostService;
import org.springblade.system.service.ITenantService;
import org.springblade.system.user.entity.User;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 服务实现类
 *
 * @author Chill
 */
@Slf4j
@Service
@AllArgsConstructor
public class TenantServiceImpl extends BaseServiceImpl<TenantMapper, Tenant> implements ITenantService {

	private final TenantId tenantId;
	private final IPostService postService;
	private final UserMapper userMapper;
	private final RoleMapper roleMapper;
	private final DeptMapper deptMapper;
	private final RoleMenuMapper roleMenuMapper;
	private final org.springframework.transaction.support.TransactionTemplate transactionTemplate;
	private final BladeRedis bladeRedis;

	@Override
	public IPage<Tenant> selectTenantPage(IPage<Tenant> page, Tenant tenant) {
		return page.setRecords(baseMapper.selectTenantPage(page, tenant));
	}

	@Override
	public Tenant getByTenantId(String tenantId) {
		return getOne(Wrappers.<Tenant>query().lambda().eq(Tenant::getTenantId, tenantId));
	}

	@Override
	public boolean saveTenant(Tenant tenant) {
		// 租户注册表是全局数据（shared/blade 库），含全部租户。管理员 000000 上下文默认路由 platform_ds，
		// 若在此库新增租户，与「看全部租户走 shared 库」不一致（新增后 admin 看不到新租户）。
		// 故新增也强制走 shared 库，与查询口径统一（BUG-13）。
		// 注意：@Transactional 不能放在本方法——事务会在 useDefault 之前开启并绑定 platform_ds 连接，
		// 导致 useDefault 失效；用 TransactionTemplate 在 useDefault 作用域内开启事务，既保证数据源正确
		// 又保留原子性。
		boolean result = org.springblade.core.tenant.TenantUtil.ignore(
			() -> org.springblade.common.tenant.TenantDataSourceRouter.useDefault(
				"tenant-registry:admin-save", () -> transactionTemplate.execute(status -> doSaveTenant(tenant))));
		// 事务提交后刷新租户认证状态缓存（状态/到期时间/令牌版本），供网关校验已签发 token
		if (Boolean.TRUE.equals(result)) {
			refreshTenantAuthCache(tenant);
		}
		return Boolean.TRUE.equals(result);
	}

	private boolean doSaveTenant(Tenant tenant) {
		if (Func.isEmpty(tenant.getId())) {
			List<String> codes = baseMapper.selectAllTenantIds();
			String tenantId = getTenantId(codes);
			tenant.setTenantId(tenantId);
			tenant.setAuthVersion(0L);

			// T2-1 租户树默认值与校验
			if (tenant.getParentId() == null) {
				tenant.setParentId(0L);
			}
			if (tenant.getTenantType() == null || tenant.getTenantType().isBlank()) {
				tenant.setTenantType("COMPANY");
			}
			if (tenant.getDataMode() == null || tenant.getDataMode().isBlank()) {
				tenant.setDataMode("SHARED");
			}
			// DEDICATED 租户必须绑定数据源路由键，否则物理分库时无法路由
			if ("DEDICATED".equalsIgnoreCase(tenant.getDataMode())
				&& (tenant.getDatasourceKey() == null || tenant.getDatasourceKey().isBlank())) {
				throw new org.springblade.core.log.exception.ServiceException("专属租户必须配置数据源路由键(datasourceKey)");
			}
			// 根据父租户推导层级路径与层级
			String parentPath = "";
			int level = 1;
			if (tenant.getParentId() != null && tenant.getParentId() > 0) {
				Tenant parent = baseMapper.selectById(tenant.getParentId());
				if (parent == null) {
					throw new org.springblade.core.log.exception.ServiceException("父租户不存在");
				}
				parentPath = parent.getTenantPath() == null ? "" : parent.getTenantPath();
				level = (parent.getTenantLevel() == null ? 1 : parent.getTenantLevel()) + 1;
			}
			tenant.setTenantLevel(level);
			tenant.setTenantPath(parentPath + "/" + tenantId);

			// 在租户上下文内完成角色/部门/岗位/用户初始化
			// 使用 mapper.insert 绕过 Service 层的租户拦截器，确保新租户数据能正确落库
			TenantUtil.use(tenantId, () -> {
				Role role = new Role();
				role.setTenantId(tenantId);
				role.setParentId(0L);
				role.setRoleName("管理员");
				role.setRoleAlias("admin");
				role.setSort(2);
				role.setIsDeleted(0);
				roleMapper.insert(role);

				Dept dept = new Dept();
				dept.setTenantId(tenantId);
				dept.setParentId(0L);
				dept.setDeptName(tenant.getTenantName());
				dept.setFullName(tenant.getTenantName());
				dept.setSort(2);
				dept.setIsDeleted(0);
				deptMapper.insert(dept);

				Post post = new Post();
				post.setTenantId(tenantId);
				post.setCategory(1);
				post.setPostCode("ceo");
				post.setPostName("首席执行官");
				post.setSort(1);
				postService.save(post);

				User user = new User();
				user.setTenantId(tenantId);
				user.setName("admin");
				user.setRealName("admin");
				user.setAccount("admin");
				user.setPassword(DigestUtil.encrypt("admin"));
				user.setRoleId(String.valueOf(role.getId()));
				user.setDeptId(String.valueOf(dept.getId()));
				user.setPostId(String.valueOf(post.getId()));
				user.setBirthday(new Date());
				user.setSex(1);
				user.setIsDeleted(BladeConstant.DB_NOT_DELETED);
				userMapper.insert(user);
			});
		} else {
			Tenant existing = baseMapper.selectById(tenant.getId());
			if (existing != null) {
				long oldVersion = existing.getAuthVersion() == null ? 0L : existing.getAuthVersion();
				boolean lifecycleChanged = (tenant.getStatus() != null && !Objects.equals(existing.getStatus(), tenant.getStatus()))
					|| (tenant.getExpireTime() != null && !Objects.equals(existing.getExpireTime(), tenant.getExpireTime()));
				tenant.setAuthVersion(lifecycleChanged ? oldVersion + 1L : oldVersion);
				if (Func.isBlank(tenant.getTenantId())) {
					tenant.setTenantId(existing.getTenantId());
				}
			}
		}
		boolean result = super.saveOrUpdate(tenant);
		// 租户信息变更后清理系统缓存，保证 SysCache 中的租户数据一致性
		CacheUtil.clear(CacheUtil.SYS_CACHE);
		return result;
	}

	@Override
	public boolean removeTenant(List<Long> ids) {
		Boolean result = org.springblade.core.tenant.TenantUtil.ignore(
			() -> org.springblade.common.tenant.TenantDataSourceRouter.useDefault(
				"tenant-registry:admin-remove", () -> transactionTemplate.execute(status -> doDeleteLogic(ids))));
		// 租户删除后清理系统缓存，避免 SysCache 中残留已删除租户导致游客注册等场景误放行
		CacheUtil.clear(CacheUtil.SYS_CACHE);
		return Boolean.TRUE.equals(result);
	}

	/**
	 * 生成不与已有集合冲突的租户编号
	 *
	 * @param codes 已存在的租户编号集合，用于排重
	 * @return 未被占用的租户编号
	 */
	private String getTenantId(List<String> codes) {
		String code = tenantId.generate();
		if (codes.contains(code)) {
			return getTenantId(codes);
		}
		return code;
	}

	@Override
	public Tenant getDetail(Tenant tenant) {
		QueryWrapper<Tenant> queryWrapper = Condition.getQueryWrapper(tenant);
		applyTenantScope(queryWrapper);
		return getOne(queryWrapper);
	}

	@Override
	public IPage<Tenant> selectPage(Map<String, Object> tenant, Query query) {
		QueryWrapper<Tenant> queryWrapper = Condition.getQueryWrapper(tenant, Tenant.class);
		applyTenantScope(queryWrapper);
		return queryTenantRegistry(() -> page(Condition.getPage(query), queryWrapper));
	}

	@Override
	public List<Tenant> selectList(Tenant tenant) {
		QueryWrapper<Tenant> queryWrapper = Condition.getQueryWrapper(tenant);
		applyTenantScope(queryWrapper);
		return queryTenantRegistry(() -> list(queryWrapper));
	}

	/**
	 * 租户注册表（blade_tenant）是全局数据，存于 shared 库（blade），含全部租户。
	 * 平台管理员（000000）自身查询被数据源路由到 platform_ds（只有 000000 自己），
	 * 若不强制 shared 库，"查全部租户"只会查到 000000。非管理员按租户隔离直接查即可。
	 */
	private <R> R queryTenantRegistry(java.util.function.Supplier<R> supplier) {
		if (SecureUtil.isAdministrator()) {
			return org.springblade.common.tenant.TenantDataSourceRouter.useDefault(
				"tenant-registry:admin-global-query", supplier);
		}
		return supplier.get();
	}

	@Override
	public java.util.List<String> ancestorTenantIds(String tenantId) {
		java.util.List<String> ids = new java.util.ArrayList<>();
		if (StringUtil.isBlank(tenantId)) {
			return ids;
		}
		ids.add(tenantId); // 自身永远在可见范围
		Tenant self = getByTenantId(tenantId);
		if (self == null || StringUtil.isBlank(self.getTenantPath())) {
			return ids;
		}
		java.util.List<String> ancestorPaths = buildAncestorPaths(self.getTenantPath());
		if (ancestorPaths.isEmpty()) {
			return ids;
		}
		for (Tenant t : list(Wrappers.<Tenant>query().lambda()
			.in(Tenant::getTenantPath, ancestorPaths)
			.eq(Tenant::getIsDeleted, BladeConstant.DB_NOT_DELETED))) {
			if (!ids.contains(t.getTenantId())) {
				ids.add(t.getTenantId());
			}
		}
		return ids;
	}

	@Override
	public List<Tenant> selectTree() {
		if (SecureUtil.isAdministrator()) {
			return queryTenantRegistry(() -> list(Wrappers.<Tenant>query().lambda()
				.eq(Tenant::getIsDeleted, BladeConstant.DB_NOT_DELETED)
				.orderByAsc(Tenant::getTenantLevel, Tenant::getId)));
		}
		// 非超管：当前租户 + 祖先链（按 tenant_path 前缀匹配祖先）
		Tenant self = getByTenantId(SecureUtil.getTenantId());
		if (self == null || self.getTenantPath() == null || self.getTenantPath().isBlank()) {
			return java.util.Collections.emptyList();
		}
		String path = self.getTenantPath();
		return list(Wrappers.<Tenant>query().lambda()
			.eq(Tenant::getIsDeleted, BladeConstant.DB_NOT_DELETED)
			.in(Tenant::getTenantPath, buildAncestorPaths(path))
			.orderByAsc(Tenant::getTenantLevel, Tenant::getId));
	}

	/** 由 /a/b/c 生成祖先路径列表 ['/a','/a/b','/a/b/c'] */
	private static java.util.List<String> buildAncestorPaths(String path) {
		String[] parts = path.split("/");
		java.util.List<String> paths = new java.util.ArrayList<>();
		StringBuilder sb = new StringBuilder();
		for (String p : parts) {
			if (p.isEmpty()) {
				continue;
			}
			sb.append('/').append(p);
			paths.add(sb.toString());
		}
		return paths;
	}

	/**
	 * 统一的租户范围过滤：超管放行，其他用户强制限定为当前会话租户。
	 */
	private void applyTenantScope(QueryWrapper<Tenant> queryWrapper) {
		if (!SecureUtil.isAdministrator()) {
			queryWrapper.lambda().eq(Tenant::getTenantId, SecureUtil.getTenantId());
		}
	}

	@Override
	public boolean deleteLogic(List<Long> ids) {
		return org.springblade.core.tenant.TenantUtil.ignore(
			() -> org.springblade.common.tenant.TenantDataSourceRouter.useDefault(
				"tenant-registry:delete-logic", () -> transactionTemplate.execute(status -> doDeleteLogic(ids))));
	}

	private boolean doDeleteLogic(List<Long> ids) {
		List<String> deletedTenantIds = new ArrayList<>();
		List<Long> deletedVersions = new ArrayList<>();
		for (Long id : ids) {
			Tenant tenant = baseMapper.selectById(id);
			if (tenant == null) {
				continue;
			}
			List<Long> childIds = baseMapper.selectActiveChildIds(id);
			boolean hasOtherActiveChild = childIds != null && childIds.stream().anyMatch(cid -> !ids.contains(cid));
			if (hasOtherActiveChild) {
				throw new ServiceException("存在子租户，请先处理子租户");
			}
			if (Func.isNotBlank(tenant.getTenantId())) {
				String tenantId = tenant.getTenantId();
				TenantUtil.use(tenantId, () -> {
					List<Role> roles = roleMapper.selectList(Wrappers.<Role>query().lambda().eq(Role::getTenantId, tenantId));
					List<Long> roleIds = roles.stream().map(Role::getId).collect(Collectors.toList());
					if (!roleIds.isEmpty()) {
						roleMenuMapper.delete(Wrappers.<RoleMenu>query().lambda().in(RoleMenu::getRoleId, roleIds));
					}
					userMapper.delete(Wrappers.<User>query().lambda().eq(User::getTenantId, tenantId));
					roleMapper.delete(Wrappers.<Role>query().lambda().eq(Role::getTenantId, tenantId));
					deptMapper.delete(Wrappers.<Dept>query().lambda().eq(Dept::getTenantId, tenantId));
					postService.remove(Wrappers.<Post>query().lambda().eq(Post::getTenantId, tenantId));
				});
				long deletedVersion = (tenant.getAuthVersion() == null ? 0L : tenant.getAuthVersion()) + 1L;
				baseMapper.updateAuthVersion(id, deletedVersion);
				deletedTenantIds.add(tenantId);
				deletedVersions.add(deletedVersion);
			}
		}
		boolean result = super.deleteLogic(ids);
		if (result && !deletedTenantIds.isEmpty()) {
			Runnable afterCommit = () -> {
				for (int i = 0; i < deletedTenantIds.size(); i++) {
					String tid = deletedTenantIds.get(i);
					writeTenantAuthCacheRaw(tid, TenantAuthSnapshot.STATUS_DISABLED, 0L, deletedVersions.get(i));
					clearTenantLoginFailKeys(tid);
				}
			};
			if (TransactionSynchronizationManager.isSynchronizationActive()) {
				TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
					@Override
					public void afterCommit() {
						afterCommit.run();
					}
				});
			} else {
				afterCommit.run();
			}
		}
		return result;
	}

	/**
	 * 写入/刷新租户认证状态缓存，供网关校验已签发 token 的租户状态、到期时间与令牌版本。
	 */
	private void refreshTenantAuthCache(Tenant input) {
		if (input == null) {
			return;
		}
		try {
			Tenant fresh = org.springblade.core.tenant.TenantUtil.ignore(
				() -> org.springblade.common.tenant.TenantDataSourceRouter.useDefault("tenant-auth-cache", () -> {
					if (input.getId() != null) {
						return baseMapper.selectById(input.getId());
					}
					return Func.isBlank(input.getTenantId()) ? null : getByTenantId(input.getTenantId());
				}));
			if (fresh != null && Func.isNotBlank(fresh.getTenantId())) {
				writeTenantAuthCacheRaw(fresh.getTenantId(), fresh.getStatus(),
					TenantAuthSnapshot.parseExpireAt(fresh.getExpireTime()),
					fresh.getAuthVersion() == null ? 0L : fresh.getAuthVersion());
			}
		} catch (Exception e) {
			log.warn("[TenantAuthCache] 刷新租户认证缓存失败 tenantId={}, id={}", input.getTenantId(), input.getId(), e);
		}
	}

	private void writeTenantAuthCacheRaw(String tenantId, Integer status, long expireAt, long authVersion) {
		if (Func.isBlank(tenantId)) {
			return;
		}
		try {
			bladeRedis.getStringRedisTemplate().opsForValue().set(
				TenantAuthSnapshot.key(tenantId),
				TenantAuthSnapshot.format(status, expireAt, authVersion),
				Duration.ofSeconds(TenantAuthSnapshot.CACHE_TTL_SECONDS));
		} catch (Exception e) {
			log.warn("[TenantAuthCache] 写入租户认证缓存失败 tenantId={}", tenantId, e);
		}
	}

	private void clearTenantLoginFailKeys(String tenantId) {
		try {
			var template = bladeRedis.getStringRedisTemplate();
			Set<String> keys = new java.util.HashSet<>();
			Set<String> userKeys = template.keys(tenantId + ":" + org.springblade.common.cache.CacheNames.USER_FAIL_KEY + "*");
			if (userKeys != null) {
				keys.addAll(userKeys);
			}
			Set<String> ipKeys = template.keys(tenantId + ":" + org.springblade.common.cache.CacheNames.IP_FAIL_KEY + "*");
			if (ipKeys != null) {
				keys.addAll(ipKeys);
			}
			if (!keys.isEmpty()) {
				template.delete(keys);
			}
		} catch (Exception e) {
			log.warn("[TenantAuthCache] 清理租户登录失败缓存失败 tenantId={}", tenantId, e);
		}
	}

	@Override
	public String getTenantNameByTenantId(String tenantId) {
		if (Func.isEmpty(tenantId)) {
			return null;
		}
		Tenant tenant = baseMapper.selectOne(Wrappers.<Tenant>query().lambda().eq(Tenant::getTenantId, tenantId));
		return tenant != null ? tenant.getTenantName() : null;
	}

}
