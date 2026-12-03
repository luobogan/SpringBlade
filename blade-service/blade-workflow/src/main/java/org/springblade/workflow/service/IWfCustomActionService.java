package org.springblade.workflow.service;

import org.springblade.workflow.entity.WfCustomAction;
import org.springblade.workflow.entity.WfCustomActionAudit;

import java.util.List;

/**
 * 自定义接口动作注册表服务（按「注册自定义接口」）。
 */
public interface IWfCustomActionService {

    /** 已注册动作列表（新增在前） */
    List<WfCustomAction> listAll();

    /** 按接口动作标识取注册记录（运行时执行用） */
    WfCustomAction getByKey(String actionKey);

    /** 按主键取注册记录 */
    WfCustomAction getDetail(Long id);

    /** 按类全名读取工程内 Java 源码（编辑回显用；源码为空时由前端调用） */
    String getSourceCode(String className);

    /** 新增 / 更新（校验标识唯一 + 类文件可加载且实现 IWfCustomAction） */
    boolean saveAction(WfCustomAction action);

    /** 删除（物理删除：唯一索引不含 is_deleted，逻辑删除会占着标识键） */
    boolean removeAction(Long id);

    /** 审核待生效的在线源码：approve=true 通过并热加载，false 驳回且保持原生效版本 */
    boolean approveAction(Long id, boolean approve, String remark);

    /** 某动作的审计日志（按时间倒序） */
    List<WfCustomActionAudit> listAudit(Long actionId);
}
