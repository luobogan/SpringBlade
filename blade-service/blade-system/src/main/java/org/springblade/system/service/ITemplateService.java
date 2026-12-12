package org.springblade.system.service;

import org.springblade.core.mp.base.BaseService;
import org.springblade.system.entity.TemplatePackage;
import org.springblade.system.entity.TemplateSubscription;

import java.util.List;

/**
 * 模板包发布/订阅（T2-3）。
 */
public interface ITemplateService extends BaseService<TemplatePackage> {

    /** 发布新版本模板包（ID 全局发号，状态=已发布） */
    TemplatePackage publish(TemplatePackage pkg);

    /** 列出可订阅的已发布模板（排除当前租户自己发布的） */
    List<TemplatePackage> available(String targetTenant);

    /** 订阅：为目标租户创建订阅记录，下发时生成目标租户新 ID 映射 */
    TemplateSubscription subscribe(Long templateId, String targetTenant, boolean overrideFlag);

    /** 查询某租户的订阅列表 */
    List<TemplateSubscription> subscriptions(String targetTenant);

    /** 执行下发：按 template content 在目标租户创建新 ID 的资源（P5 完善复杂内容） */
    boolean deliver(Long subscriptionId);
}
