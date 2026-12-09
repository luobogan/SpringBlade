package org.springblade.workflow.odoc.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.springblade.workflow.service.helper.WfSeqIdGenerator;
import org.springblade.workflow.odoc.entity.WfOdocNumberAbbr;
import org.springblade.workflow.odoc.mapper.WfOdocNumberAbbrMapper;
import org.springblade.workflow.odoc.service.IWfOdocNumberAbbrService;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 流程编号简称/编码配置服务实现。
 */
@Service
@RequiredArgsConstructor
public class WfOdocNumberAbbrServiceImpl implements IWfOdocNumberAbbrService {

    private final WfSeqIdGenerator seqIdGenerator;
    private final WfOdocNumberAbbrMapper abbrMapper;

    @Override
    public String resolve(Long numberId, String abbrType, String bizKey, boolean enableCode) {
        if (numberId == null || abbrType == null || bizKey == null) {
            return null;
        }
        WfOdocNumberAbbr abbr = abbrMapper.selectOne(Wrappers.<WfOdocNumberAbbr>lambdaQuery()
            .eq(WfOdocNumberAbbr::getNumberId, numberId)
            .eq(WfOdocNumberAbbr::getAbbrType, abbrType)
            .eq(WfOdocNumberAbbr::getBizKey, bizKey)
            .eq(WfOdocNumberAbbr::getEnabled, 1)
            .eq(WfOdocNumberAbbr::getIsDeleted, 0)
            .last(" limit 1"));
        if (abbr == null) {
            return null;
        }
        if (enableCode && abbr.getCode() != null && !abbr.getCode().isBlank()) {
            return abbr.getCode();
        }
        return abbr.getName();
    }

    @Override
    public List<WfOdocNumberAbbr> listByNumberId(Long numberId) {
        return abbrMapper.selectList(Wrappers.<WfOdocNumberAbbr>lambdaQuery()
            .eq(WfOdocNumberAbbr::getNumberId, numberId)
            .eq(WfOdocNumberAbbr::getIsDeleted, 0)
            .orderByAsc(WfOdocNumberAbbr::getAbbrType, WfOdocNumberAbbr::getBizKey));
    }

    @Override
    public void save(WfOdocNumberAbbr abbr) {
        if (abbr == null) {
            return;
        }
        if (abbr.getId() == null) {
            abbr.setId(seqIdGenerator.nextId());
            if (abbr.getEnabled() == null) {
                abbr.setEnabled(1);
            }
            abbrMapper.insert(abbr);
        } else {
            abbrMapper.updateById(abbr);
        }
    }

    @Override
    public void remove(Long id) {
        if (id == null) {
            return;
        }
        WfOdocNumberAbbr abbr = new WfOdocNumberAbbr();
        abbr.setId(id);
        abbr.setIsDeleted(1);
        abbrMapper.updateById(abbr);
    }
}
