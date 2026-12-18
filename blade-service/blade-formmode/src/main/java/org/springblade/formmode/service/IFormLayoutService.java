package org.springblade.formmode.service;

import com.baomidou.mybatisplus.spring.service.IService;
import org.springblade.formmode.entity.FormLayout;

import java.util.List;

/**
 * 表单布局服务接口
 */
public interface IFormLayoutService extends IService<FormLayout> {

    /**
     * 根据表单ID获取布局（兼容旧调用：返回该表单最新一条布局）
     * @param formId 表单ID
     * @return 表单布局
     */
    FormLayout getByFormId(Long formId);

    /**
     * 按 formId + 布局类型 + 节点Key 解析布局（带回退）。
     *
     * <p>回退优先级：
     * ① 节点级(指定类型) → ② 节点级(默认类型0) → ③ 表单级(指定类型)
     * → ④ 表单级(默认类型0) → ⑤ 该表单任意最新一条（兼容旧数据）。</p>
     *
     * @param formId     表单ID
     * @param layoutType 布局类型（null 视为默认 0）
     * @param nodeKey    流程节点Key（空=表单级通用）
     */
    FormLayout getByFormId(Long formId, Integer layoutType, String nodeKey);

    /**
     * 按 formId + 布局类型 + 节点Key 解析布局（可控制是否继承表单级通用布局）。
     *
     * <p>inherit=true（默认，运行时渲染/跨服务 Feign 使用）：节点无自身布局时回退到表单级通用布局；<br>
     * inherit=false（布局设计器使用）：**只认节点级布局**，该节点没配过就返回 null，
     * 设计器打开空白，供该节点从零独立设计（不受该表单已配的通用布局影响）。</p>
     *
     * @param formId     表单ID
     * @param layoutType 布局类型（null 视为默认 0）
     * @param nodeKey    流程节点Key（空=表单级通用）
     * @param inherit    节点无自身布局时是否继承表单级通用布局
     */
    FormLayout getByFormId(Long formId, Integer layoutType, String nodeKey, boolean inherit);

    /**
     * 按表单结构版本快照解析布局（回显旧单/在途单用）。
     *
     * <p>formVersion 为空或 &lt;=0 时等价于当前布局解析；指定版本时：
     * 快照存在则仅在快照 layouts 内按同一回退规则解析；快照不存在则回退当前布局。</p>
     *
     * @param formId      表单ID
     * @param layoutType  布局类型（null 视为默认 0）
     * @param nodeKey     流程节点Key（空=表单级通用）
     * @param inherit     节点无自身布局时是否继承表单级通用布局
     * @param formVersion 表单结构版本号（可空）
     */
    FormLayout getByFormId(Long formId, Integer layoutType, String nodeKey, boolean inherit, Integer formVersion);

    /**
     * 列出表单下的布局（可按类型/节点过滤）
     * @param formId     表单ID
     * @param layoutType 布局类型（可空）
     * @param nodeKey    节点Key（可空）
     */
    List<FormLayout> listByFormId(Long formId, Integer layoutType, String nodeKey);

    /**
     * 保存表单布局
     * @param formLayout 表单布局
     * @return 是否成功
     */
    boolean saveFormLayout(FormLayout formLayout);

    /**
     * 按主键删除布局（校验归属当前租户，禁止跨租户删除）
     */
    boolean deleteLayoutById(Long id);

    /**
     * 删除某表单下绑定到指定流程节点的**全部**布局（含各布局类型）。
     *
     * <p>流程节点被移除时调用：否则该节点保存过的布局会成为孤儿数据
     * （节点已不存在，但 form_layout 里仍挂着 node_key，且运行时不再被读到）。</p>
     *
     * @param formId  表单ID
     * @param nodeKey 流程节点Key
     * @return 是否删除成功（无记录时返回 true）
     */
    boolean deleteByNode(Long formId, String nodeKey);

    /**
     * 解析布局JSON
     * @param layoutJson 布局JSON
     * @return 解析结果
     */
    String parseLayoutJson(String layoutJson);
}
