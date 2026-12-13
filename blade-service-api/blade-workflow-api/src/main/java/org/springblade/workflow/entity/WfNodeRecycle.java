package org.springblade.workflow.entity;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;

import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springblade.core.tenant.mp.TenantEntity;

/**
 * 流程节点回收站（删除节点配置快照）。
 *
 * <p>BPMN 是节点可见性的唯一权威源；删除节点时把完整配置快照存此表，
 * 恢复时由前端重建画布节点 + 快照 wf: 扩展写回 BPMN。</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("wf_node_recycle")
@Schema(description = "流程节点回收站")
public class WfNodeRecycle extends TenantEntity {

    private static final long serialVersionUID = 1L;
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;


    @Schema(description = "流程定义ID")
    private Long defId;

    @Schema(description = "节点Key")
    private String nodeKey;

    @Schema(description = "节点名称")
    private String nodeName;

    @Schema(description = "节点类型")
    private Integer nodeType;

    @Schema(description = "原排序")
    private Integer sortOrder;

    @Schema(description = "删除前完整配置快照 JSON")
    private String snapshotJson;

    @Schema(description = "删除时草稿修订号")
    private Long bpmnRevision;

    @Schema(description = "删除操作人ID")
    private Long operatorId;

    @Schema(description = "删除操作人账号")
    private String operatorName;
}
