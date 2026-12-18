package org.springblade.workflow.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import org.springblade.core.tool.utils.DateUtil;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 可收回的抄送批次（对齐 E9 {@code getForwardDatas} 返回的 tableDatas）。
 *
 * <p>按「一次抄送动作」聚合为一条批次（{@code wf_ext_task.ext_json.batchId}），
 * 弹窗表格一行对应一个批次，可多选批量收回。</p>
 */
@Data
@Schema(description = "可收回的抄送批次列表")
public class CirculateRetractableVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @Schema(description = "当前用户是否存在可收回的抄送批次（前端据此显隐菜单）")
    private boolean canRetract;

    @Schema(description = "批次列表（时间倒序）")
    private List<Batch> batches = new ArrayList<>();

    @Data
    @Schema(description = "抄送批次")
    public static class Batch implements Serializable {

        private static final long serialVersionUID = 1L;

        @Schema(description = "批次ID（一次抄送动作的标识）")
        private String batchId;

        @Schema(description = "抄送所在节点Key")
        private String nodeKey;

        @Schema(description = "抄送所在节点名称")
        private String nodeName;

        @Schema(description = "抄送人ID")
        private Long operatorId;

        @Schema(description = "抄送人姓名")
        private String operatorName;

        @Schema(description = "抄送时间")
        @JsonFormat(pattern = DateUtil.PATTERN_DATETIME)
        private Date operateTime;

        @Schema(description = "抄送意见")
        private String opinion;

        @Schema(description = "是否可收回（节点设置「已读后不可收回」且已有接收人读过时为 false）")
        private boolean retractable;

        @Schema(description = "不可收回原因（可收回时为空）")
        private String reason;

        @Schema(description = "接收人列表")
        private List<Recipient> recipients = new ArrayList<>();
    }

    @Data
    @Schema(description = "抄送接收人")
    public static class Recipient implements Serializable {

        private static final long serialVersionUID = 1L;

        @Schema(description = "接收人ID")
        private Long assignee;

        @Schema(description = "接收人姓名")
        private String assigneeName;

        @Schema(description = "扩展任务状态：0未读 1已读")
        private Integer status;

        @Schema(description = "是否已读（view_time 非空或 status=1）")
        private boolean read;

        @Schema(description = "首次查看时间")
        @JsonFormat(pattern = DateUtil.PATTERN_DATETIME)
        private Date viewTime;
    }
}
