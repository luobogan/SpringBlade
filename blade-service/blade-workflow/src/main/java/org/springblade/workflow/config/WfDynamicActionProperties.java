package org.springblade.workflow.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 自定义接口动作「在线 Java 源码」安全配置。
 *
 * <p>在线编译等于在服务端执行管理员提交的任意 Java，故默认关闭；仅在受信任的开发/排障环境显式开启。
 * 开启后默认仍要求审核，源码审核通过后才热加载生效。</p>
 */
@Data
@Component
@ConfigurationProperties(prefix = "blade.workflow.dynamic-action")
public class WfDynamicActionProperties {

    /** 是否允许保存在线源码并编译热加载（默认关闭） */
    private boolean enabled = false;

    /** 在线源码保存后是否必须审核通过才生效（默认开启） */
    private boolean approvalRequired = true;

    /** 源码待审核通知的接收人（blade_user.id）；为空时不推送消息中心 */
    private List<Long> auditorUserIds = new ArrayList<>();
}
