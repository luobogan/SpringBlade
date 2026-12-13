package org.springblade.workflow.supervise.entity;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;

import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springblade.core.tenant.mp.TenantEntity;

import java.time.LocalDateTime;

/**
 * 流程级「督办运行记录」（对应 E9 {@code WORKFLOW_SUPERVISEOPERATOR}）。
 *
 * <p><b>与公文督办的区分</b>：E9 的「流程督办」与「公文督办」是两套独立机制。
 * 流程督办由路径设置中的「督办者设置」在每次流转后<b>自动</b>重算生成
 * （E9: {@code SuperviseManagerBiz#setSupervise}），<b>不能</b>人工为某条实例手工发起，
 * 也<b>没有</b>「办理期限」字段（时限属于独立的节点超时设置）；
 * 公文督办则可以人工发起并带办理期限。</p>
 *
 * <p>{@code logType='s'} 表示该督办人已完成督办（E9 {@code DoSuperviseCmd} 成功后回写
 * {@code LOGTYPE='s'}），督办中心据此区分「未督办 / 已督办」页签。</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("wf_supervise_operator")
@Schema(description = "流程级督办运行记录")
public class WfSuperviseOperator extends TenantEntity {

    private static final long serialVersionUID = 1L;
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;


    /** 留痕标记：已督办（对应 E9 LOGTYPE='s'） */
    public static final String LOG_TYPE_SUPERVISED = "s";

    @Schema(description = "流程实例ID")
    private Long instanceId;

    @Schema(description = "流程定义ID")
    private Long defId;

    @Schema(description = "督办人用户ID")
    private Long supervisorId;

    @Schema(description = "督办人类型：0人员")
    private Integer supervisorType;

    @Schema(description = "被督办人（流程发起人）ID")
    private Long starterId;

    @Schema(description = "计算督办人时所在节点")
    private String nodeKey;

    @Schema(description = "节点类型")
    private Integer nodeType;

    @Schema(description = "督办者配置行ID（指向 wf_supervise_config.id）")
    private Long groupDetailId;

    @Schema(description = "督办留痕：s=已督办；空=未督办")
    private String logType;

    @Schema(description = "接收日期")
    private LocalDateTime receiveDate;

    @Schema(description = "接收时间")
    private LocalDateTime receiveTime;

    @Schema(description = "最近催办提醒时间")
    private LocalDateTime lastRemindTime;

    @Schema(description = "备注")
    private String remark;

    @Schema(description = "测试态标记 1=测试产生")
    private Integer isTest;

}
