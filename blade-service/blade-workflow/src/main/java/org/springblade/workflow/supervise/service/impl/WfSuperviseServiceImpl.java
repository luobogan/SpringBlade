package org.springblade.workflow.supervise.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.core.secure.utils.SecureUtil;
import org.springblade.core.tool.api.R;
import org.springblade.core.tool.jackson.JsonUtil;
import org.springblade.message.dto.NoticeSendDTO;
import org.springblade.message.feign.INoticeClient;
import org.springblade.system.user.feign.IUserClient;
import org.springblade.system.user.vo.UserVO;
import org.springblade.workflow.entity.WfFormSnapshot;
import org.springblade.workflow.entity.WfInstance;
import org.springblade.workflow.entity.WfProcessDefinition;
import org.springblade.workflow.entity.WfProcessNode;
import org.springblade.workflow.entity.WfTask;
import org.springblade.workflow.mapper.WfFormSnapshotMapper;
import org.springblade.workflow.mapper.WfInstanceMapper;
import org.springblade.workflow.mapper.WfProcessDefinitionMapper;
import org.springblade.workflow.mapper.WfProcessNodeMapper;
import org.springblade.workflow.mapper.WfTaskMapper;
import org.springblade.workflow.resolver.WfOperatorResolver;
import org.springblade.workflow.service.IWfTaskService;
import org.springblade.workflow.service.helper.WfTaskActReader;
import org.springblade.workflow.supervise.entity.WfSuperviseConfig;
import org.springblade.workflow.supervise.entity.WfSuperviseOperator;
import org.springblade.workflow.supervise.entity.WfWorkflowAttention;
import org.springblade.workflow.supervise.mapper.WfSuperviseConfigMapper;
import org.springblade.workflow.supervise.mapper.WfSuperviseOperatorMapper;
import org.springblade.workflow.supervise.mapper.WfWorkflowAttentionMapper;
import org.springblade.workflow.supervise.service.IWfSuperviseService;
import org.springblade.workflow.supervise.vo.SuperviseConfigVO;
import org.springblade.workflow.supervise.vo.SuperviseVO;
import org.springblade.workflow.utils.WfAuthUtil;
import org.springblade.workflow.utils.WfConditionUtil;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 流程督办服务实现（对应 E9 {@code SuperviseManagerBiz} + {@code DoSuperviseCmd}）。
 *
 * <h3>与 E9 的对应</h3>
 * <table>
 *   <tr><th>E9</th><th>本实现</th></tr>
 *   <tr><td>{@code workflow_urgerdetail}（配置表）</td><td>{@link WfSuperviseConfig} / {@code wf_supervise_config}</td></tr>
 *   <tr><td>{@code WORKFLOW_SUPERVISEOPERATOR}（运行表）</td><td>{@link WfSuperviseOperator} / {@code wf_supervise_operator}</td></tr>
 *   <tr><td>{@code SuperviseManagerBiz#setSupervise}（每次流转重算）</td><td>{@link #refreshSupervisors}</td></tr>
 *   <tr><td>{@code DoSuperviseCmd}（代替推进）</td><td>{@link #doSupervise}</td></tr>
 * </table>
 *
 * <p><b>督办人计算口径</b>：督办者类型与节点操作者同源（E9 的督办类型下拉就是复用
 * 「节点操作者设置」那套 {@code OperatorItemType}），因此直接复用
 * {@link WfOperatorResolver} 的类型解析，避免第二套解析逻辑。</p>
 *
 * <p><b>与公文督办的区分</b>：流程督办完全由路径配置自动生成，<b>不能</b>人工为某条实例
 * 手工发起，也<b>没有</b>办理期限（E9 时限属独立的节点超时设置）；
 * 公文督办（{@code wf_odoc_supervise}）则允许人工发起并带期限，两者互不干扰。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WfSuperviseServiceImpl implements IWfSuperviseService {

	private final WfSuperviseConfigMapper configMapper;
	private final WfSuperviseOperatorMapper operatorMapper;
	private final WfWorkflowAttentionMapper attentionMapper;
	private final WfInstanceMapper instanceMapper;
	private final WfTaskMapper taskMapper;
	private final WfProcessNodeMapper nodeMapper;
	private final WfProcessDefinitionMapper definitionMapper;
	private final WfFormSnapshotMapper formSnapshotMapper;
	private final WfOperatorResolver operatorResolver;
	/**
	 * 任务服务（督办=代替推进时以督办人身份提交）。
	 *
	 * <p><b>用 Provider 延迟取用以打破循环依赖</b>：{@code WfTaskServiceImpl} 在提交后置段回调
	 * {@code IWfSuperviseService#refreshSupervisors}，而本服务又要回调任务服务执行督办推进，
	 * 两者互相依赖构成 Bean 循环。此处不直接注入任务服务，而是注入
	 * {@link ObjectProvider}，在真正调用时（督办动作发生）才解析目标 Bean，
	 * 避免 Spring 启动期因循环引用直接失败（Spring Boot 2.6+ 默认禁止循环引用）。</p>
	 */
	private final ObjectProvider<IWfTaskService> taskServiceProvider;
	private final INoticeClient noticeClient;
	/** 用户中心：反查人员姓名（失败降级为空，不影响主流程） */
	private final IUserClient userClient;
	/**
	 * 任务读源（act 引擎表）。
	 *
	 * <p><b>为什么不能只查 {@code wf_task}</b>：本项目任务读源已切 ACT（去 wf_ 表退役），
	 * {@code wf_task} 影子表在 dev 已清空，早期「从 wf_task 取当前待办」的实现会恒返回空，
	 * 导致督办代替推进报「当前没有可督办的待办任务」。故改为优先读 ACT_RU_TASK，
	 * 仅当引擎读源关闭（task-read-source=wf）时才回退 {@code wf_task}。</p>
	 */
	private final WfTaskActReader taskActReader;

	// ------------------------------------------------------------------ 配置态

	@Override
	public List<WfSuperviseConfig> listConfig(Long defId) {
		if (defId == null) {
			return List.of();
		}
		return configMapper.selectList(Wrappers.<WfSuperviseConfig>lambdaQuery()
			.eq(WfSuperviseConfig::getDefId, defId)
			.eq(WfSuperviseConfig::getIsDeleted, 0)
			.orderByAsc(WfSuperviseConfig::getSortNo));
	}

	@Override
	public List<SuperviseConfigVO> listConfigVO(Long defId) {
		List<WfSuperviseConfig> list = listConfig(defId);
		if (list.isEmpty()) {
			return List.of();
		}
		Map<Long, String> userNames = userNames(configUserIds(list));
		return list.stream().map(c -> toConfigVO(c, userNames)).collect(Collectors.toList());
	}

	@Override
	@Transactional(rollbackFor = Exception.class)
	public List<SuperviseConfigVO> saveConfig(Long defId, List<WfSuperviseConfig> configs) {
		if (defId == null) {
			throw new ServiceException("流程定义ID不能为空");
		}
		// 整表覆盖：先逻辑删旧行，再写入新行（与 E9 doSaveSuperviseInfo 的「按 workflowid 全量替换」一致）
		configMapper.update(null, Wrappers.<WfSuperviseConfig>lambdaUpdate()
			.eq(WfSuperviseConfig::getDefId, defId)
			.eq(WfSuperviseConfig::getIsDeleted, 0)
			.set(WfSuperviseConfig::getIsDeleted, 1));
		int sort = 0;
		if (configs != null) {
			for (WfSuperviseConfig c : configs) {
				if (c == null || c.getOpType() == null) {
					continue;
				}
				c.setId(null);
				c.setDefId(defId);
				c.setSortNo(sort++);
				if (c.getEnabled() == null) {
					c.setEnabled(1);
				}
				if (c.getBhxj() == null) {
					c.setBhxj(0);
				}
				// ⚠️ 本项目 BaseEntity 的 createTime/updateTime 自动填充不可靠
				// （与 WfMatrixServiceImpl / WfSubflowServiceImpl 同样需显式赋值），
				// 否则列表「创建时间」列会显示空。
				Date now = new Date();
				c.setCreateTime(now);
				c.setUpdateTime(now);
				configMapper.insert(c);
			}
		}
		return listConfigVO(defId);
	}

	@Override
	@Transactional(rollbackFor = Exception.class)
	public boolean deleteConfig(Long defId, Long id) {
		if (defId == null || id == null) {
			return false;
		}
		return configMapper.update(null, Wrappers.<WfSuperviseConfig>lambdaUpdate()
			.eq(WfSuperviseConfig::getId, id)
			.eq(WfSuperviseConfig::getDefId, defId)
			.set(WfSuperviseConfig::getIsDeleted, 1)) > 0;
	}

	// ------------------------------------------------------------------ 运行态

	@Override
	@Transactional(rollbackFor = Exception.class)
	public void refreshSupervisors(Long instId, String currentNode) {
		if (instId == null) {
			return;
		}
		try {
			WfInstance inst = instanceMapper.selectById(instId);
			if (inst == null || inst.getDefId() == null) {
				return;
			}
			// 测试态实例不产生督办记录，避免污染正式数据
			if (inst.getIsTest() != null && inst.getIsTest() == 1) {
				return;
			}
			List<WfSuperviseConfig> configs = listConfig(inst.getDefId()).stream()
				.filter(c -> c.getEnabled() == null || c.getEnabled() == 1)
				.collect(Collectors.toList());
			// 无督办配置：清理本实例的历史督办记录（E9 同样是 delete + insert 全量重算）
			if (configs.isEmpty()) {
				operatorMapper.delete(Wrappers.<WfSuperviseOperator>lambdaQuery()
					.eq(WfSuperviseOperator::getInstanceId, instId));
				return;
			}

			Set<Long> supervisors = resolveSupervisors(configs, inst, currentNode);
			// 已有记录：保留「已督办」标记（E9 重算时同样从 requestlog 回捞 logtype）
			List<WfSuperviseOperator> exists = operatorMapper.selectList(Wrappers.<WfSuperviseOperator>lambdaQuery()
				.eq(WfSuperviseOperator::getInstanceId, instId));
			Map<Long, WfSuperviseOperator> existsByUser = exists.stream()
				.collect(Collectors.toMap(WfSuperviseOperator::getSupervisorId, Function.identity(), (a, b) -> a));

			// 移除已失效的督办人（配置变更或条件不再满足）
			for (WfSuperviseOperator old : exists) {
				if (old.getSupervisorId() == null || !supervisors.contains(old.getSupervisorId())) {
					operatorMapper.deleteById(old.getId());
				}
			}
			// 写入/更新督办人
			LocalDateTime now = LocalDateTime.now();
			for (Long uid : supervisors) {
				if (uid == null || uid <= 0) {
					continue;
				}
				WfSuperviseOperator row = existsByUser.get(uid);
				if (row == null) {
					row = new WfSuperviseOperator();
					row.setInstanceId(instId);
					row.setDefId(inst.getDefId());
					row.setSupervisorId(uid);
					row.setSupervisorType(0);
					row.setStarterId(inst.getStarter());
					row.setNodeKey(currentNode);
					row.setReceiveDate(now);
					row.setReceiveTime(now);
					row.setIsTest(0);
					// ⚠️ BaseEntity 的 createTime/updateTime 自动填充不可靠（需显式赋值），
					// 否则督办列表「创建时间」列为空。
					Date ts = new Date();
					row.setCreateTime(ts);
					row.setUpdateTime(ts);
					operatorMapper.insert(row);
				} else {
					// 已督办过的记录不回退标记，仅刷新归属信息
					row.setDefId(inst.getDefId());
					row.setStarterId(inst.getStarter());
					row.setNodeKey(currentNode);
					row.setUpdateTime(new Date());
					operatorMapper.updateById(row);
				}
			}
			log.info("[blade-workflow] 督办人重算完成. instId={}, node={}, supervisors={}", instId, currentNode, supervisors.size());
		} catch (Exception e) {
			// 降级：督办计算失败绝不阻塞流程流转主链路
			log.warn("[blade-workflow] 督办人重算失败（忽略，不影响流转）. instId={}, {}: {}",
				instId, e.getClass().getSimpleName(), e.getMessage());
		}
	}

	/**
	 * 按督办者配置算出督办人集合。
	 *
	 * <p>逐行处理：先判生效条件（不满足则整行跳过，对应 E9 的「督办条件」），再按类型解析对象。</p>
	 */
	private Set<Long> resolveSupervisors(List<WfSuperviseConfig> configs, WfInstance inst, String currentNode) {
		Set<Long> result = new LinkedHashSet<>();
		Map<String, Object> formData = loadFormData(inst.getId());
		for (WfSuperviseConfig c : configs) {
			if (!matchCondition(c.getConditionJson(), formData)) {
				continue;
			}
			List<Long> ids = resolveOne(c, inst, currentNode, formData);
			result.addAll(ids);
		}
		return result;
	}

	/** 单条督办者配置 → 人员ID集合（复用 WfOperatorResolver 的类型解析） */
	private List<Long> resolveOne(WfSuperviseConfig c, WfInstance inst, String currentNode, Map<String, Object> formData) {
		Integer opType = c.getOpType();
		if (opType == null) {
			return List.of();
		}
		// 构造一条临时操作者配置，复用解析器：
		// 「所有人/创建人本人/创建人上级/本部门」等无对象类型由解析器内部处理（objId 可为空）；
		// 需对象的类型（人员/部门/角色/岗位/字段类/矩阵）取配置里的 objId。
		org.springblade.workflow.entity.WfNodeOperator op = new org.springblade.workflow.entity.WfNodeOperator();
		op.setOpType(opType);
		op.setObjId(c.getObjId());
		op.setBhxj(c.getBhxj());
		op.setLevelMin(c.getLevelMin());
		op.setLevelMax(c.getLevelMax());
		op.setMatrixJson(c.getMatrixJson());
		// 「本部门(19)」语义取「到达当前节点的办理人所在部门」，此处以发起人为基准
		return operatorResolver.resolveOperators(List.of(op), formData, inst.getStarter(), inst.getStarter());
	}

	/** 生效条件求值：conditionJson 形如 {name, logic, rules:[{field,op,value}]}；空视为成立 */
	private boolean matchCondition(String conditionJson, Map<String, Object> formData) {
		if (conditionJson == null || conditionJson.isBlank()) {
			return true;
		}
		try {
			Map<String, Object> meta = JsonUtil.parse(conditionJson, Map.class);
			if (meta == null) {
				return true;
			}
			List<Map<String, Object>> rules = castRules(meta.get("rules"));
			if (rules.isEmpty()) {
				// 旧结构：{expr} 表达式
				Object expr = meta.get("expr");
				return expr == null || WfConditionUtil.eval(String.valueOf(expr), formData);
			}
			boolean or = "OR".equalsIgnoreCase(String.valueOf(meta.get("logic")));
			boolean any = false;
			boolean all = true;
			for (Map<String, Object> rule : rules) {
				Object field = rule.get("field");
				Object op = rule.get("op");
				Object value = rule.get("value");
				if (field == null || op == null || value == null) {
					continue;
				}
				boolean hit = WfConditionUtil.eval(
					"${" + field + " " + op + " '" + value + "'}", formData);
				any = any || hit;
				all = all && hit;
			}
			return or ? any : all;
		} catch (Exception e) {
			log.warn("[blade-workflow] 督办条件解析失败，按「不满足」处理. conditionJson={}, {}",
				conditionJson, e.getMessage());
			return false;
		}
	}

	@SuppressWarnings("unchecked")
	private List<Map<String, Object>> castRules(Object rules) {
		if (rules instanceof List) {
			List<Map<String, Object>> out = new ArrayList<>();
			for (Object r : (List<Object>) rules) {
				if (r instanceof Map) {
					out.add((Map<String, Object>) r);
				}
			}
			return out;
		}
		return List.of();
	}

	// ------------------------------------------------------------------ 督办中心

	@Override
	public IPage<SuperviseVO> page(Integer superviseType, String title, int current, int size) {
		Long me = SecureUtil.getUserId();
		// superviseType 口径（对齐 E9 督办中心页签 GetTreeCmd）：
		//   0 全部（我作为督办人的全部记录）
		//   1 未督办（log_type != 's'）
		//   2 已督办（log_type = 's'）
		//   3 我的关注（E9 tabid=3：仍以「我作为督办人」为基础，再按 workflow_attention 过滤）
		int tab = superviseType == null ? 0 : superviseType;
		Set<Long> myAttentionIds = (tab == 3) ? listMyAttentionIds() : Collections.emptySet();
		if (tab == 3 && myAttentionIds.isEmpty()) {
			// 没有任何关注 → 直接返回空页，避免 in(空集) 的 SQL 方言问题
			return new Page<>(current < 1 ? 1 : current, size < 1 ? 10 : size, 0);
		}
		LambdaQueryWrapper<WfSuperviseOperator> qw = Wrappers.<WfSuperviseOperator>lambdaQuery()
			.eq(WfSuperviseOperator::getIsTest, 0)
			.eq(WfSuperviseOperator::getSupervisorId, me);
		if (tab == 3) {
			qw.in(WfSuperviseOperator::getInstanceId, myAttentionIds);
		} else if (tab == 1) {
			qw.and(w -> w.isNull(WfSuperviseOperator::getLogType)
				.or().ne(WfSuperviseOperator::getLogType, WfSuperviseOperator.LOG_TYPE_SUPERVISED));
		} else if (tab == 2) {
			qw.eq(WfSuperviseOperator::getLogType, WfSuperviseOperator.LOG_TYPE_SUPERVISED);
		}
		qw.orderByDesc(WfSuperviseOperator::getCreateTime);
		Page<WfSuperviseOperator> page = operatorMapper.selectPage(
			new Page<>(current < 1 ? 1 : current, size < 1 ? 10 : size), qw);
		List<WfSuperviseOperator> records = page.getRecords();
		if (records.isEmpty()) {
			return new Page<>(page.getCurrent(), page.getSize(), page.getTotal());
		}

		List<Long> instIds = records.stream()
			.map(WfSuperviseOperator::getInstanceId).filter(Objects::nonNull).distinct().collect(Collectors.toList());
		Map<Long, WfInstance> instMap = instIds.isEmpty() ? Collections.emptyMap()
			: instanceMapper.selectList(Wrappers.<WfInstance>lambdaQuery().in(WfInstance::getId, instIds))
				.stream().collect(Collectors.toMap(WfInstance::getId, Function.identity(), (a, b) -> a));
		Set<Long> defIds = instMap.values().stream()
			.map(WfInstance::getDefId).filter(Objects::nonNull).collect(Collectors.toSet());
		Map<Long, String> defNames = defNames(defIds);
		Set<Long> allUserIds = new LinkedHashSet<>();
		records.forEach(r -> {
			if (r.getSupervisorId() != null) {
				allUserIds.add(r.getSupervisorId());
			}
			if (r.getStarterId() != null) {
				allUserIds.add(r.getStarterId());
			}
		});
		Map<Long, String> userNames = userNames(allUserIds);
		// 「我的关注」星标：非第4页签也要回显，故统一查一次
		Set<Long> attentionIds = (tab == 3) ? myAttentionIds : listMyAttentionIds();
		// 「未操作者」：当前节点尚未办理的人（E9 getUnoperatorNew 同语义）
		Map<Long, String> unoperatorNamesMap = new LinkedHashMap<>();
		if (taskActReader.actRead()) {
			for (Long instId : instIds) {
				List<WfTask> actTasks = taskActReader.activeTasksFromAct(instId, null, null, false);
				if (actTasks.isEmpty()) {
					continue;
				}
				Set<Long> uids = actTasks.stream().map(WfTask::getAssignee)
					.filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
				if (!uids.isEmpty()) {
					Map<Long, String> names = userNames(uids);
					String joined = uids.stream().map(u -> names.getOrDefault(u, String.valueOf(u)))
						.collect(Collectors.joining("，"));
					unoperatorNamesMap.put(instId, joined);
				}
			}
		}

		List<SuperviseVO> rows = new ArrayList<>(records.size());
		for (WfSuperviseOperator s : records) {
			WfInstance inst = instMap.get(s.getInstanceId());
			if (title != null && !title.isBlank()) {
				String t = inst == null ? null : inst.getTitle();
				if (t == null || !t.contains(title)) {
					continue;
				}
			}
			rows.add(toSuperviseVO(s, inst, defNames, userNames, attentionIds, unoperatorNamesMap));
		}
		Page<SuperviseVO> voPage = new Page<>(page.getCurrent(), page.getSize(), page.getTotal());
		voPage.setRecords(rows);
		return voPage;
	}

	@Override
	@Transactional(rollbackFor = Exception.class)
	public boolean toggleAttention(Long instId) {
		Long me = SecureUtil.getUserId();
		if (instId == null || me == null) {
			throw new ServiceException("参数不完整，无法关注");
		}
		WfWorkflowAttention exists = attentionMapper.selectOne(
			Wrappers.<WfWorkflowAttention>lambdaQuery()
				.eq(WfWorkflowAttention::getInstId, instId)
				.eq(WfWorkflowAttention::getUserId, me)
				.last("LIMIT 1"));
		if (exists != null) {
			// 物理删除：唯一键 (inst_id,user_id) 不含 is_deleted，取关后可再次关注
			attentionMapper.deleteById(exists.getId());
			return false;
		}
		WfWorkflowAttention row = new WfWorkflowAttention();
		row.setId(IdWorker.getId());
		row.setInstId(instId);
		row.setUserId(me);
		row.setUserType(0);
		LocalDateTime now = LocalDateTime.now();
		row.setOperateDate(now);
		row.setOperateTime(now);
		row.setCreateTime(new Date());
		row.setUpdateTime(new Date());
		attentionMapper.insert(row);
		return true;
	}

	@Override
	public Set<Long> listMyAttentionIds() {
		Long me = SecureUtil.getUserId();
		if (me == null) {
			return Collections.emptySet();
		}
		List<WfWorkflowAttention> rows = attentionMapper.selectList(
			Wrappers.<WfWorkflowAttention>lambdaQuery()
				.eq(WfWorkflowAttention::getUserId, me)
				.select(WfWorkflowAttention::getInstId));
		return rows.stream().map(WfWorkflowAttention::getInstId)
			.filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
	}

	@Override
	public Long countMine() {
		Long me = SecureUtil.getUserId();
		return operatorMapper.selectCount(Wrappers.<WfSuperviseOperator>lambdaQuery()
			.eq(WfSuperviseOperator::getSupervisorId, me)
			.eq(WfSuperviseOperator::getIsTest, 0)
			.and(w -> w.isNull(WfSuperviseOperator::getLogType)
				.or().ne(WfSuperviseOperator::getLogType, WfSuperviseOperator.LOG_TYPE_SUPERVISED)));
	}

	@Override
	@Transactional(rollbackFor = Exception.class)
	public boolean doSupervise(Long superviseId, String opinion) {
		WfSuperviseOperator s = operatorMapper.selectById(superviseId);
		if (s == null) {
			throw new ServiceException("督办记录不存在");
		}
		// 记录级鉴权：仅本单督办人（或流程管理员）可执行督办
		Long me = SecureUtil.getUserId();
		if (!WfAuthUtil.isSelfOrAdmin(s.getSupervisorId())) {
			throw new ServiceException("无权督办：只有本单督办人或流程管理员可以督办");
		}
		if (WfSuperviseOperator.LOG_TYPE_SUPERVISED.equals(s.getLogType())) {
			throw new ServiceException("该单已督办，无需重复操作");
		}
		WfInstance inst = instanceMapper.selectById(s.getInstanceId());
		if (inst == null) {
			throw new ServiceException("流程实例不存在");
		}
		if (inst.getIsTest() != null && inst.getIsTest() == 1) {
			throw new ServiceException("测试流程不支持督办操作");
		}
		// 找到当前待办任务，以督办人身份推进（相当于代替当前处理人提交）
		WfTask task = currentTodoTask(inst.getId());
		if (task == null) {
			throw new ServiceException("当前没有可督办的待办任务（流程可能已办结或归档）");
		}
		// autoApprove 走 system=true 分支：跳过「操作菜单校验」与「二次认证」，
		// 但仍保留节点必填/字段校验；operator 传督办人 → 留痕记录为督办人操作。
		IWfTaskService taskService = taskServiceProvider.getIfAvailable();
		if (taskService == null) {
			throw new ServiceException("任务服务不可用，无法执行督办推进");
		}
		taskService.autoApprove(task.getId(),
			opinion == null || opinion.isBlank() ? "督办推进" : opinion, me);
		// 回写已督办标记（对应 E9：UPDATE WORKFLOW_SUPERVISEOPERATOR SET LOGTYPE='s'）
		WfSuperviseOperator patch = new WfSuperviseOperator();
		patch.setId(superviseId);
		patch.setLogType(WfSuperviseOperator.LOG_TYPE_SUPERVISED);
		patch.setLastRemindTime(LocalDateTime.now());
		operatorMapper.updateById(patch);
		return true;
	}

	@Override
	@Transactional(rollbackFor = Exception.class)
	public boolean remind(Long superviseId, String opinion) {
		WfSuperviseOperator s = operatorMapper.selectById(superviseId);
		if (s == null) {
			throw new ServiceException("督办记录不存在");
		}
		Long me = SecureUtil.getUserId();
		if (!WfAuthUtil.isSelfOrAdmin(s.getSupervisorId())) {
			throw new ServiceException("无权提醒：只有本单督办人或流程管理员可以提醒");
		}
		// 落最近提醒时间
		WfSuperviseOperator patch = new WfSuperviseOperator();
		patch.setId(superviseId);
		patch.setLastRemindTime(LocalDateTime.now());
		operatorMapper.updateById(patch);
		// 推送消息中心给被督办人（流程发起人）
		if (s.getStarterId() != null) {
			WfInstance inst = instanceMapper.selectById(s.getInstanceId());
			String title = inst == null ? "未命名流程" : inst.getTitle();
			try {
				noticeClient.sendToUsers(buildNotice(s.getStarterId(), title, opinion));
			} catch (Exception e) {
				log.warn("[blade-workflow] 督办提醒推送消息中心失败（忽略）. superviseId={}, {}", superviseId, e.getMessage());
			}
		}
		return true;
	}

	// ------------------------------------------------------------------ 私有

	/**
	 * 当前实例的待办任务（取第一个未办理的）。
	 *
	 * <p><b>双读源</b>：引擎读源（act）开启时读 {@code ACT_RU_TASK}；关闭时才回退
	 * {@code wf_task} 影子表。返回的 {@link WfTask#getId()} 是<b>业务待办 ID</b>
	 * （{@code BIZ_TASK_ID_}），与 {@code /task/{id}/approve} 的入参契约一致。</p>
	 */
	private WfTask currentTodoTask(Long instId) {
		if (instId == null) {
			return null;
		}
		if (taskActReader.actRead()) {
			List<WfTask> actTasks = taskActReader.activeTasksFromAct(instId, null, null, null);
			if (!actTasks.isEmpty()) {
				return actTasks.get(0);
			}
			// ACT 无活跃待办：可能已办结/归档，也可能是引擎读源与影子表不一致 → 回退影子表兜底
		}
		return taskMapper.selectOne(Wrappers.<WfTask>lambdaQuery()
			.eq(WfTask::getInstId, instId)
			.eq(WfTask::getStatus, WfTask.STATUS_TODO)
			.orderByAsc(WfTask::getId)
			.last("LIMIT 1"));
	}

	/** 消息中心通知 DTO（与超时提醒同构） */
	private NoticeSendDTO buildNotice(Long userId, String title, String opinion) {
		NoticeSendDTO dto = new NoticeSendDTO();
		dto.setUserIds(List.of(userId));
		dto.setContentType(4);
		dto.setContent(String.format("流程《%s》被督办，请尽快处理。%s",
			title, opinion == null || opinion.isBlank() ? "" : ("督办意见：" + opinion)));
		dto.setBizRefType("WF_SUPERVISE");
		dto.setBizRefId(String.valueOf(userId));
		return dto;
	}

	/** 取实例最新表单数据（供字段类督办者与条件求值） */
	private Map<String, Object> loadFormData(Long instId) {
		if (instId == null) {
			return Collections.emptyMap();
		}
		try {
			List<WfFormSnapshot> snaps = formSnapshotMapper.selectList(
				Wrappers.<WfFormSnapshot>lambdaQuery()
					.eq(WfFormSnapshot::getInstId, instId)
					.orderByDesc(WfFormSnapshot::getId)
					.last("LIMIT 1"));
			if (snaps.isEmpty() || snaps.get(0).getDataJson() == null || snaps.get(0).getDataJson().isBlank()) {
				return Collections.emptyMap();
			}
			Map<String, Object> data = JsonUtil.parse(snaps.get(0).getDataJson(), Map.class);
			return data == null ? Collections.emptyMap() : data;
		} catch (Exception e) {
			log.warn("[blade-workflow] 督办：取表单数据失败（降级为空）. instId={}, {}", instId, e.getMessage());
			return Collections.emptyMap();
		}
	}

	/** 督办者配置行 → 需要反查名称的用户ID集合 */
	private Set<Long> configUserIds(Collection<WfSuperviseConfig> configs) {
		Set<Long> ids = new LinkedHashSet<>();
		configs.forEach(c -> {
			if (c.getObjId() == null || c.getOpType() == null) {
				return;
			}
			boolean byId = c.getOpType() == WfOperatorResolver.OP_USER
				|| c.getOpType() == WfOperatorResolver.OP_DEPT
				|| c.getOpType() == WfOperatorResolver.OP_ROLE
				|| c.getOpType() == WfOperatorResolver.OP_POST;
			if (!byId) {
				return;
			}
			for (String part : c.getObjId().split("[,，;；\\s]+")) {
				try {
					long v = Long.parseLong(part.trim());
					if (v > 0) {
						ids.add(v);
					}
				} catch (NumberFormatException ignore) {
					// 非数字（如字段名）跳过
				}
			}
		});
		return ids;
	}

	/** 用户ID集合 → 姓名（走用户中心 names 接口，失败降级为空） */
	private Map<Long, String> userNames(Collection<Long> ids) {
		if (ids == null || ids.isEmpty()) {
			return Collections.emptyMap();
		}
		try {
			String idStr = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
			R<List<UserVO>> r = userClient.names(idStr);
			if (r == null || !r.isSuccess() || r.getData() == null) {
				return Collections.emptyMap();
			}
			Map<Long, String> out = new LinkedHashMap<>();
			for (UserVO vo : r.getData()) {
				if (vo == null || vo.getId() == null) {
					continue;
				}
				String name = vo.getName() != null && !vo.getName().isBlank() ? vo.getName() : vo.getAccount();
				out.put(vo.getId(), name);
			}
			return out;
		} catch (Exception e) {
			log.warn("[blade-workflow] 督办：查用户姓名失败（降级为空）. {}", e.getMessage());
			return Collections.emptyMap();
		}
	}

	/** 流程定义ID集合 → 流程名称（对应 E9「所属路径」列；失败降级为空） */
	private Map<Long, String> defNames(Collection<Long> defIds) {
		if (defIds == null || defIds.isEmpty()) {
			return Collections.emptyMap();
		}
		try {
			List<WfProcessDefinition> defs = definitionMapper.selectList(
				Wrappers.<WfProcessDefinition>lambdaQuery()
					.select(WfProcessDefinition::getId, WfProcessDefinition::getName)
					.in(WfProcessDefinition::getId, defIds));
			Map<Long, String> out = new LinkedHashMap<>();
			for (WfProcessDefinition d : defs) {
				if (d != null && d.getId() != null) {
					out.put(d.getId(), d.getName());
				}
			}
			return out;
		} catch (Exception e) {
			log.warn("[blade-workflow] 督办：查流程名称失败（降级为空）. {}", e.getMessage());
			return Collections.emptyMap();
		}
	}

	private SuperviseConfigVO toConfigVO(WfSuperviseConfig c, Map<Long, String> userNames) {
		SuperviseConfigVO vo = new SuperviseConfigVO();
		vo.setId(c.getId());
		vo.setDefId(c.getDefId());
		vo.setOpType(c.getOpType());
		vo.setOpTypeName(OP_TYPE_NAMES.getOrDefault(c.getOpType(), "类型" + c.getOpType()));
		vo.setObjId(c.getObjId());
		vo.setObjName(resolveObjName(c, userNames));
		vo.setBhxj(c.getBhxj());
		vo.setBhxjName(BHXJ_NAMES.getOrDefault(c.getBhxj(), "本部"));
		vo.setLevelMin(c.getLevelMin());
		vo.setLevelMax(c.getLevelMax());
		vo.setConditionJson(c.getConditionJson());
		vo.setConditionCn(describeCondition(c.getConditionJson()));
		vo.setMatrixJson(c.getMatrixJson());
		vo.setIsForceRecall(c.getIsForceRecall());
		vo.setEnabled(c.getEnabled());
		vo.setSortNo(c.getSortNo());
		vo.setRemark(c.getRemark());
		return vo;
	}

	/** 督办者对象名称：人员类按 id 反查姓名，其余展示原始串 */
	private String resolveObjName(WfSuperviseConfig c, Map<Long, String> userNames) {
		if (c.getObjId() == null || c.getObjId().isBlank()) {
			return "";
		}
		Integer opType = c.getOpType();
		boolean nameById = opType != null
			&& (opType == WfOperatorResolver.OP_USER
			|| opType == WfOperatorResolver.OP_DEPT
			|| opType == WfOperatorResolver.OP_ROLE
			|| opType == WfOperatorResolver.OP_POST);
		if (!nameById) {
			return c.getObjId();
		}
		List<String> names = new ArrayList<>();
		for (String part : c.getObjId().split("[,，;；\\s]+")) {
			String p = part.trim();
			if (p.isEmpty()) {
				continue;
			}
			try {
				long v = Long.parseLong(p);
				String n = userNames.get(v);
				names.add(n == null ? p : n);
			} catch (NumberFormatException e) {
				names.add(p);
			}
		}
		return String.join("，", names);
	}

	/** 条件中文描述（尽力而为，解析失败返回空） */
	private String describeCondition(String conditionJson) {
		if (conditionJson == null || conditionJson.isBlank()) {
			return "";
		}
		try {
			Map<String, Object> meta = JsonUtil.parse(conditionJson, Map.class);
			if (meta == null) {
				return "";
			}
			List<Map<String, Object>> rules = castRules(meta.get("rules"));
			if (rules.isEmpty()) {
				Object expr = meta.get("expr");
				return expr == null ? "" : String.valueOf(expr);
			}
			boolean or = "OR".equalsIgnoreCase(String.valueOf(meta.get("logic")));
			List<String> descs = new ArrayList<>();
			for (Map<String, Object> rule : rules) {
				Object f = rule.get("field");
				Object op = rule.get("op");
				Object v = rule.get("value");
				if (f == null || op == null || v == null) {
					continue;
				}
				descs.add(f + " " + OP_CN.getOrDefault(String.valueOf(op), String.valueOf(op)) + " " + v);
			}
			if (descs.isEmpty()) {
				return "";
			}
			return "当 " + String.join(or ? " 或 " : " 且 ", descs);
		} catch (Exception e) {
			return "";
		}
	}

	private SuperviseVO toSuperviseVO(WfSuperviseOperator s, WfInstance inst,
									  Map<Long, String> defNames, Map<Long, String> userNames,
									  Set<Long> attentionIds, Map<Long, String> unoperatorNamesMap) {
		SuperviseVO vo = new SuperviseVO();
		vo.setId(s.getId());
		vo.setInstanceId(s.getInstanceId());
		vo.setDefId(s.getDefId());
		vo.setTitle(inst == null ? null : inst.getTitle());
		vo.setDefName(inst == null || inst.getDefId() == null ? null : defNames.get(inst.getDefId()));
		vo.setCurrentNode(inst == null ? null : inst.getCurrentNodeKey());
		vo.setCurrentNodeName(nodeName(inst == null ? null : inst.getDefId(), inst == null ? null : inst.getCurrentNodeKey()));
		vo.setSupervisorId(s.getSupervisorId());
		vo.setSupervisorName(s.getSupervisorId() == null ? null : userNames.get(s.getSupervisorId()));
		vo.setUnoperatorNames(unoperatorNamesMap.get(s.getInstanceId()));
		vo.setAttended(s.getInstanceId() != null && attentionIds.contains(s.getInstanceId()));
		vo.setStarterId(s.getStarterId());
		vo.setStarterName(s.getStarterId() == null ? null : userNames.get(s.getStarterId()));
		vo.setCreateTime(s.getCreateTime());
		vo.setLastRemindTime(s.getLastRemindTime());
		vo.setLogType(s.getLogType());
		vo.setSupervised(WfSuperviseOperator.LOG_TYPE_SUPERVISED.equals(s.getLogType()));
		vo.setRemark(s.getRemark());
		return vo;
	}

	/** 节点名（BPMN 读源下 wf_process_node 可能缺，按 nodeKey 兜底） */
	private String nodeName(Long defId, String nodeKey) {
		if (defId == null || nodeKey == null || nodeKey.isBlank()) {
			return nodeKey;
		}
		try {
			WfProcessNode node = nodeMapper.selectOne(Wrappers.<WfProcessNode>lambdaQuery()
				.eq(WfProcessNode::getDefId, defId)
				.eq(WfProcessNode::getNodeKey, nodeKey)
				.last("LIMIT 1"));
			if (node != null && node.getNodeName() != null && !node.getNodeName().isBlank()) {
				return node.getNodeName();
			}
		} catch (Exception ignore) {
			// 读不到就用 key
		}
		return nodeKey;
	}

	/** 督办者类型名（与设计器类型下拉对齐） */
	private static final Map<Integer, String> OP_TYPE_NAMES = buildOpTypeNames();

	private static Map<Integer, String> buildOpTypeNames() {
		Map<Integer, String> m = new LinkedHashMap<>();
		m.put(3, "指定人");
		m.put(1, "指定部门");
		m.put(2, "指定角色");
		m.put(58, "指定岗位");
		m.put(4, "所有人");
		m.put(17, "流程创建人");
		m.put(18, "创建人上级");
		m.put(19, "本部门");
		m.put(40, "本人");
		m.put(41, "上级");
		m.put(5, "字段-人员");
		m.put(6, "字段-人员上级");
		m.put(42, "字段-部门");
		m.put(43, "字段-角色");
		m.put(99, "组织矩阵");
		return Collections.unmodifiableMap(m);
	}

	/** 范围名 */
	private static final Map<Integer, String> BHXJ_NAMES = Map.of(
		0, "本部", 1, "含下级", 2, "含上级", 3, "逐级向上"
	);

	/** 运算符中文名 */
	private static final Map<String, String> OP_CN = buildOpCn();

	private static Map<String, String> buildOpCn() {
		Map<String, String> m = new LinkedHashMap<>();
		m.put("eq", "等于");
		m.put("ne", "不等于");
		m.put("gt", "大于");
		m.put("lt", "小于");
		m.put("in", "属于");
		m.put("contains", "包含");
		m.put(">", "大于");
		m.put("<", "小于");
		m.put(">=", "大于等于");
		m.put("<=", "小于等于");
		m.put("==", "等于");
		m.put("!=", "不等于");
		return Collections.unmodifiableMap(m);
	}

}
