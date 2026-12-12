package org.springblade.system.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.core.mp.base.BaseServiceImpl;
import org.springblade.core.secure.utils.SecureUtil;
import org.springblade.core.tool.utils.StringUtil;
import org.springblade.system.entity.TenantFeatureConfig;
import org.springblade.system.mapper.TenantFeatureConfigMapper;
import org.springblade.system.service.ITenantFeatureConfigService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 租户级功能配置实现（T3-4）。
 * 灰度：userId % 100 < grayRatio 走新值，否则走历史版本值（简单稳定哈希，同用户结果一致）。
 */
@Slf4j
@Service
@AllArgsConstructor
public class TenantFeatureConfigServiceImpl
    extends BaseServiceImpl<TenantFeatureConfigMapper, TenantFeatureConfig>
    implements ITenantFeatureConfigService {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public String getValue(String key, String tenantId, Long userId, String defaultValue) {
        if (StringUtil.isBlank(key)) {
            return defaultValue;
        }
        String tenant = StringUtil.isBlank(tenantId) ? SecureUtil.getTenantId() : tenantId;
        TenantFeatureConfig cfg = getOne(Wrappers.<TenantFeatureConfig>lambdaQuery()
            .eq(TenantFeatureConfig::getConfigKey, key)
            .eq(TenantFeatureConfig::getTenantId, tenant)
            .eq(TenantFeatureConfig::getStatus, 1)
            .eq(TenantFeatureConfig::getIsDeleted, 0)
            .last("LIMIT 1"), false);
        if (cfg == null) {
            // 全局默认（tenant_id='*'）
            cfg = getOne(Wrappers.<TenantFeatureConfig>lambdaQuery()
                .eq(TenantFeatureConfig::getConfigKey, key)
                .eq(TenantFeatureConfig::getTenantId, "*")
                .eq(TenantFeatureConfig::getStatus, 1)
                .eq(TenantFeatureConfig::getIsDeleted, 0)
                .last("LIMIT 1"), false);
        }
        if (cfg == null) {
            return defaultValue;
        }
        // 灰度：未命中新值则返回上一版本值
        int ratio = cfg.getGrayRatio() == null ? 100 : cfg.getGrayRatio();
        if (ratio < 100 && cfg.getVersion() != null && cfg.getVersion() > 1) {
            int bucket = userId == null ? 0 : (int) Math.floorMod(userId, 100);
            if (bucket >= ratio) {
                String prev = previousValue(key, tenant, cfg.getVersion(), defaultValue);
                return prev;
            }
        }
        return cfg.getConfigValue();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TenantFeatureConfig setValue(String key, String tenantId, String value, Integer grayRatio, String remark) {
        if (StringUtil.isBlank(key) || value == null) {
            throw new ServiceException("配置键与值不能为空");
        }
        String tenant = StringUtil.isBlank(tenantId) ? SecureUtil.getTenantId() : tenantId;
        if (StringUtil.isBlank(tenant)) {
            throw new ServiceException("配置需要明确租户上下文");
        }
        TenantFeatureConfig exist = getOne(Wrappers.<TenantFeatureConfig>lambdaQuery()
            .eq(TenantFeatureConfig::getConfigKey, key)
            .eq(TenantFeatureConfig::getTenantId, tenant)
            .eq(TenantFeatureConfig::getIsDeleted, 0)
            .last("LIMIT 1"), false);
        int nextVersion = exist == null ? 1 : (exist.getVersion() == null ? 1 : exist.getVersion() + 1);
        if (exist == null) {
            exist = new TenantFeatureConfig();
            exist.setConfigKey(key);
            exist.setTenantId(tenant);
            exist.setStatus(1);
        }
        exist.setConfigValue(value);
        exist.setVersion(nextVersion);
        exist.setGrayRatio(grayRatio == null ? 100 : Math.max(0, Math.min(100, grayRatio)));
        exist.setRemark(remark);
        saveOrUpdate(exist);
        recordHistory(exist.getId(), key, tenant, value, nextVersion, exist.getGrayRatio(), "UPDATE");
        log.info("[FeatureConfig] set key={} tenant={} v={} gray={}", key, tenant, nextVersion, exist.getGrayRatio());
        return exist;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean rollback(String key, String tenantId, int targetVersion) {
        String tenant = StringUtil.isBlank(tenantId) ? SecureUtil.getTenantId() : tenantId;
        String prev = previousValue(key, tenant, targetVersion, null);
        if (prev == null) {
            throw new ServiceException("目标版本不存在: v" + targetVersion);
        }
        TenantFeatureConfig cfg = getOne(Wrappers.<TenantFeatureConfig>lambdaQuery()
            .eq(TenantFeatureConfig::getConfigKey, key)
            .eq(TenantFeatureConfig::getTenantId, tenant)
            .eq(TenantFeatureConfig::getIsDeleted, 0)
            .last("LIMIT 1"), false);
        if (cfg == null) {
            throw new ServiceException("配置不存在");
        }
        cfg.setConfigValue(prev);
        cfg.setVersion((cfg.getVersion() == null ? 1 : cfg.getVersion()) + 1);
        cfg.setGrayRatio(100);
        updateById(cfg);
        recordHistory(cfg.getId(), key, tenant, prev, cfg.getVersion(), 100, "ROLLBACK");
        log.info("[FeatureConfig] rollback key={} tenant={} to=v{} as-new-v{}", key, tenant, targetVersion, cfg.getVersion());
        return true;
    }

    /** 读取指定版本的值（取 <= version 的最近一条历史） */
    private String previousValue(String key, String tenant, int version, String def) {
        try {
            return jdbcTemplate.queryForObject(
                "SELECT config_value FROM blade_tenant_feature_config_history "
                    + "WHERE config_key=? AND tenant_id=? AND version<=? ORDER BY version DESC LIMIT 1",
                String.class, key, tenant, version);
        } catch (org.springframework.dao.EmptyResultDataAccessException e) {
            return def;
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
