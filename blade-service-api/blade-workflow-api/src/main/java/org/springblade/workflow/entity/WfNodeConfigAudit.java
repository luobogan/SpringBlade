package org.springblade.workflow.entity;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;

import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springblade.core.tenant.mp.TenantEntity;

/**
 * 流程节点配置变更审计日志。
 *
 * <p>画布每次保存（saveBpmn）时对比节点基础属性与 ext_json，仅在实际变化时留痕，
 * 覆盖 新增 / 改名 / 改类型 / 改会签 / 改排序 / 删除 / 复活 / ext_json 配置变化。</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("wf_node_config_audit")
@Schema(description = "流程节点配置变更审计日志")
public class WfNodeConfigAudit extends TenantEntity {

    private static final long serialVersionUID = 1L;
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;


    @Schema(description = "流程定义ID")
    private Long defId;

    @Schema(description = "节点Key")
    private String nodeKey;

    @Schema(description = "节点名称（变更后）")
    private String nodeName;

    @Schema(description = "动作：CREATE/UPDATE/DELETE/RESTORE")
    private String action;

    @Schema(description = "人类可读变更摘要")
    private String changeSummary;

    @Schema(description = "变更前配置快照（节点基础属性 + extJson）")
    private String beforeJson;

    @Schema(description = "变更后配置快照")
    private String afterJson;

    @Schema(description = "草稿修订号")
    private Long bpmnRevision;

    @Schema(description = "操作人ID")
    private Long operatorId;

    @Schema(description = "操作人账号")
    private String operatorName;
}
