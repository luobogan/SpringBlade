/**
 * Copyright (c) 2018-2099, Chill Zhuang 庄骞 (bladejava@qq.com).
 * <p>
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * <p>
 * http://www.apache.org/licenses/LICENSE-2.0
 * <p>
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.springblade.message.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.AllArgsConstructor;
import org.springblade.core.mp.base.BaseServiceImpl;
import org.springblade.core.mp.support.Condition;
import org.springblade.core.mp.support.Query;
import org.springblade.core.secure.BladeUser;
import org.springblade.core.tool.api.R;
import org.springblade.core.tool.utils.BeanUtil;
import org.springblade.core.tool.utils.Func;
import org.springblade.message.dto.SessionCreateDTO;
import org.springblade.message.entity.Session;
import org.springblade.message.entity.SessionMember;
import org.springblade.message.mapper.SessionMapper;
import org.springblade.message.mapper.SessionMemberMapper;
import org.springblade.message.service.ISessionService;
import org.springblade.message.vo.SessionVO;
import org.springblade.message.wrapper.SessionWrapper;
import org.springblade.system.user.entity.User;
import org.springblade.system.user.entity.UserInfo;
import org.springblade.system.user.feign.IUserClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 消息会话服务实现类
 *
 * @author Chill
 */
@Service
@AllArgsConstructor
public class SessionServiceImpl extends BaseServiceImpl<SessionMapper, Session> implements ISessionService {

	private final SessionMemberMapper sessionMemberMapper;
	private final IUserClient userClient;

	@Override
	public IPage<SessionVO> pageSessions(Query query, BladeUser user, Boolean hasMessage) {
		List<SessionMember> myMembers = sessionMemberMapper.selectList(
			Wrappers.<SessionMember>lambdaQuery().eq(SessionMember::getUserId, user.getUserId()));
		if (Func.isEmpty(myMembers)) {
			// 不能直接取 query.getSize()/getCurrent()：前端未传 size 时为 null，自动拆箱会 NPE。
			// 走 Condition 的分页装配，与下方正常分支保持一致并可获得默认分页值。
			IPage<Session> emptyPage = Condition.getPage(query);
			return new Page<>(emptyPage.getCurrent(), emptyPage.getSize(), 0L);
		}
		List<Long> sessionIds = myMembers.stream().map(SessionMember::getSessionId).distinct().collect(Collectors.toList());
		Map<Long, Integer> unreadMap = myMembers.stream()
			.collect(Collectors.toMap(SessionMember::getSessionId, SessionMember::getUnreadCount, (a, b) -> a));

		// 按需加载：首屏只取「已有消息」的会话，空会话等滚动到可视区域时再单独取，
		// 避免一次性把全公司（绝大多数为空）的会话全部装配出来。
		LambdaQueryWrapper<Session> wrapper = Wrappers.<Session>lambdaQuery().in(Session::getId, sessionIds);
		if (hasMessage != null) {
			if (hasMessage) {
				wrapper.isNotNull(Session::getLastMessage);
			} else {
				wrapper.isNull(Session::getLastMessage);
			}
		}
		wrapper.orderByDesc(Session::getLastTime);

		IPage<Session> page = page(Condition.getPage(query), wrapper);

		// 成员信息一次性批量取回：原先每页最多 50 个会话会触发 50 次 session_member 查询（N+1），
		// 是首屏耗时的主要来源之一；改为按 sessionId 集合一次查全，再在内存归组复用。
		List<Long> pageSessionIds = page.getRecords().stream().map(Session::getId).collect(Collectors.toList());
		Map<Long, List<Long>> memberIdsMap = new HashMap<>();
		if (Func.isNotEmpty(pageSessionIds)) {
			List<SessionMember> pageMembers = sessionMemberMapper.selectList(
				Wrappers.<SessionMember>lambdaQuery().in(SessionMember::getSessionId, pageSessionIds));
			for (SessionMember member : pageMembers) {
				memberIdsMap.computeIfAbsent(member.getSessionId(), k -> new ArrayList<>()).add(member.getUserId());
			}
		}

		List<SessionVO> vos = page.getRecords().stream().map(session -> {
			SessionVO vo = SessionWrapper.build().entityVO(session);
			vo.setUnreadCount(unreadMap.getOrDefault(session.getId(), 0));
			List<Long> ids = memberIdsMap.getOrDefault(session.getId(), Collections.emptyList());
			vo.setMemberCount(ids.size());
			vo.setMemberIds(ids);
			return vo;
		}).collect(Collectors.toList());

		// 私聊会话标题/头像回填：会话表 name 为空时取对方成员姓名，避免前端只能显示「私聊会话」。
		// 同一页内对方用户去重解析（Map 缓存），避免逐会话重复 Feign 调用。
		Map<Long, User> userCache = new HashMap<>();
		for (SessionVO vo : vos) {
			fillPrivateSessionTitle(vo, user, userCache);
		}

		IPage<SessionVO> result = new Page<>(page.getCurrent(), page.getSize(), page.getTotal());
		result.setRecords(vos);
		return result;
	}

	@Override
	@Transactional(rollbackFor = Exception.class)
	public SessionVO createSession(SessionCreateDTO dto, BladeUser user) {
		List<Long> memberIds = new ArrayList<>(dto.getMemberIds());
		if (Func.isEmpty(memberIds)) {
			throw new IllegalArgumentException("会话成员不能为空");
		}
		// 当前用户必须包含在会话内
		if (!memberIds.contains(user.getUserId())) {
			memberIds.add(user.getUserId());
		}
		// 两人会话幂等复用
		if (memberIds.size() == 2) {
			SessionVO exist = findTwoPersonSession(memberIds, user);
			if (exist != null) {
				return exist;
			}
		}
		Session session = new Session();
		session.setType(memberIds.size() == 2 ? 1 : 2);
		session.setName(dto.getName());
		session.setTenantId(user.getTenantId());
		session.setCreateUser(user.getUserId());
		session.setCreateDept(Func.toLong(user.getDeptId()));
		save(session);

		for (Long memberId : memberIds) {
			SessionMember member = new SessionMember();
			member.setSessionId(session.getId());
			member.setUserId(memberId);
			member.setUnreadCount(0);
			member.setPinned(0);
			member.setMute(0);
			member.setTenantId(user.getTenantId());
			member.setCreateUser(user.getUserId());
			member.setCreateDept(Func.toLong(user.getDeptId()));
			// 直接走 mapper.insert 不经过 BaseServiceImpl.resolveSave，需显式填充逻辑删除/状态，
			// 否则 is_deleted 为 NULL，@TableLogic 查询会过滤掉该成员导致未读红点失效。
			member.setStatus(1);
			member.setIsDeleted(0);
			sessionMemberMapper.insert(member);
		}

		SessionVO vo = SessionWrapper.build().entityVO(session);
		vo.setUnreadCount(0);
		vo.setMemberCount(memberIds.size());
		vo.setMemberIds(memberIds);
		return vo;
	}

	private SessionVO findTwoPersonSession(List<Long> memberIds, BladeUser user) {
		Long a = memberIds.get(0);
		Long b = memberIds.get(1);
		List<SessionMember> aMembers = sessionMemberMapper.selectList(
			Wrappers.<SessionMember>lambdaQuery().eq(SessionMember::getUserId, a));
		for (SessionMember aMember : aMembers) {
			List<SessionMember> members = sessionMemberMapper.selectList(
				Wrappers.<SessionMember>lambdaQuery().eq(SessionMember::getSessionId, aMember.getSessionId()));
			if (members.size() != 2) {
				continue;
			}
			boolean hasA = false;
			boolean hasB = false;
			for (SessionMember m : members) {
				if (m.getUserId().equals(a)) {
					hasA = true;
				} else if (m.getUserId().equals(b)) {
					hasB = true;
				}
			}
			if (hasA && hasB) {
				Session session = getById(aMember.getSessionId());
				if (session != null && Integer.valueOf(1).equals(session.getType())) {
					SessionVO vo = SessionWrapper.build().entityVO(session);
					vo.setUnreadCount(0);
					vo.setMemberCount(members.size());
					vo.setMemberIds(members.stream().map(SessionMember::getUserId).collect(Collectors.toList()));
					fillPrivateSessionTitle(vo, user, new HashMap<>());
					return vo;
				}
			}
		}
		return null;
	}

	/**
	 * 私聊会话标题/头像回填：两人会话不入库名称（name 为空），取对方成员的姓名/头像作为展示，
	 * 否则前端会话列表只能兜底显示「私聊会话」。解析失败不影响主流程（保持空名称由前端兜底）。
	 */
	private void fillPrivateSessionTitle(SessionVO vo, BladeUser user, Map<Long, User> userCache) {
		if (vo == null || !Integer.valueOf(1).equals(vo.getType()) || Func.isNotBlank(vo.getName())) {
			return;
		}
		Long otherId = vo.getMemberIds() == null ? null : vo.getMemberIds().stream()
			.filter(id -> !id.equals(user.getUserId()))
			.findFirst().orElse(null);
		if (otherId == null) {
			return;
		}
		User other = userCache.computeIfAbsent(otherId, this::resolveUser);
		if (other != null) {
			vo.setName(Func.isBlank(other.getName()) ? other.getRealName() : other.getName());
			vo.setAvatar(other.getAvatar());
		}
	}

	private User resolveUser(Long userId) {
		try {
			R<UserInfo> result = userClient.userInfo(userId);
			if (result != null && result.isSuccess() && result.getData() != null
				&& result.getData().getUser() != null && result.getData().getUser().getId() != null) {
				return result.getData().getUser();
			}
		} catch (Exception ignored) {
			// 用户信息解析失败不影响会话主流程
		}
		return null;
	}

}
