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
package org.springblade.gateway.filter;

import com.alibaba.nacos.common.utils.StringUtils;
import io.jsonwebtoken.Claims;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.launch.props.BladeProperties;
import org.springblade.gateway.props.AuthProperties;
import org.springblade.gateway.provider.AuthProvider;
import org.springblade.gateway.provider.ResponseProvider;
import org.springblade.gateway.utils.JwtCrypto;
import org.springblade.gateway.utils.JwtUtil;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.springblade.gateway.utils.JwtCrypto.BLADE_AUTH_PRIVATE_KEY;
import static org.springblade.gateway.utils.JwtCrypto.BLADE_AUTH_PUBLIC_KEY;

/**
 * 鉴权认证
 *
 * @author Chill
 */
@Slf4j
@Component
@AllArgsConstructor
public class AuthFilter implements GlobalFilter, Ordered {
	private final AuthProperties authProperties;
	private final JsonMapper jsonMapper;
	private final BladeProperties bladeProperties;
	private final AntPathMatcher antPathMatcher = new AntPathMatcher();

	@Override
	public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
		String path = exchange.getRequest().getURI().getPath();
		log.info("=== AuthFilter 请求路径: {} ===", path);

		boolean skip = isSkip(path);
		log.info("isSkip({}) = {}", path, skip);

		if (skip) {
			log.info(">>> 白名单匹配，放行请求: {}", path);
			return chain.filter(exchange);
		}

		log.warn("<<< 未匹配白名单，进入token校验: {}", path);
		ServerHttpResponse resp = exchange.getResponse();
		String headerToken = exchange.getRequest().getHeaders().getFirst(AuthProvider.AUTH_KEY);
		String paramToken = exchange.getRequest().getQueryParams().getFirst(AuthProvider.AUTH_KEY);
		log.debug("headerToken[{}]: {}, paramToken[{}]: {}", AuthProvider.AUTH_KEY, headerToken, AuthProvider.AUTH_KEY, paramToken);
		if (StringUtils.isBlank(headerToken) && StringUtils.isBlank(paramToken)) {
			return unAuth(resp, "缺失令牌,鉴权失败");
		}
		String auth = StringUtils.isBlank(headerToken) ? paramToken : headerToken;
		String token = JwtUtil.getToken(auth);
		//校验 加密Token 合法性
		if (JwtUtil.isCrypto(auth)) {
			Environment environment = bladeProperties.getEnvironment();
			token = JwtCrypto.decryptToString(token, environment.getProperty(BLADE_AUTH_PUBLIC_KEY), environment.getProperty(BLADE_AUTH_PRIVATE_KEY));
		}
		Claims claims = JwtUtil.parseJWT(token);
		if (claims == null) {
			return unAuth(resp, "请求未授权");
		}
		// P1-T1-1：从 JWT 注入确定性租户头，覆盖客户端可伪造的 Tenant-Id。
		// JWT 是签发时写入的权威租户；下游服务以 Tenant-Id 作为租户上下文唯一来源。
		String jwtTenantId = claims.get("tenant_id", String.class);
		if (StringUtils.isBlank(jwtTenantId)) {
			log.warn("[TenantGuard] JWT 缺少 tenant_id claim, path={}", path);
			return unAuth(resp, "令牌缺少租户信息,鉴权失败");
		}
		ServerHttpRequest tenantRequest = exchange.getRequest().mutate()
			.header("Tenant-Id", jwtTenantId)
			.build();
		return chain.filter(exchange.mutate().request(tenantRequest).build());
	}

	private boolean isSkip(String path) {
		List<String> defaultSkip = AuthProvider.getDefaultSkipUrl();
		List<String> configSkip = authProperties.getSkipUrl();
		log.debug("DEFAULT_SKIP_URL(代码层): {}", defaultSkip);
		log.debug("CONFIG_SKIP_URL(Nacos配置): {}", configSkip);

		boolean defaultMatch = defaultSkip.stream().anyMatch(pattern -> {
			boolean match = antPathMatcher.match(pattern, path);
			if (match) log.info("  ✅ 代码白名单匹配: pattern={}, path={}", pattern, path);
			return match;
		});
		boolean configMatch = configSkip.stream().anyMatch(pattern -> {
			boolean match = antPathMatcher.match(pattern, path);
			if (match) log.info("  ✅ Nacos白名单匹配: pattern={}, path={}", pattern, path);
			return match;
		});

		if (!defaultMatch && !configMatch) {
			log.warn("  ❌ 所有白名单均未匹配: path={}", path);
		}
		return defaultMatch || configMatch;
	}

	private Mono<Void> unAuth(ServerHttpResponse resp, String msg) {
		resp.setStatusCode(HttpStatus.UNAUTHORIZED);
		resp.getHeaders().add("Content-Type", "application/json;charset=UTF-8");
		String result = "";
		try {
			result = jsonMapper.writeValueAsString(ResponseProvider.unAuth(msg));
		} catch (JacksonException e) {
			log.error(e.getMessage(), e);
		}
		DataBuffer buffer = resp.bufferFactory().wrap(result.getBytes(StandardCharsets.UTF_8));
		return resp.writeWith(Flux.just(buffer));
	}

	@Override
	public int getOrder() {
		return -100;
	}

}
