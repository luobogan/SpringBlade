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
package org.springblade.auth.granter;

import org.springblade.core.log.exception.ServiceException;
import org.springblade.core.tool.utils.Func;
import org.springblade.core.tool.utils.StringUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * TokenGranterBuilder
 * <p>
 * 由 Spring 容器按配置注册 granter，避免静态块 SpringUtil 初始化时序问题；
 * password 授权默认关闭，仅在 blade.auth.password-grant-enabled=true 时注册。
 *
 * @author Chill
 */
@Component
public class TokenGranterBuilder {

	private final Map<String, ITokenGranter> granterPool = new ConcurrentHashMap<>();

	public TokenGranterBuilder(List<ITokenGranter> granters,
							   @Value("${blade.auth.password-grant-enabled:false}") boolean passwordGrantEnabled) {
		if (granters != null) {
			for (ITokenGranter granter : granters) {
				String grantType = resolveGrantType(granter);
				if (grantType == null) {
					continue;
				}
				if (PasswordTokenGranter.GRANT_TYPE.equals(grantType) && !passwordGrantEnabled) {
					continue;
				}
				granterPool.put(grantType, granter);
			}
		}
	}

	private String resolveGrantType(ITokenGranter granter) {
		if (granter instanceof CaptchaTokenGranter) {
			return CaptchaTokenGranter.GRANT_TYPE;
		}
		if (granter instanceof PasswordTokenGranter) {
			return PasswordTokenGranter.GRANT_TYPE;
		}
		if (granter instanceof RefreshTokenGranter) {
			return RefreshTokenGranter.GRANT_TYPE;
		}
		if (granter instanceof SocialTokenGranter) {
			return SocialTokenGranter.GRANT_TYPE;
		}
		return null;
	}

	/**
	 * 获取TokenGranter
	 *
	 * @param grantType 授权类型
	 * @return ITokenGranter
	 */
	public ITokenGranter getGranter(String grantType) {
		String type = Func.toStr(grantType, "").trim();
		if (StringUtil.isBlank(type)) {
			throw new ServiceException("缺少授权类型(grantType)");
		}
		ITokenGranter tokenGranter = granterPool.get(type);
		if (tokenGranter == null) {
			if (PasswordTokenGranter.GRANT_TYPE.equals(type)) {
				throw new ServiceException("不支持的授权类型(password 授权未启用): " + type);
			}
			throw new ServiceException("不支持的授权类型: " + type);
		}
		return tokenGranter;
	}

}
