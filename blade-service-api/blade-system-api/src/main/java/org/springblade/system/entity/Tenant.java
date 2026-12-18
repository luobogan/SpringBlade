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
package org.springblade.system.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springblade.core.mp.base.BaseEntity;

import java.io.Serial;

/**
 * 实体类
 *
 * @author Chill
 */
@Data
@TableName("blade_tenant")
@EqualsAndHashCode(callSuper = true)
@Schema(description = "Tenant对象")
public class Tenant extends BaseEntity {

	@Serial
	private static final long serialVersionUID = 1L;

	/**
	 * 主键id
	 */
	@Schema(description = "主键")
	@TableId(value = "id", type = IdType.AUTO)
	@JsonFormat(shape = JsonFormat.Shape.STRING)
	private Long id;

	/**
	 * 租户ID
	 */
	@Schema(description = "租户ID")
	private String tenantId;
	/**
	 * 租户名称
	 */
	@Schema(description = "租户名称")
	private String tenantName;
	/**
	 * 域名地址
	 */
	@Schema(description = "域名地址")
	private String domainUrl;
	/**
	 * 联系人
	 */
	@Schema(description = "联系人")
	private String linkman;
	/**
	 * 联系电话
	 */
	@Schema(description = "联系电话")
	private String contactNumber;
	/**
	 * 联系地址
	 */
	@Schema(description = "联系地址")
	private String address;

	/**
	 * 产品包ID
	 */
	@Schema(description = "产品包ID")
	private Long packageId;

	/** 账号数量上限 */
	@Schema(description = "账号数量上限")
	private Integer accountNumber;

	/** 到期时间（历史为 varchar(20)，保持 String 口径） */
	@Schema(description = "到期时间")
	private String expireTime;

	/** 状态：1=启用 0=停用（由 BaseEntity.status 映射，这里不重复声明） */

	// ===== T2-1 租户树与生命周期 =====

	/** 父租户ID，0=根租户 */
	@Schema(description = "父租户ID，0=根租户")
	private Long parentId;

	/** 租户层级路径 /root/child/... */
	@Schema(description = "租户层级路径")
	private String tenantPath;

	/** 租户层级，根=1 */
	@Schema(description = "租户层级")
	private Integer tenantLevel;

	/** 租户类型 COMPANY/DEPARTMENT/BU */
	@Schema(description = "租户类型")
	private String tenantType;

	/** 数据模式 SHARED/DEDICATED/PLATFORM */
	@Schema(description = "数据模式")
	private String dataMode;

	/** 专属数据源路由键（DEDICATED 时必填） */
	@Schema(description = "专属数据源路由键")
	private String datasourceKey;

	/** 租户认证版本：停用/到期/删除/恢复等生命周期变更时递增，旧 token 立即失效 */
	@Schema(description = "租户认证版本")
	private Long authVersion;

}
