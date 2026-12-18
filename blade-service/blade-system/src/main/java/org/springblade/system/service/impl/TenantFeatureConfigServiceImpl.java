package org.springblade.system.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.common.tenant.PlatformAdminUtil;
import org.springblade.common.tenant.TenantDataSourceRouter;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.core.mp.base.BaseServiceImpl;
import org.springblade.core.secure.utils.SecureUtil;
import org.springblade.core.tenant.TenantUtil;
import org.springblade.core.tool.utils.StringUtil;
import org.springblade.system.entity.TenantFeatureConfig;
import org.springblade.system.mapper.TenantFeatureConfigMapper;
import org.springblade.system.service.ITenantFeatureConfigService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Supplier;

/**
 * 租户级功能配置实现（T3-4）。
 *
 * <p>跨租户配置表统一落共享库（blade）：平台租户与子租户读写必须显式切换 default 数据源，
 * 否则同一张表会按请求租户分裂到 platform_ds / default 两个物理库。写操作通过
 * TransactionTemplate 在强制 default 作用域内开启事务，避免事务先绑定 platform_ds 连接。</p>
 *
 * <p>灰度：userId % 100 &lt; grayRatio 走新值，否则走该配置上一版本的历史值；
 * 未显式传入 userId 时使用当前登录用户，匿名/未知用户按不命中灰度处理（走旧值）。</p>
 */
@Slf4j
@Service
@AllArgsConstructor
public class TenantFeatureConfigServiceImpl
    extends BaseServiceImpl<TenantFeatureConfigMapper, TenantFeatureConfig>
    implements ITenantFeatureConfigService {

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;

    @Override
    public String getValue(String key, String tenantId, Long userId, String defaultValue) {
        if (StringUtil.isBlank(key)) {
            return defaultValue;
        }
        final String tenant = resolveAuthorizedTenant(tenantId);
        final Long effectiveUserId = resolveUserId(userId);
        return inShared("feature-config:get", () -> {
            TenantFeatureConfig cfg = findActive(key, tenant);
            if (cfg == null && !"*".equals(tenant)) {
                cfg = findActive(key, "*");
            }
            if (cfg == null) {
                return defaultValue;
            }
            int ratio = cfg.getGrayRatio() == null ? 100 : cfg.getGrayRatio();
            if (ratio < 100 && cfg.getVersion() != null && cfg.getVersion() > 1) {
                boolean hitNew = effectiveUserId != null && effectiveUserId > 0
                    && Math.floorMod(effectiveUserId, 100L) < ratio;
                if (!hitNew) {
                    return historyValueBefore(key, cfg.getTenantId(), cfg.getVersion(), defaultValue);
                }
            }
            return cfg.getConfigValue();
        });
    }

    @Override
    public TenantFeatureConfig setValue(String key, String tenantId, String value, Integer grayRatio, String remark) {
        if (StringUtil.isBlank(key) || value == null) {
            throw new ServiceException("配置键与值不能为空");
        }
        final String tenant = resolveAuthorizedTenant(tenantId);
        final int ratio = grayRatio == null ? 100 : Math.max(0, Math.min(100, grayRatio));
        return inSharedTransaction("feature-config:set", () -> {
            TenantFeatureConfig exist = findActive(key, tenant);
            int nextVersion = exist == null || exist.getVersion() == null ? 1 : exist.getVersion() + 1;
            if (exist == null) {
                exist = new TenantFeatureConfig();
                exist.setConfigKey(key);
                exist.setTenantId(tenant);
                exist.setStatus(1);
                exist.setIsDeleted(0);
            }
            exist.setConfigValue(value);
            exist.setVersion(nextVersion);
            exist.setGrayRatio(ratio);
            exist.setRemark(remark);
            saveOrUpdate(exist);
            recordHistory(exist.getId(), key, tenant, value, nextVersion, ratio, "UPDATE");
            log.info("[FeatureConfig] set key={} tenant={} v={} gray={}", key, tenant, nextVersion, ratio);
            return exist;
        });
    }

    @Override
    public boolean rollback(String key, String tenantId, int targetVersion) {
        if (StringUtil.isBlank(key)) {
            throw new ServiceException("配置键不能为空");
        }
        if (targetVersion <= 0) {
            throw new ServiceException("目标版本非法: v" + targetVersion);
        }
        final String tenant = resolveAuthorizedTenant(tenantId);
        return inSharedTransaction("feature-config:rollback", () -> {
            TenantFeatureConfig cfg = findActive(key, tenant);
            if (cfg == null) {
                throw new ServiceException("配置不存在");
            }
            int currentVersion = cfg.getVersion() == null ? 1 : cfg.getVersion();
            if (targetVersion >= currentVersion) {
                throw new ServiceException("目标版本必须早于当前版本: target=v" + targetVersion + ", current=v" + currentVersion);
            }
            String targetValue = historyValueAtVersion(key, tenant, targetVersion);
            if (targetValue == null) {
                throw new ServiceException("目标版本不存在: v" + targetVersion);
            }
            int nextVersion = currentVersion + 1;
            cfg.setConfigValue(targetValue);
            cfg.setVersion(nextVersion);
            cfg.setGrayRatio(100);
            updateById(cfg);
            recordHistory(cfg.getId(), key, tenant, targetValue, nextVersion, 100, "ROLLBACK");
            log.info("[FeatureConfig] rollback key={} tenant={} to=v{} as-new-v{}", key, tenant, targetVersion, nextVersion);
            return true;
        });
    }

    /**
     * 解析并校验目标租户：默认当前登录租户；非平台管理员禁止读写其它租户或全局 "*"。
     */
    private String resolveAuthorizedTenant(String requestedTenant) {
        String actorTenant = SecureUtil.getTenantId();
        String tenant = StringUtil.isBlank(requestedTenant) ? actorTenant : requestedTenant.trim();
        if (StringUtil.isBlank(tenant)) {
            throw new ServiceException("配置需要明确租户上下文");
        }
        if ("*".equals(tenant) && !PlatformAdminUtil.isPlatformAdmin()) {
            throw new ServiceException("仅平台管理员可操作全局默认配置");
        }
        if (!tenant.equals(actorTenant) && !PlatformAdminUtil.isPlatformAdmin()) {
            throw new ServiceException("无权操作其它租户的功能配置");
        }
        return tenant;
    }

    /** 未显式指定 userId 时取当前登录用户；匿名/未知返回 null（不命中灰度新值）。 */
    private Long resolveUserId(Long userId) {
        if (userId != null) {
            return userId;
        }
        Long current = SecureUtil.getUserId();
        return current != null && current > 0 ? current : null;
    }

    private TenantFeatureConfig findActive(String key, String tenant) {
        return getOne(Wrappers.<TenantFeatureConfig>lambdaQuery()
            .eq(TenantFeatureConfig::getConfigKey, key)
            .eq(TenantFeatureConfig::getTenantId, tenant)
            .eq(TenantFeatureConfig::getStatus, 1)
            .eq(TenantFeatureConfig::getIsDeleted, 0)
            .last("LIMIT 1"), false);
    }

    /** 在共享库 + 关闭自动租户行过滤的作用域内执行（跨租户配置表为全局控制面）。 */
    private <R> R inShared(String reason, Supplier<R> supplier) {
        return TenantUtil.ignore(() -> TenantDataSourceRouter.useDefault(reason, supplier));
    }

    /** 事务必须在强制 default 作用域内开启，避免先绑定 platform_ds 连接。 */
    private <R> R inSharedTransaction(String reason, Supplier<R> supplier) {
        return inShared(reason, () -> transactionTemplate.execute(status -> supplier.get()));
    }

    /** 读取当前版本之前的最近一条历史值（灰度未命中时回退）。 */
    private String historyValueBefore(String key, String historyTenant, int currentVersion, String def) {
        try {
            return jdbcTemplate.queryForObject(
                "SELECT config_value FROM blade_tenant_feature_config_history "
                    + "WHERE config_key=? AND tenant_id=? AND version<? ORDER BY version DESC, id DESC LIMIT 1",
                String.class, key, historyTenant, currentVersion);
        } catch (org.springframework.dao.EmptyResultDataAccessException e) {
            return def;
        }
    }

    /** 读取指定版本的配置值（回滚目标版本，必须存在对应历史）。 */
    private String historyValueAtVersion(String key, String historyTenant, int version) {
        try {
            return jdbcTemplate.queryForObject(
                "SELECT config_value FROM blade_tenant_feature_config_history "
                    + "WHERE config_key=? AND tenant_id=? AND version=? ORDER BY id DESC LIMIT 1",
                String.class, key, historyTenant, version);
        } catch (org.springframework.dao.EmptyResultDataAccessException e) {
            return null;
        }
    }

    /** 写变更历史（审计与回滚依据） */
    private void recordHistory(Long configId, String key, String tenant, String value,
                               int version, int gray, String changeType) {
        jdbcTemplate.update(
            "INSERT INTO blade_tenant_feature_config_history"
                + "(config_id,config_key,tenant_id,config_value,version,gray_ratio,change_type,operator_id,operator_name) "
                + "VALUES(?,?,?,?,?,?,?,?,?)",
            configId, key, tenant, value, version, gray, changeType,
            SecureUtil.getUserId(), SecureUtil.getUser() == null ? null : SecureUtil.getUser().getUserName());
    }
}
