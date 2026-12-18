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
package org.springblade.common.tenant;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;

/**
 * 租户认证状态快照（Redis 缓存值），用于网关校验已签发 access token 对应的租户状态、到期时间与令牌版本。
 * <p>
 * 缓存 key：{@code blade:tenant:auth:{tenantId}}，值格式：{@code status|expireAtMillis|authVersion}。
 * 仅使用 JDK 基础类型，供 blade-system（写）与 blade-gateway（读）共用。
 */
public final class TenantAuthSnapshot {

	public static final String KEY_PREFIX = "blade:tenant:auth:";
	/** 缓存默认 TTL（秒）：租户写操作会即时刷新，TTL 仅作为兜底清理。 */
	public static final long CACHE_TTL_SECONDS = 1800L;
	public static final int STATUS_ENABLED = 1;
	public static final int STATUS_DISABLED = 0;

	private static final DateTimeFormatter[] DATE_TIME_FORMATTERS = new DateTimeFormatter[]{
		DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT),
		DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT),
		DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
	};

	private final int status;
	private final long expireAt;
	private final long authVersion;

	public TenantAuthSnapshot(int status, long expireAt, long authVersion) {
		this.status = status;
		this.expireAt = expireAt;
		this.authVersion = authVersion;
	}

	public int getStatus() {
		return status;
	}

	public long getExpireAt() {
		return expireAt;
	}

	public long getAuthVersion() {
		return authVersion;
	}

	public boolean isDisabled() {
		return status == STATUS_DISABLED;
	}

	public boolean isExpired(long nowMillis) {
		return expireAt > 0L && nowMillis >= expireAt;
	}

	public boolean versionMatches(String tokenVersion) {
		return parseLong(tokenVersion, 0L) == authVersion;
	}

	public static String key(String tenantId) {
		return KEY_PREFIX + tenantId;
	}

	public static String format(Integer status, long expireAt, long authVersion) {
		int effectiveStatus = status == null ? STATUS_ENABLED : status;
		return effectiveStatus + "|" + expireAt + "|" + authVersion;
	}

	public static TenantAuthSnapshot parse(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		String[] parts = value.split("\\|");
		if (parts.length != 3) {
			return null;
		}
		try {
			return new TenantAuthSnapshot(Integer.parseInt(parts[0].trim()),
				Long.parseLong(parts[1].trim()), Long.parseLong(parts[2].trim()));
		} catch (NumberFormatException ex) {
			return null;
		}
	}

	/**
	 * 解析租户到期时间字符串为毫秒时间戳；为空/无法识别返回 0（表示不限期）。
	 */
	public static long parseExpireAt(String expireTime) {
		if (expireTime == null || expireTime.isBlank()) {
			return 0L;
		}
		String text = expireTime.trim();
		for (DateTimeFormatter formatter : DATE_TIME_FORMATTERS) {
			try {
				return LocalDateTime.parse(text, formatter).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
			} catch (DateTimeParseException ignored) {
			}
		}
		try {
			return LocalDate.parse(text, DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT))
				.atStartOfDay().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
		} catch (DateTimeParseException ignored) {
			return 0L;
		}
	}

	private static long parseLong(String text, long defaultValue) {
		if (text == null || text.isBlank()) {
			return defaultValue;
		}
		try {
			return Long.parseLong(text.trim());
		} catch (NumberFormatException ex) {
			return defaultValue;
		}
	}

}
