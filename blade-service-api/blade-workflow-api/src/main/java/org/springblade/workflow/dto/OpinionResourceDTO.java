package org.springblade.workflow.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 流转意见资源载荷
 *
 * <p>审批意见与发起意见共用；写入时落到 wf_approval_log_ext 与 attach/doc/flow/sign 关联表。</p>
 */
@Data
@Schema(description = "流转意见资源")
public class OpinionResourceDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    @Schema(description = "附件文件ID列表")
    private List<Long> attachmentIds;

    @Schema(description = "相关文档ID列表")
    private List<Long> docIds;

    @Schema(description = "相关流程实例ID列表")
    private List<Long> relatedInstIds;

    @Schema(description = "语音文件ID或URL")
    private String speechAttachment;

    @Schema(description = "位置描述或经纬度")
    private String remarkLocation;

    @Schema(description = "手写签名文件ID")
    private Long signatureFileId;

    @Schema(description = "电子签章ID")
    private Long sealId;

    @Schema(description = "电子签章图片URL")
    private String sealImg;
}
