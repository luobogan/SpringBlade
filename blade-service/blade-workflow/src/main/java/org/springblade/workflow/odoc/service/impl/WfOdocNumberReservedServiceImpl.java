package org.springblade.workflow.odoc.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.springblade.workflow.service.helper.WfSeqIdGenerator;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.secure.utils.AuthUtil;
import org.springblade.workflow.odoc.entity.WfOdocNumberRequest;
import org.springblade.workflow.odoc.entity.WfOdocNumberReserved;
import org.springblade.workflow.odoc.mapper.WfOdocNumberRequestMapper;
import org.springblade.workflow.odoc.mapper.WfOdocNumberReservedMapper;
import org.springblade.workflow.odoc.number.WfNumberBizLogService;
import org.springblade.workflow.odoc.service.IWfOdocNumberReservedService;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 文号保留号服务实现（直接基于 Mapper，未继承 MP IService）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WfOdocNumberReservedServiceImpl implements IWfOdocNumberReservedService {

	private final WfOdocNumberReservedMapper reservedMapper;
	private final WfOdocNumberRequestMapper requestMapper;
	private final WfNumberBizLogService bizLogService;
	private final WfSeqIdGenerator seqIdGenerator;

	@Override
	public Set<Integer> activeSerialSet(Long numberId) {
		List<WfOdocNumberReserved> list = reservedMapper.selectList(Wrappers.<WfOdocNumberReserved>lambdaQuery()
			.eq(WfOdocNumberReserved::getNumberId, numberId)
			.and(w -> w.isNull(WfOdocNumberReserved::getHasDeleted).or().eq(WfOdocNumberReserved::getHasDeleted, 0))
			.and(w -> w.isNull(WfOdocNumberReserved::getExpireTime)
				.or().gt(WfOdocNumberReserved::getExpireTime, LocalDateTime.now())));
		return list.stream().map(WfOdocNumberReserved::getSerial).collect(Collectors.toSet());
	}

	@Override
	public List<WfOdocNumberReserved> listByNumberId(Long numberId) {
		return reservedMapper.selectList(Wrappers.<WfOdocNumberReserved>lambdaQuery()
			.eq(WfOdocNumberReserved::getNumberId, numberId)
			.and(w -> w.isNull(WfOdocNumberReserved::getHasDeleted).or().eq(WfOdocNumberReserved::getHasDeleted, 0))
			.and(w -> w.isNull(WfOdocNumberReserved::getHasUsed).or().eq(WfOdocNumberReserved::getHasUsed, 0))
			.orderByAsc(WfOdocNumberReserved::getSerial));
	}

	@Override
	public int reserveRange(Long numberId, int startSerial, int endSerial, LocalDateTime expireTime, String description) {
		if (numberId == null) {
			throw new IllegalArgumentException("numberId 不能为空");
		}
		if (startSerial > endSerial) {
			int t = startSerial;
			startSerial = endSerial;
			endSerial = t;
		}
		Set<Integer> active = reservedMapper.selectList(Wrappers.<WfOdocNumberReserved>lambdaQuery()
				.eq(WfOdocNumberReserved::getNumberId, numberId)
				.and(w -> w.isNull(WfOdocNumberReserved::getHasDeleted).or().eq(WfOdocNumberReserved::getHasDeleted, 0)))
			.stream()
			.map(WfOdocNumberReserved::getSerial)
			.collect(Collectors.toSet());
		Set<Integer> used = requestMapper.selectList(Wrappers.<WfOdocNumberRequest>lambdaQuery()
				.eq(WfOdocNumberRequest::getNumberId, numberId)
				.isNotNull(WfOdocNumberRequest::getSerial))
			.stream()
			.map(WfOdocNumberRequest::getSerial)
			.collect(Collectors.toSet());
		active.addAll(used);
		java.util.Map<Integer, Long> softDeleted = reservedMapper.selectList(Wrappers.<WfOdocNumberReserved>lambdaQuery()
				.eq(WfOdocNumberReserved::getNumberId, numberId)
				.eq(WfOdocNumberReserved::getHasDeleted, 1))
			.stream()
			.collect(Collectors.toMap(WfOdocNumberReserved::getSerial, WfOdocNumberReserved::getId, (a, b) -> a));
		Long reservedBy = AuthUtil.getUserId();
		int cnt = 0;
		for (int s = startSerial; s <= endSerial; s++) {
			if (active.contains(s)) {
				continue;
			}
			Long oldId = softDeleted.get(s);
			if (oldId != null) {
				WfOdocNumberReserved revive = new WfOdocNumberReserved();
				revive.setId(oldId);
				revive.setHasDeleted(0);
				revive.setHasUsed(0);
				revive.setReservedBy(reservedBy);
				revive.setExpireTime(expireTime);
				revive.setDescription(description);
				reservedMapper.updateById(revive);
				cnt += 1;
				continue;
			}
			WfOdocNumberReserved r = new WfOdocNumberReserved();
			r.setId(seqIdGenerator.nextId());
			r.setNumberId(numberId);
			r.setSerial(s);
			r.setReservedBy(reservedBy);
			r.setHasUsed(0);
			r.setHasDeleted(0);
			r.setExpireTime(expireTime);
			r.setDescription(description);
			reservedMapper.insert(r);
			cnt += 1;
		}
		bizLogService.log(WfNumberBizLogService.OP_RESERVE_ADD, WfNumberBizLogService.BIZ_RESERVED,
			String.valueOf(numberId),
			String.format("预留号新增 numberId=%s range=[%s,%s] count=%s desc=%s",
				numberId, startSerial, endSerial, cnt, description));
		return cnt;
	}

	@Override
	public boolean removeReserved(Long id) {
		if (id == null) {
			return false;
		}
		WfOdocNumberReserved row = new WfOdocNumberReserved();
		row.setId(id);
		row.setHasDeleted(1);
		row.setHasUsed(0);
		boolean ok = reservedMapper.updateById(row) > 0;
		bizLogService.log(WfNumberBizLogService.OP_RESERVE_RELEASE, WfNumberBizLogService.BIZ_RESERVED,
			String.valueOf(id), String.format("预留号释放 id=%s success=%s", id, ok));
		return ok;
	}

	@Override
	public void markUsed(Long numberId, Long oldReservedId, Long newReservedId) {
		if (numberId == null) {
			return;
		}
		if (oldReservedId != null && !oldReservedId.equals(newReservedId)) {
			WfOdocNumberReserved release = new WfOdocNumberReserved();
			release.setId(oldReservedId);
			release.setHasUsed(0);
			reservedMapper.updateById(release);
		}
		if (newReservedId != null) {
			WfOdocNumberReserved used = new WfOdocNumberReserved();
			used.setId(newReservedId);
			used.setHasUsed(1);
			used.setHasDeleted(0);
			reservedMapper.updateById(used);
		}
	}
}
