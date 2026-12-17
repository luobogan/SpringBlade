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
 * 流转意见回复/交流视图
 */
@Data
@Schema(description = "流转意见回复/交流")
public class OpinionReplyVO implements Serializable {

    private static final long serialVersionUID = 1L;

    @Schema(description = "回复ID")
    private Long id;

    @Schema(description = "根意见UUID")
    private String logUuid;

    @Schema(description = "父回复ID")
    private Long parentReplyId;

    @Schema(description = "comment/reply/quote")
    private String replyType;

    @Schema(description = "回复正文")
    private String content;

    @Schema(description = "引用意见UUID")
    private String quoteUuid;

    @Schema(description = "操作人姓名（匿名时为讨论者展示名）")
    private String operatorName;

    @JsonFormat(pattern = DateUtil.PATTERN_DATETIME)
    @Schema(description = "回复时间")
    private Date operateTime;

    @Schema(description = "是否匿名")
    private Boolean isAnonymous;

    @Schema(description = "赞数")
    private Integer likeCount;

    @Schema(description = "回复数")
    private Integer replyCount;

    @Schema(description = "是否置顶")
    private Boolean isPinned;

    @Schema(description = "当前用户是否已赞")
    private Boolean isLiked;

    @Schema(description = "当前用户是否已收藏")
    private Boolean isCollected;

    @Schema(description = "@用户ID列表")
    private List<Long> atUserIds = new ArrayList<>();

    @Schema(description = "转发目标用户ID列表")
    private List<Long> forwardUserIds = new ArrayList<>();

    @Schema(description = "回复附件文件ID列表（雪花ID用字符串，避免前端精度丢失）")
    private List<String> attachmentIds = new ArrayList<>();

    @Schema(description = "相关文档ID列表（字符串）")
    private List<String> docIds = new ArrayList<>();

    @Schema(description = "相关流程实例ID列表（字符串）")
    private List<String> relatedInstIds = new ArrayList<>();

    @Schema(description = "语音文件ID或URL")
    private String speechAttachment;

    @Schema(description = "位置描述或经纬度")
    private String remarkLocation;

    @Schema(description = "手写签名文件ID（字符串）")
    private String signatureFileId;

    @Schema(description = "电子签章ID（字符串）")
    private String sealId;

    @Schema(description = "电子签章图片")
    private String sealImg;
}
