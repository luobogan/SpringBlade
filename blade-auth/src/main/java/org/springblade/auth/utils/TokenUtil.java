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
package org.springblade.auth.utils;

import org.springblade.common.cache.CacheNames;
import org.springblade.core.launch.constant.TokenConstant;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.core.redis.cache.BladeRedis;
import org.springblade.core.secure.AuthInfo;
import org.springblade.core.secure.TokenInfo;
import org.springblade.core.secure.utils.SecureUtil;
import org.springblade.core.tool.utils.*;
import org.springblade.system.user.entity.User;
import org.springblade.system.user.entity.UserInfo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.time.Duration;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * 认证工具类
 *
 * @author Chill
 */
@Slf4j
public class TokenUtil {

	public final static String CAPTCHA_HEADER_KEY = "Captcha-Key";
	public final static String CAPTCHA_HEADER_CODE = "Captcha-Code";
	public final static String CAPTCHA_NOT_CORRECT = "验证码不正确";
	public final static String TENANT_HEADER_KEY = "Tenant-Id";
	public final static String DEFAULT_TENANT_ID = "000000";
	public final static String USER_TYPE_HEADER_KEY = "User-Type";
	public final static String DEFAULT_USER_TYPE = "web";
	public final static String USER_NOT_FOUND = "用户名或密码错误";
	public final static String HEADER_KEY = "Authorization";
	public final static String HEADER_PREFIX = "Basic ";
	public final static String ENCRYPT_PREFIX = "04";
	public final static String USER_HAS_TOO_MANY_FAILS = "用户登录失败次数过多";
	public final static String IP_HAS_TOO_MANY_FAILS = "用户登录失败次数过多，请稍后再试";
	public final static String DEFAULT_AVATAR = "https://bladex.cn/images/logo.png";
	/** JWT 中的租户认证版本声明 */
	public final static String TV_CLAIM = "tv";
	/** 登录密文校验失败（不区分原因，避免泄露细节；不计入账号失败次数） */
	public final static String LOGIN_DECRYPT_FAILED = "登录请求校验失败，请重试";
	/** 账号/IP 失败计数 TTL（秒） */
	private static final long FAIL_TTL_SECONDS = 30L * 60L;
	/** 原子计数脚本：兼容旧版 JDK 序列化残留值（非数字时先删除再计数），每次失败刷新 30 分钟 TTL */
	private static final DefaultRedisScript<Long> INC_FAIL_SCRIPT = new DefaultRedisScript<>(
		"local v = redis.call('GET', KEYS[1])\n" +
			"if v then\n" +
			"  local n = tonumber(v)\n" +
			"  if not n then redis.call('DEL', KEYS[1]) end\n" +
			"end\n" +
			"local cur = redis.call('INCR', KEYS[1])\n" +
			"redis.call('EXPIRE', KEYS[1], ARGV[1])\n" +
			"return cur", Long.class);

	/**
	 * 创建认证token
	 *
	 * @param userInfo 用户信息
	 * @return token
	 */
	public static AuthInfo createAuthInfo(UserInfo userInfo) {
		User user = userInfo.getUser();

		//设置jwt参数
		Map<String, String> param = new HashMap<>(16);
		param.put(TokenConstant.TOKEN_TYPE, TokenConstant.ACCESS_TOKEN);
		param.put(TokenConstant.TENANT_ID, user.getTenantId());
		param.put(TokenConstant.OAUTH_ID, userInfo.getOauthId());
		param.put(TokenConstant.USER_ID, Func.toStr(user.getId()));
		param.put(TokenConstant.ROLE_ID, user.getRoleId());
		param.put(TokenConstant.DEPT_ID, user.getDeptId());
		param.put(TokenConstant.ACCOUNT, user.getAccount());
		param.put(TokenConstant.USER_NAME, user.getAccount());
		param.put(TokenConstant.ROLE_NAME, Func.join(userInfo.getRoles()));
		param.put(TV_CLAIM, String.valueOf(userInfo.getTenantAuthVersion() == null ? 0L : userInfo.getTenantAuthVersion()));

		TokenInfo accessToken = SecureUtil.createJWT(param, "audience", "issuser", TokenConstant.ACCESS_TOKEN);
		AuthInfo authInfo = new AuthInfo();
		authInfo.setUserId(user.getId());
		authInfo.setTenantId(user.getTenantId());
		authInfo.setOauthId(userInfo.getOauthId());
		authInfo.setAccount(user.getAccount());
		authInfo.setUserName(user.getRealName());
		authInfo.setAuthority(Func.join(userInfo.getRoles()));
		authInfo.setAccessToken(accessToken.getToken());
		authInfo.setExpiresIn(accessToken.getExpire());
		authInfo.setRefreshToken(createRefreshToken(userInfo).getToken());
		authInfo.setTokenType(TokenConstant.BEARER);
		authInfo.setLicense(TokenConstant.LICENSE_NAME);

		return authInfo;
	}

	/**
	 * 创建refreshToken
	 *
	 * @param userInfo 用户信息
	 * @return refreshToken
	 */
	private static TokenInfo createRefreshToken(UserInfo userInfo) {
		User user = userInfo.getUser();
		Map<String, String> param = new HashMap<>(16);
		param.put(TokenConstant.TOKEN_TYPE, TokenConstant.REFRESH_TOKEN);
		param.put(TokenConstant.USER_ID, Func.toStr(user.getId()));
		return SecureUtil.createJWT(param, "audience", "issuser", TokenConstant.REFRESH_TOKEN);
	}

	/**
	 * 解析国密sm2加密密码
	 *
	 * @param rawPassword 请求时提交的原密码
	 * @param publicKey   公钥
	 * @param privateKey  私钥
	 * @return 解密后的密码
	 */
	public static String decryptPassword(String rawPassword, String publicKey, String privateKey) {
		// 其中有空则匹配失败
		if (StringUtil.isAnyBlank(publicKey, privateKey)) {
			log.warn("[SM2] 登录密码解密失败: 未配置 SM2 密钥对");
			return StringPool.EMPTY;
		}
		if (StringUtil.isBlank(rawPassword)) {
			log.warn("[SM2] 登录密码解密失败: 密文为空");
			return StringPool.EMPTY;
		}
		// 交由 SM2Util 兼容“无 04 前缀但随机以 04 开头”的密文并校验 C3 完整性，
		// 去掉原先多余的私钥自签+公钥验签步骤（该步骤仅引入随机性，不增加安全性）。
		String decryptPassword = SM2Util.decrypt(rawPassword.trim(), publicKey, privateKey);
		if (StringUtil.isBlank(decryptPassword)) {
			log.warn("[SM2] 登录密码解密失败: 密文长度={}, 前缀={}", rawPassword.length(),
				StringUtil.startsWithIgnoreCase(rawPassword, ENCRYPT_PREFIX) ? ENCRYPT_PREFIX : "none");
			return StringPool.EMPTY;
		}
		return decryptPassword;
	}

	/**
	 * 失败次数上限
	 */
	public final static Integer FAIL_COUNT = 5;

	/**
	 * 检查账号和IP是否被锁定（账号/租户维度 IP 均使用租户前缀隔离）
	 *
	 * @param bladeRedis Redis缓存
	 * @param tenantId   租户ID
	 * @param account    账号
	 */
	public static void checkAccountAndIpLock(BladeRedis bladeRedis, String tenantId, String account) {
		String ip = WebUtil.getIP();

		// 检查账号锁定
		int userFailCount = readFailCount(bladeRedis, CacheNames.tenantKey(tenantId, CacheNames.USER_FAIL_KEY, account));
		if (userFailCount >= FAIL_COUNT) {
			throw new ServiceException(USER_HAS_TOO_MANY_FAILS);
		}

		// 检查IP锁定（租户维度，避免跨租户共享 NAT 出口互相锁定）
		int ipFailCount = readFailCount(bladeRedis, CacheNames.tenantKey(tenantId, CacheNames.IP_FAIL_KEY, ip));
		if (ipFailCount >= FAIL_COUNT) {
			throw new ServiceException(IP_HAS_TOO_MANY_FAILS);
		}
	}

	private static int readFailCount(BladeRedis bladeRedis, String key) {
		try {
			String value = bladeRedis.getStringRedisTemplate().opsForValue().get(key);
			if (StringUtil.isBlank(value)) {
				return 0;
			}
			return Integer.parseInt(value.trim());
		} catch (NumberFormatException ex) {
			// 旧版 JDK 序列化残留值：视为未锁定，下次失败写入时脚本会清理
			return 0;
		} catch (Exception ex) {
			log.warn("[LoginFail] 读取登录失败计数失败 key={}", key, ex);
			return 0;
		}
	}

	private static void incrementFailCount(BladeRedis bladeRedis, String key) {
		try {
			bladeRedis.getStringRedisTemplate().execute(INC_FAIL_SCRIPT, Collections.singletonList(key),
				String.valueOf(FAIL_TTL_SECONDS));
		} catch (Exception ex) {
			log.error("[LoginFail] 递增登录失败计数失败 key={}", key, ex);
		}
	}

	/**
	 * 处理登录失败，原子增加失败次数（账号 key 与租户维度 IP key）
	 *
	 * @param bladeRedis Redis缓存
	 * @param tenantId   租户ID
	 * @param account    账号
	 */
	public static void handleLoginFailure(BladeRedis bladeRedis, String tenantId, String account) {
		String ip = WebUtil.getIP();

		// 增加账号错误锁定次数
		incrementFailCount(bladeRedis, CacheNames.tenantKey(tenantId, CacheNames.USER_FAIL_KEY, account));

		// 增加IP错误锁定次数（租户维度）
		incrementFailCount(bladeRedis, CacheNames.tenantKey(tenantId, CacheNames.IP_FAIL_KEY, ip));
	}

	/**
	 * 处理登录成功，仅清除当前租户账号与当前租户 IP 失败缓存（不影响其他租户）
	 *
	 * @param bladeRedis Redis缓存
	 * @param tenantId   租户ID
	 * @param account    账号
	 */
	public static void handleLoginSuccess(BladeRedis bladeRedis, String tenantId, String account) {
		String ip = WebUtil.getIP();

		// 清除账号登录失败缓存
		bladeRedis.del(CacheNames.tenantKey(tenantId, CacheNames.USER_FAIL_KEY, account));

		// 清除当前租户 IP 登录失败缓存
		bladeRedis.del(CacheNames.tenantKey(tenantId, CacheNames.IP_FAIL_KEY, ip));
	}

}
