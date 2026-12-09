package org.springblade.workflow.odoc.number;

import lombok.RequiredArgsConstructor;
import org.springblade.workflow.service.helper.WfSeqIdGenerator;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.secure.BladeUser;
import org.springblade.core.secure.utils.AuthUtil;
import org.springblade.workflow.odoc.entity.WfNumberBizLog;
import org.springblade.workflow.odoc.mapper.WfNumberBizLogMapper;
import org.springframework.stereotype.Component;

import java.util.Date;

/**
 * 编号操作业务日志。写日志失败不影响主流程，仅记录 warn。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WfNumberBizLogService {

    public static final String OP_SEQ_SAVE = "SEQ_SAVE";
    public static final String OP_RESERVE_ADD = "RESERVE_ADD";
    public static final String OP_RESERVE_RELEASE = "RESERVE_RELEASE";
    public static final String OP_FORM_CHANGE = "FORM_CHANGE";

    public static final String BIZ_SEQ = "NUMBER_SEQ";
    public static final String BIZ_RESERVED = "NUMBER_RESERVED";
    public static final String BIZ_FORM = "NUMBER_FORM";

    private final WfSeqIdGenerator seqIdGenerator;
    private final WfNumberBizLogMapper logMapper;

    public void log(String opType, String bizType, String bizId, String detail) {
        try {
            WfNumberBizLog row = new WfNumberBizLog();
            row.setId(seqIdGenerator.nextId());
            row.setOpType(opType);
            row.setBizType(bizType);
            row.setBizId(bizId == null ? null : bizId.length() > 64 ? bizId.substring(0, 64) : bizId);
            row.setDetail(detail == null ? null : detail.length() > 1000 ? detail.substring(0, 1000) : detail);
            row.setCreateTime(new Date());
            row.setStatus(1);
            row.setIsDeleted(0);
            BladeUser user = AuthUtil.getUser();
            if (user != null) {
                row.setOperatorId(user.getUserId());
                row.setOperatorName(user.getUserName());
                row.setTenantId(user.getTenantId());
                row.setCreateUser(user.getUserId());
            }
            logMapper.insert(row);
        } catch (Exception e) {
            log.warn("[wf-number] 业务日志写入失败 opType={} bizId={} err={}", opType, bizId, e.getMessage());
        }
    }
}
