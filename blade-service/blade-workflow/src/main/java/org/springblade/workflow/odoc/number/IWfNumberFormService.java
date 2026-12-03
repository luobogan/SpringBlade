package org.springblade.workflow.odoc.number;

import org.springblade.workflow.odoc.entity.WfOdocNumberReserved;

import java.util.List;

/**
 * 表单侧编号操作服务：重新取号、选用预留号、手工改号、可用预留号列表。
 */
public interface IWfNumberFormService {

    /** 按实例取号并回写业务表；force=false 时已有编号直接返回，force=true 时释放旧预留号 */
    String assignForForm(Long instanceId, boolean force, Long oldReservedId);

    /** 手工改号并回写业务表；可同时翻转预留号占用 */
    String changeForForm(Long instanceId, String number, Long oldReservedId, Long newReservedId);

    /** 当前流程可用的预留编号 */
    List<WfOdocNumberReserved> listAvailable(Long defId);
}
