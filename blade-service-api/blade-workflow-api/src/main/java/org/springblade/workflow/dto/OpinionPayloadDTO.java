package org.springblade.workflow.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 流转意见回复/交流提交载荷
 */
@Data
@Schema(description = "流转意见回复/交流提交载荷")
public class OpinionPayloadDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    @Schema(description = "回复正文")
    private String content;

    @Schema(description = "引用意见UUID")
    private String quoteUuid;

    @Schema(description = "父回复ID（楼层回复）")
    private Long parentReplyId;

    @Schema(description = "comment/reply/quote")
    private String replyType;

    @Schema(description = "是否匿名")
    private Boolean anonymous;

    @Schema(description = "客户端幂等键（同一操作重试必须带同一个值）")
    private String clientOpId;

    @Schema(description = "显式@用户ID列表（正文 @数字 也会解析）")
    private List<Long> atUserIds;

    @Schema(description = "转发目标用户ID列表（replyType=forward 时写入）")
    private List<Long> forwardUserIds;

    @Schema(description = "回复附件文件ID列表")
    private List<Long> attachmentIds;

    @Schema(description = "签字意见资源：附件/文档/相关流程/语音/位置/签章")
    private OpinionResourceDTO opinionResource;
}
