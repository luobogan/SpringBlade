package org.springblade.workflow.odoc.service;

import org.springblade.workflow.odoc.entity.WfOdocNumberAbbr;

import java.util.List;

/**
 * 流程编号简称/编码配置服务。
 */
public interface IWfOdocNumberAbbrService {

    /** 按组成项解析显示值：enableCode=1 优先编码，否则优先简称 */
    String resolve(Long numberId, String abbrType, String bizKey, boolean enableCode);

    List<WfOdocNumberAbbr> listByNumberId(Long numberId);

    void save(WfOdocNumberAbbr abbr);

    void remove(Long id);
}
