package org.springblade.system.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springblade.common.tenant.PlatformAdminUtil;
import org.springblade.common.tenant.TenantDataSourceRouter;
import org.springblade.core.mp.base.BaseServiceImpl;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.core.secure.utils.SecureUtil;
import org.springblade.core.tenant.TenantUtil;
import org.springblade.core.tool.utils.StringUtil;
import org.springblade.system.entity.TemplatePackage;
import org.springblade.system.entity.TemplateSubscription;
import org.springblade.system.mapper.TemplatePackageMapper;
import org.springblade.system.mapper.TemplateSubscriptionMapper;
import org.springblade.system.service.ITemplateService;
import org.springblade.system.service.ITenantService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Supplier;

/**
 * 模板包发布/订阅实现（T2-3）。
 *
 * <p>模板包与订阅关系属于跨租户控制面数据，统一落共享库（blade）。平台租户 000000
 * 发布模板时请求默认路由 platform_ds，必须显式切换 default 数据源并关闭自动租户行过滤，
 * 否则子租户在共享库读不到平台发布的模板包。</p>
 *
 * <p>可见范围：目标租户只能看到自己及祖先租户发布的模板，不能跨分支读取；
 * 订阅/下发目标租户默认当前租户，非平台管理员禁止代其它租户操作。</p>
 *
 * <p>ID 用 Redis 按表发号（blade:id:seq:{table}），与 blade_id_sequence 高水位配套。
 * 下发时为目标租户生成新 ID（id_mapping），不复制源租户主键。</p>
 */
@Slf4j
@Service
@AllArgsConstructor
public class TemplateServiceImpl extends BaseServiceImpl<TemplatePackageMapper, TemplatePackage>
    implements ITemplateService {

    private final TemplateSubscriptionMapper subscriptionMapper;
    private final ITenantService tenantService;
    private final TransactionTemplate transactionTemplate;

    /** 发号专用：StringRedisTemplate 的值序列化为 UTF-8 字符串，避免 JDK 序列化器读取数字串时反序列化失败。 */
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.data.redis.core.StringRedisTemplate stringRedisTemplate;

    private static final long SEQ_FLOOR = 4000000035L;

    @Override
    public TemplatePackage publish(TemplatePackage pkg) {
        final String sourceTenant = SecureUtil.getTenantId();
        if (StringUtil.isBlank(sourceTenant)) {
            throw new ServiceException("发布模板包需要明确租户上下文");
        }
        if (StringUtil.isBlank(pkg.getPackageCode())) {
            throw new ServiceException("模板包编码不能为空");
        }
        return inSharedTransaction("template:publish", () -> {
            // 同租户同编码取最大版本号 +1
            TemplatePackage last = getOne(Wrappers.<TemplatePackage>lambdaQuery()
                .eq(TemplatePackage::getSourceTenant, sourceTenant)
                .eq(TemplatePackage::getPackageCode, pkg.getPackageCode())
                .eq(TemplatePackage::getIsDeleted, 0)
                .orderByDesc(TemplatePackage::getVersion).last("LIMIT 1"), false);
            int nextVersion = last == null ? 1 : (last.getVersion() == null ? 1 : last.getVersion() + 1);

            pkg.setId(nextId("blade_template_package"));
            pkg.setVersion(nextVersion);
            pkg.setSourceTenant(sourceTenant);
            pkg.setTenantId(sourceTenant);
            pkg.setStatus(1);
            pkg.setPublishedAt(LocalDateTime.now());
            pkg.setIsDeleted(0);
            save(pkg);
            log.info("[Template] publish: id={} code={} v={} tenant={}", pkg.getId(), pkg.getPackageCode(), nextVersion, sourceTenant);
            return pkg;
        });
    }

    @Override
    public List<TemplatePackage> available(String targetTenant) {
        final String tenant = resolveAuthorizedTenant(targetTenant, false);
        // §4.5：子租户只能看「自己及祖先」发布的模板，不能看兄弟/无关租户。
        // 可见范围由租户树（tenant_path）推导，租户注册表同样位于共享库。
        return inShared("template:available", () -> {
            java.util.List<String> visible = tenantService.ancestorTenantIds(tenant);
            if (visible.isEmpty()) {
                return java.util.Collections.emptyList();
            }
            return list(Wrappers.<TemplatePackage>lambdaQuery()
                .eq(TemplatePackage::getStatus, 1)
                .eq(TemplatePackage::getIsDeleted, 0)
                .in(TemplatePackage::getSourceTenant, visible)
                .ne(TemplatePackage::getSourceTenant, tenant)
                .orderByDesc(TemplatePackage::getPublishedAt));
        });
    }

    @Override
    public TemplateSubscription subscribe(Long templateId, String targetTenant, boolean overrideFlag) {
        if (templateId == null) {
            throw new ServiceException("模板包ID不能为空");
        }
        final String tenant = resolveAuthorizedTenant(targetTenant, true);
        return inSharedTransaction("template:subscribe", () -> {
            TemplatePackage tpl = getById(templateId);
            if (tpl == null || !Integer.valueOf(1).equals(tpl.getStatus())) {
                throw new ServiceException("模板包不存在或未发布");
            }
            if (tenant.equals(tpl.getSourceTenant())) {
                throw new ServiceException("不能订阅自己发布的模板包");
            }
            // 仅允许订阅 ancestor 模板（禁止通过遍历 ID 订阅兄弟/无关租户模板）
            java.util.List<String> visible = tenantService.ancestorTenantIds(tenant);
            if (!visible.contains(tpl.getSourceTenant())) {
                throw new ServiceException("无权订阅非祖先租户发布的模板包");
            }
            // 幂等：已订阅则更新覆盖标记
            TemplateSubscription exist = subscriptionMapper.selectOne(Wrappers.<TemplateSubscription>lambdaQuery()
                .eq(TemplateSubscription::getTemplateId, templateId)
                .eq(TemplateSubscription::getTargetTenant, tenant)
                .eq(TemplateSubscription::getIsDeleted, 0).last("LIMIT 1"), false);
            if (exist != null) {
                exist.setOverrideFlag(overrideFlag ? 1 : 0);
                subscriptionMapper.updateById(exist);
                return exist;
            }
            TemplateSubscription sub = new TemplateSubscription();
            sub.setId(nextId("blade_template_subscription"));
            sub.setTemplateId(templateId);
            sub.setTargetTenant(tenant);
            sub.setTenantId(tenant);
            sub.setStatus(0);
            sub.setOverrideFlag(overrideFlag ? 1 : 0);
            sub.setIsDeleted(0);
            subscriptionMapper.insert(sub);
            log.info("[Template] subscribe: id={} tpl={} tenant={}", sub.getId(), templateId, tenant);
            return sub;
        });
    }

    @Override
    public List<TemplateSubscription> subscriptions(String targetTenant) {
        final String tenant = resolveAuthorizedTenant(targetTenant, false);
        return inShared("template:subscriptions", () -> subscriptionMapper.selectList(
            Wrappers.<TemplateSubscription>lambdaQuery()
                .eq(TemplateSubscription::getTargetTenant, tenant)
                .eq(TemplateSubscription::getIsDeleted, 0)
                .orderByDesc(TemplateSubscription::getCreateTime)));
    }

    @Override
    public boolean deliver(Long subscriptionId) {
        if (subscriptionId == null) {
            throw new ServiceException("订阅记录ID不能为空");
        }
        final String actorTenant = SecureUtil.getTenantId();
        return inSharedTransaction("template:deliver", () -> {
            TemplateSubscription sub = subscriptionMapper.selectById(subscriptionId);
            if (sub == null) {
                throw new ServiceException("订阅记录不存在");
            }
            if (!PlatformAdminUtil.isPlatformAdmin() && !StringUtil.equals(actorTenant, sub.getTargetTenant())) {
                throw new ServiceException("无权下发其它租户的模板订阅");
            }
            TemplatePackage tpl = getById(sub.getTemplateId());
            if (tpl == null || StringUtil.isBlank(tpl.getContent())) {
                throw new ServiceException("模板内容为空，无法下发");
            }
            if (tenantService.ancestorTenantIds(sub.getTargetTenant()).indexOf(tpl.getSourceTenant()) < 0) {
                throw new ServiceException("无权下发非祖先租户发布的模板包");
            }
            // 幂等：已下发过（status=1 且映射非空）且非覆盖订阅时直接返回，避免重复下发重新发号、
            // 造成 id_mapping 漂移（同一源ID每次映射到不同新ID，下游无法稳定引用）。
            if (Integer.valueOf(1).equals(sub.getStatus())
                && StringUtil.isNotBlank(sub.getIdMapping())
                && !Integer.valueOf(1).equals(sub.getOverrideFlag())) {
                log.info("[Template] deliver skip(idempotent): sub={} mapping={}", sub.getId(), sub.getIdMapping());
                return true;
            }
            // T2-3 落地范围：为目标租户分配新 ID 并记录映射（不复制源主键）。
            // 具体流程/表单实例的落库由 P5 交换中心结合 Feign 调用 blade-workflow/formmode 完成。
            String idMapping = buildNewIdMapping(tpl.getContent(), sub.getTargetTenant());
            sub.setIdMapping(idMapping);
            sub.setStatus(1);
            subscriptionMapper.updateById(sub);
            log.info("[Template] deliver: sub={} tpl={} tenant={} mapping={}", sub.getId(), tpl.getId(), sub.getTargetTenant(), idMapping);
            return true;
        });
    }

    /**
     * 解析并校验目标租户：
     * - 默认当前登录租户；
     * - 非平台管理员查询其它租户直接拒绝（不静默返回空）；
     * - 订阅代其它租户操作必须为平台管理员，仅当 manage=true 时允许平台管理员代操作。
     */
    private String resolveAuthorizedTenant(String requestedTenant, boolean manage) {
        String actor = SecureUtil.getTenantId();
        if (StringUtil.isBlank(actor)) {
            throw new ServiceException("缺少租户上下文");
        }
        String tenant = StringUtil.isBlank(requestedTenant) ? actor : requestedTenant.trim();
        if (!tenant.equals(actor)) {
            if (!PlatformAdminUtil.isPlatformAdmin()) {
                throw new ServiceException(manage ? "无权代其它租户订阅或下发模板" : "无权查看其它租户的模板订阅范围");
            }
        }
        return tenant;
    }

    /** 在共享库 + 关闭自动租户行过滤的作用域内执行（模板控制面为跨租户全局数据）。 */
    private <R> R inShared(String reason, Supplier<R> supplier) {
        return TenantUtil.ignore(() -> TenantDataSourceRouter.useDefault(reason, supplier));
    }

    /** 事务必须在强制 default 作用域内开启，避免先绑定 platform_ds 连接。 */
    private <R> R inSharedTransaction(String reason, Supplier<R> supplier) {
        return inShared(reason, () -> transactionTemplate.execute(status -> supplier.get()));
    }

    /** 为 content 中的每个源 ID 在目标租户分配新 ID（JSON 字符串映射） */
    private String buildNewIdMapping(String content, String targetTenant) {
        // 简化实现：从 content 中提取 "sourceId" 占位字段（形如 "sourceId":123），逐个分配新 ID。
        // 完整实现需解析 content JSON 并区分 defId/formId，由 P5 交换中心扩展。
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"sourceId\"\\s*:\\s*(\\d+)").matcher(content);
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        while (m.find()) {
            long oldId = Long.parseLong(m.group(1));
            long newId = nextId("blade_template_subscription");
            if (!first) sb.append(',');
            sb.append('"').append(oldId).append("\":").append(newId);
            first = false;
        }
        return sb.append('}').toString();
    }

    /** Redis 按表发号（水位兜底：key 不存在时先 SET 到水位） */
    private Long nextId(String table) {
        String key = "blade:id:seq:" + table;
        // 修复：bladeRedis 的 RedisTemplate 值序列化器为 JDK 序列化，而发号 key 由 incr 维护数字字符串，
        // 任何 get() 都会触发 JDK 反序列化失败（Cannot deserialize）。改用 StringRedisTemplate（UTF-8）。
        if (!Boolean.TRUE.equals(stringRedisTemplate.hasKey(key))) {
            stringRedisTemplate.opsForValue().set(key, String.valueOf(SEQ_FLOOR));
        }
        Long id = stringRedisTemplate.opsForValue().increment(key);
        if (id == null || id < SEQ_FLOOR) {
            throw new ServiceException("模板全局发号失败: " + table);
        }
        return id;
    }
}
