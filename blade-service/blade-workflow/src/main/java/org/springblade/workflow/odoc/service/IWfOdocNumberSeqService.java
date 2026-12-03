package org.springblade.workflow.odoc.service;

import org.springblade.workflow.odoc.entity.WfOdocNumber;
import org.springblade.workflow.odoc.entity.WfOdocNumberSeq;

import java.util.List;

/**
 * 流程编号多维流水计数器服务。
 */
public interface IWfOdocNumberSeqService {

    /** 占用下一个流水号（返回本次可用流水） */
    int nextSerial(WfOdocNumber rule, NumberDimension dimension);

    /** 预览下一个流水号，不消耗 */
    int previewSerial(WfOdocNumber rule, NumberDimension dimension);

    /** 设置某维度的起始流水（保存后作为下一次取号值） */
    void saveStartSerial(WfOdocNumber rule, NumberDimension dimension, int serial);

    /** 按编号规则列出所有流水计数器（维护页用） */
    List<WfOdocNumberSeq> listByNumberId(Long numberId);

    /** 新增或更新流水计数器（维护页用） */
    void save(WfOdocNumberSeq seq);
}
