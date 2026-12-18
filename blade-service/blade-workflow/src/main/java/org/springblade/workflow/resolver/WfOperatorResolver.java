package org.springblade.workflow.resolver;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.tool.api.R;
import org.springblade.core.tool.jackson.JsonUtil;
import org.springblade.core.tool.utils.StringUtil;
import org.springblade.system.user.entity.UserInfo;
import org.springblade.system.user.feign.IUserClient;
import org.springblade.system.feign.IDeptClient;
import org.springblade.workflow.entity.WfFormSnapshot;
import org.springblade.workflow.entity.WfNodeOperator;
import org.springblade.workflow.entity.WfProcessNode;
import org.springblade.workflow.mapper.WfFormSnapshotMapper;
import org.springblade.workflow.mapper.WfNodeOperatorMapper;
import org.springblade.workflow.mapper.WfProcessNodeMapper;
import org.springblade.workflow.matrix.service.IWfMatrixService;
import org.springblade.workflow.matrix.entity.WfMatrixField;
import org.springblade.workflow.matrix.vo.MatrixMatchVO;
import org.springblade.workflow.util.BpmnExtensionUtil;
import org.springblade.workflow.config.WfRetirementProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Collections;
import java.util.HashMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 节点操作者解析器：把 {@code wf_node_operator} 的配置解析成**具体的办理人用户ID集合**。
 *
 * <h3>支持矩阵</h3>
 * <table>
 *   <tr><th>opType</th><th>含义</th><th>解析方式</th></tr>
 *   <tr><td>3</td><td>人员</td><td>objId 即用户ID（支持逗号分隔多值 → 多个办理人）</td></tr>
 *   <tr><td>17 / 40</td><td>创建人本人 / 本人</td><td>取实例发起人</td></tr>
 *   <tr><td>5</td><td>字段-人员</td><td>取表单数据（wf_form_snapshot.data_json）中名为 objId 的字段值（同样支持多值）</td></tr>
 *   <tr><td>1</td><td>部门</td><td>{@code IUserClient#userIdsByDept}（{@code bhxj=1} 含下级；多值逐个查后合并）</td></tr>
 *   <tr><td>2</td><td>角色</td><td>{@code IUserClient#userIdsByRole}（多值逐个查后合并）</td></tr>
 *   <tr><td>58</td><td>岗位</td><td>{@code IUserClient#userIdsByPost}（多值逐个查后合并）</td></tr>
 *   <tr><td>4</td><td>所有人</td><td>{@code IUserClient#allUserIds}（服务端 LIMIT 兜底）</td></tr>
 *   <tr><td>42 / 43</td><td>字段-部门 / 字段-角色</td><td>取表单字段值后同上</td></tr>
 *   <tr><td>19</td><td>本部门</td><td>{@code IUserClient#userIdsByDeptOfUser}（到达本节点的当前办理人所在部门成员）</td></tr>
 *   <tr><td>18 / 41 / 6</td><td>创建人上级 / 上级 / 字段-人员上级</td><td>{@code IUserClient#leaderId}（manager_id 指向的主管）</td></tr>
 * </table>
 *
 * <p><b>多选说明</b>：前端「人员/部门/角色/岗位」选择器均为多选，落库的 {@code objId} 是
 * <b>逗号分隔的 id 串</b>（与 既有规范 一致）。因此 {@link #parseIds} 负责把 objId 拆成多个 id，
 * 人员类直接展开为多人，部门/角色/岗位类逐个查询后合并去重。</p>
 *
 * <p><b>「上级」类数据源</b>：{@code blade_user.manager_id}（个人主管 / 直线经理，贴近 既有规范 的 ManagerID）。
 * 18 / 41 取发起人（starter）的主管，6 取「字段-人员」对应用户的主管。</p>
 *
 * <p><b>「本部门」语义</b>：取「到达本节点的当前办理人」所在部门的成员。首节点到达人 = 发起人（starter），
 * 后续节点 = 上一节点完成人（由 {@code advance(instId, currentOperator)} 传入）。因此 {@link #resolve} 必须拿到
 * {@code currentOperator} 才能解析 19。</p>
 *
 * <p><b>降级策略（重要）</b>：所有远端查询统一走 {@link #remote}，**失败/超时/返回空一律只打 warn、降级为空集合**；
 * 调用方（{@code WfInstanceServiceImpl#advance}）在解析结果为空时会回退到「引擎 assignee」的原有行为，
 * <b>绝不抛异常阻塞流转主链路</b>。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WfOperatorResolver {

    /** 人员 */
    public static final int OP_USER = 3;
    /** 部门 */
    public static final int OP_DEPT = 1;
    /** 角色 */
    public static final int OP_ROLE = 2;
    /** 岗位 */
    public static final int OP_POST = 58;
    /** 所有人 */
    public static final int OP_ALL = 4;
    /** 指定分部（E9 dbType=30，按 blade_dept.subcompany_id 匹配） */
    public static final int OP_SUBCOMPANY = 30;
    /** 创建人本人 */
    public static final int OP_CREATOR = 17;
    /** 本人 */
    public static final int OP_SELF = 40;
    /** 创建人上级 */
    public static final int OP_CREATOR_LEADER = 18;
    /** 上级 */
    public static final int OP_LEADER = 41;
    /** 字段-人员 */
    public static final int OP_FIELD_USER = 5;
    /** 字段-人员上级 */
    public static final int OP_FIELD_USER_LEADER = 6;
    /** 字段-部门 */
    public static final int OP_FIELD_DEPT = 42;
    /** 字段-角色 */
    public static final int OP_FIELD_ROLE = 43;
    /** 本部门（到达本节点的当前办理人所在部门） */
    public static final int OP_DEPT_SELF = 19;
    /** 矩阵（条件维度匹配 → 取结果维度人员；matrixId 在 objId，配置在 matrixJson） */
    public static final int OP_MATRIX = 99;

    private final WfNodeOperatorMapper operatorMapper;
    private final WfProcessNodeMapper nodeMapper;
    private final WfFormSnapshotMapper snapshotMapper;
    /** 用户中心：把「部门/角色/岗位/所有人/上级/本部门」解析成真实办理人（Feign 失败即降级，不阻塞流转） */
    private final IUserClient userClient;
    /** 组织层级：解析矩阵 -13「创建人分部」条件（部门 → 所属分部；Feign 失败即降级为空） */
    private final IDeptClient deptClient;
    /** 矩阵：按条件维度匹配取人（opType=99） */
    private final IWfMatrixService matrixService;
    /** P3-5：操作者改读 BPMN {@code wf:} 扩展（替代 wf_node_operator）。默认关，运行时回归后开启 */
    private final WfBpmnExtensionReader bpmnReader;

    /**
     * P3-5 开关：把节点操作者解析的数据源从 {@code wf_node_operator} 表切到 BPMN {@code wf:} 扩展。
     * 默认 {@code false}（保持现状，零行为变化）；回归通过后置 {@code true} 即完成「去 wf_node_operator 读」。
     */
    @Value("${blade.workflow.operator-from-bpmn.enabled:false}")
    private boolean operatorFromBpmn;

    @Autowired
    private WfRetirementProperties retirement = new WfRetirementProperties();

    /**
     * 解析某节点的操作者为办理人ID集合（已去重、已剔除 0/null）。
     *
     * @param defId          流程定义ID
     * @param nodeKey        节点Key
     * @param instId         实例ID（用于取发起人 / 表单数据）
     * @param starter        发起人（可为 null，则取实例记录）
     * @param currentOperator 到达本节点的当前办理人（首节点=发起人，后续=上一节点完成人）；解析「本部门(19)」必需
     * @return 办理人ID集合；为空表示「无法解析」，调用方应回退原有行为
     */
    public List<Long> resolve(Long defId, String nodeKey, Long instId, Long starter, Long currentOperator) {
        return resolveWithForm(defId, nodeKey, loadFormData(instId), starter, currentOperator);
    }

    /**
     * 按<b>调用方给定</b>的操作者集合解析办理人（不读 {@code wf_node_operator} 表）。
     *
     * <p>用于「督办者设置」这类<b>流程级</b>配置：督办者类型与节点操作者同源
     * （E9 的督办类型下拉即复用「节点操作者设置」那套 {@code OperatorItemType}），
     * 因此直接复用本解析器，避免第二套类型解析逻辑。</p>
     *
     * @param operators       操作者集合（opType/objId/bhxj/matrixJson 会被读取）
     * @param formData        表单数据（供「字段-人员」类与矩阵条件取值）
     * @param starter         流程发起人（供「创建人」类）
     * @param currentOperator 到达当前节点的办理人（供「本部门(19)」类）
     * @return 人员ID集合（已去重、已剔除无效人员）；为空表示无法解析
     */
    public List<Long> resolveOperators(List<WfNodeOperator> operators,
                                        Map<String, Object> formData,
                                        Long starter, Long currentOperator) {
        if (operators == null || operators.isEmpty()) {
            return List.of();
        }
        if (formData == null) {
            formData = Map.of();
        }
        Set<Long> ids = new LinkedHashSet<>();
        for (WfNodeOperator op : operators) {
            ids.addAll(resolveByType(op, starter, currentOperator, formData));
        }
        return new ArrayList<>(filterActive(ids));
    }

    /**
     * 同 {@link #resolve}，但表单数据由调用方直接传入。
     *
     * <p>供「流程测试」使用：测试走的是<b>配置走查</b>，没有真实实例与表单快照，
     * 模拟表单数据只能由调用方给出（用于「字段-人员」类操作者解析）。</p>
     */
    public List<Long> resolveWithForm(Long defId, String nodeKey, Map<String, Object> formData,
                                      Long starter, Long currentOperator) {
        if (defId == null || nodeKey == null) {
            return List.of();
        }
        if (formData == null) {
            formData = Map.of();
        }
        List<WfNodeOperator> operators = loadOperators(defId, nodeKey);
        if (operators.isEmpty()) {
            return List.of();
        }
        // E9 签字顺序：仅当至少一行配了 signSortValue 时按数值稳定排序（0–999.99）。
        // 无值的行排最后且保持原相对顺序——存量流程无该字段时行为完全不变（零回归）。
        // 排序发生在拍平之前：一条 objId 里多个用户仍共享同一行的排序值，组内顺序由 parseIds 保持。
        operators = sortOperatorsBySignOrder(operators);
        Set<Long> ids = new LinkedHashSet<>();
        for (WfNodeOperator op : operators) {
            ids.addAll(resolveByType(op, starter, currentOperator, formData));
        }
        // 显式剔除「离职/无效」人员（按isEmptyOrAllDimissionPerson）：
        // 解析到的操作者中，逻辑删除 或 人员状态为 解聘(4)/退休(5) 的视为无效并予以剔除。
        // 若某节点解析到的操作者全部无效 → 集合变空 → 上游守卫阻断提交并点名下个节点。
        return new ArrayList<>(filterActive(ids));
    }

    /**
     * 读节点操作者配置（BPMN wf: 扩展优先，按开关回退 wf_node_operator 表）。
     * 抽出给 resolveWithForm 与 canUserLaunch 共用，避免双读源逻辑漂移。
     */
    private List<WfNodeOperator> loadOperators(Long defId, String nodeKey) {
        if (defId == null || nodeKey == null) {
            return List.of();
        }
        List<WfNodeOperator> operators = List.of();
        if (operatorFromBpmn) {
            operators = bpmnReader.operators(defId, nodeKey).stream()
                .map(this::toNodeOperator)
                .toList();
        }
        if (!retirement.isEnabled() && operators.isEmpty()) {
            WfProcessNode node = nodeMapper.selectOne(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<WfProcessNode>()
                    .eq(WfProcessNode::getDefId, defId)
                    .eq(WfProcessNode::getNodeKey, nodeKey)
                    .last("LIMIT 1"));
            if (node == null || node.getId() == null) {
                return List.of();
            }
            operators = operatorMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<WfNodeOperator>()
                    .eq(WfNodeOperator::getNodeId, node.getId()));
        }
        return operators;
    }

    /**
     * 判断「当前用户是否在流程创建节点的操作者范围内」（发起页可发起流程过滤用）。
     *
     * <p>口径（用户确认）：创建节点只认通用/指定人/指定部门/指定分部/指定角色/指定岗位/所有人，
     * 即 opType ∈ {3 人员, 1 部门(含 bhxj=1 分部), 2 角色, 58 岗位, 4 所有人}；
     * {@code 17 创建人本人 / 40 本人} 属配置错误，不参与放行。</p>
     *
     * <p>组织维度展开用 userId 作为 starter/currentOperator 复用 resolveByType，
     * 不触发 activeStatusMap 的额外 Feign（这里只要 contains 判断，不做离职过滤）。</p>
     *
     * @return true=该用户可发起；false=不在范围内 / 未配置合法操作者
     */
    public boolean canUserLaunch(Long defId, String nodeKey, Long userId) {
        if (defId == null || nodeKey == null || userId == null || userId <= 0) {
            return false;
        }
        List<WfNodeOperator> operators = loadOperators(defId, nodeKey);
        if (operators.isEmpty()) {
            return false;
        }
        for (WfNodeOperator op : operators) {
            Integer type = op.getOpType();
            if (type == null) {
                continue;
            }
            // 只认创建节点合法的 5 类（部门含「分部」变体：bhxj=1）；17/40 配置错误一律跳过
            if (type != OP_USER && type != OP_DEPT && type != OP_SUBCOMPANY
                && type != OP_ROLE && type != OP_POST && type != OP_ALL) {
                continue;
            }
            if (type == OP_ALL) {
                return true; // 所有人
            }
            List<Long> ids = resolveByType(op, userId, userId, Map.of());
            if (ids != null && ids.contains(userId)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 按操作者类型解析；不支持的类型返回空集合并 warn（不抛异常）。
     *
     * <p><b>bhxj 范围语义（按workflow_groupdetail 的 bhxj）</b>：</p>
     * <ul>
     *   <li>0 本部 / 1 含下级：普通解析（部门类 1 已通过 {@code containChild} 含子孙部门）；</li>
     *   <li>2 含上级：在解析结果基础上，叠加每个办理人的<b>直接主管</b>（manager）；</li>
     *   <li>3 逐级向上：叠加每个办理人<b>整条主管链</b>（本人→主管→主管的主管…直到无主管），
     *       用于在部门/角色成员无人处理时向上级逐层上报（不阻塞流转主链路，仅扩充办理人）。</li>
     * </ul>
     */
    private List<Long> resolveByType(WfNodeOperator op, Long starter, Long currentOperator, Map<String, Object> formData) {
        Integer type = op.getOpType();
        if (type == null) {
            return List.of();
        }
        // bhxj=1（含下级）时部门查询包含子孙部门
        boolean containChild = Integer.valueOf(1).equals(op.getBhxj());
        List<Long> base;
        switch (type) {
            case OP_USER:
                // objId 可以是逗号分隔的多人
                base = parseIds(op.getObjId());
                break;
            case OP_CREATOR:
            case OP_SELF:
                base = single(starter);
                break;
            case OP_FIELD_USER:
                base = parseIds(formData.get(op.getObjId()));
                break;
            case OP_DEPT:
                base = byDeptEach(parseIds(op.getObjId()), containChild);
                break;
            case OP_FIELD_DEPT:
                base = byDeptEach(parseIds(formData.get(op.getObjId())), containChild);
                break;
            case OP_ROLE:
                base = byRoleEach(parseIds(op.getObjId()));
                break;
            case OP_FIELD_ROLE:
                base = byRoleEach(parseIds(formData.get(op.getObjId())));
                break;
            case OP_POST:
                base = byPostEach(parseIds(op.getObjId()));
                break;
            case OP_SUBCOMPANY:
                base = parseIds(op.getObjId()).stream()
                    .flatMap(id -> remote("按分部查用户", () -> userClient.userIdsBySubcompany(id)).stream())
                    .collect(java.util.stream.Collectors.toList());
                break;
            case OP_ALL:
                base = remote("查全部用户", () -> userClient.allUserIds(null));
                break;
            case OP_CREATOR_LEADER:
            case OP_LEADER:
                base = leaderId(starter);
                break;
            case OP_FIELD_USER_LEADER:
                base = leaderIdEach(parseIds(formData.get(op.getObjId())));
                break;
            case OP_DEPT_SELF:
                base = userIdsByDeptOfUser(currentOperator, containChild);
                break;
            case OP_MATRIX:
                base = byMatrix(op, starter, currentOperator, formData);
                break;
            default:
                log.warn("[blade-workflow] 操作者类型暂不支持解析，已跳过（待办将回退为引擎 assignee）. "
                        + "opType={}, objId={}", type, op.getObjId());
                return List.of();
        }
        return escalate(base, op.getBhxj());
    }

    /**
     * 按 bhxj 范围扩充办理人集合：含上级(2) 叠直接主管，逐级向上(3) 叠整条主管链。
     *
     * <p>失败/无主管时静默降级（保留本人），绝不抛异常。</p>
     */
    private List<Long> escalate(List<Long> base, Integer bhxj) {
        if (bhxj == null || (bhxj != 2 && bhxj != 3)) {
            return base;
        }
        Set<Long> ids = new LinkedHashSet<>(base);
        for (Long uid : base) {
            Long m = leaderId(uid).stream().findFirst().orElse(null);
            if (bhxj == 2) {
                // 含上级：仅直接主管
                if (m != null) ids.add(m);
            } else {
                // 逐级向上：沿主管链一路向上，最多 10 层防止异常环
                Long cur = m;
                for (int depth = 0; depth < 10 && cur != null && cur > 0; depth++) {
                    if (!ids.add(cur)) {
                        break; // 出现重复说明已回到链顶（含环保护）
                    }
                    cur = leaderId(cur).stream().findFirst().orElse(null);
                }
            }
        }
        return new ArrayList<>(ids);
    }

    /**
     * 解析某节点的<b>协办/征询意见人</b>（非阻塞知会对象）。
     *
     * <p>对应 {@code wf_node_operator} 中 {@code is_coadjutant=1} 的行，
     * 取 {@code coadjutants}（逗号分隔的人员 id 串）解析为办理人集合。
     * 空 / 无协办行 / 解析失败一律返回空集合（不阻塞流转）。</p>
     *
     * @param defId   流程定义ID
     * @param nodeKey 节点Key
     * @return 协办/征询意见人用户ID集合（已去重）
     */
    public List<Long> resolveCoadjutants(Long defId, String nodeKey) {
        if (defId == null || nodeKey == null) {
            return List.of();
        }
        // P3-5：优先读 BPMN wf: 扩展（isCoadjutant=1）；BPMN 无数据回退 wf_node_operator 表，避免静默降级。
        List<WfNodeOperator> operators = List.of();
        if (operatorFromBpmn) {
            operators = bpmnReader.operators(defId, nodeKey).stream()
                .filter(e -> "1".equals(e.isCoadjutant))
                .map(this::toNodeOperator)
                .toList();
        }
        if (operators.isEmpty()) {
            WfProcessNode node = nodeMapper.selectOne(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<WfProcessNode>()
                    .eq(WfProcessNode::getDefId, defId)
                    .eq(WfProcessNode::getNodeKey, nodeKey)
                    .last("LIMIT 1"));
            if (node == null || node.getId() == null) {
                return List.of();
            }
            operators = operatorMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<WfNodeOperator>()
                    .eq(WfNodeOperator::getNodeId, node.getId())
                    .eq(WfNodeOperator::getIsCoadjutant, 1));
        }
        Set<Long> ids = new LinkedHashSet<>();
        for (WfNodeOperator op : operators) {
            ids.addAll(parseIds(op.getCoadjutants()));
        }
        return new ArrayList<>(ids);
    }

    /**
     * 把 BPMN {@code wf:operator} 扩展（全 String）映射为 {@link WfNodeOperator}（Integer 字段做 null 安全转换），
     * 以便复用既有 {@link #resolveByType} 解析逻辑。转换失败的字段按 null 处理，绝不抛异常。
     */
    private WfNodeOperator toNodeOperator(BpmnExtensionUtil.WfOperatorExt e) {
        WfNodeOperator op = new WfNodeOperator();
        op.setGroupNo(toInt(e.groupNo));
        op.setOpType(toInt(e.opType));
        op.setObjId(e.objId);
        op.setLevelMin(toInt(e.levelMin));
        op.setLevelMax(toInt(e.levelMax));
        op.setBhxj(toInt(e.bhxj));
        op.setSignOrder(toInt(e.signOrder));
        op.setBatchNo(toInt(e.batchNo));
        op.setSignSortValue(e.signSortValue);
        op.setConditionJson(e.conditionJson);
        op.setGroupName(e.groupName);
        op.setCanView(toInt(e.canView));
        op.setIsCoadjutant(toInt(e.isCoadjutant));
        op.setSignType(toInt(e.signType));
        op.setIsPending(toInt(e.isPending));
        op.setIsModify(toInt(e.isModify));
        op.setCoadjutants(e.coadjutants);
        op.setMatrixJson(e.matrixJson);
        return op;
    }

    /**
     * 按 E9 签字顺序值稳定排序操作者（供 resolveWithForm 拍平前调用，也可独立单测）。
     * 无有效排序值时原样返回同一列表实例——存量流程零行为变化。
     */
    public static List<WfNodeOperator> sortOperatorsBySignOrder(List<WfNodeOperator> operators) {
        if (operators == null || operators.isEmpty()
            || operators.stream().noneMatch(o -> hasSortValue(o.getSignSortValue()))) {
            return operators;
        }
        List<WfNodeOperator> sorted = new ArrayList<>(operators);
        sorted.sort((a, b) -> {
            boolean ha = hasSortValue(a.getSignSortValue());
            boolean hb = hasSortValue(b.getSignSortValue());
            if (ha && hb) {
                int c = new java.math.BigDecimal(a.getSignSortValue().trim())
                    .compareTo(new java.math.BigDecimal(b.getSignSortValue().trim()));
                if (c != 0) return c;
            } else if (ha) {
                return -1;
            } else if (hb) {
                return 1;
            }
            // 次级稳定键：groupNo → batchNo（缺值排后）；相同则保持原相对顺序
            int ga = nvl(a.getGroupNo()), gb = nvl(b.getGroupNo());
            if (ga != gb) return Integer.compare(ga, gb);
            int ba = nvl(a.getBatchNo()), bb = nvl(b.getBatchNo());
            return Integer.compare(ba, bb);
        });
        return sorted;
    }

    /** 签字顺序值是否有效（可解析为 0–999.99 数值；非数字视为无效，排最后） */
    private static boolean hasSortValue(String s) {
        if (s == null || s.isBlank()) {
            return false;
        }
        try {
            java.math.BigDecimal v = new java.math.BigDecimal(s.trim());
            return v.compareTo(java.math.BigDecimal.ZERO) >= 0
                && v.compareTo(new java.math.BigDecimal("999.99")) <= 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** null 排最后（Integer.MAX_VALUE），用于 groupNo/batchNo 次级排序 */
    private static int nvl(Integer v) {
        return v == null ? Integer.MAX_VALUE : v;
    }

    private static Integer toInt(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return Integer.valueOf(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 按部门（可选含下级）查用户ID */
    private List<Long> byDept(Long deptId, boolean containChild) {
        if (deptId == null) {
            return List.of();
        }
        return remote("按部门查用户(deptId=" + deptId + ", containChild=" + containChild + ")",
            () -> userClient.userIdsByDept(deptId, containChild));
    }

    /** 多选部门：逐个查询后合并（一个部门失败不影响其它部门） */
    private List<Long> byDeptEach(List<Long> deptIds, boolean containChild) {
        List<Long> all = new ArrayList<>();
        for (Long id : deptIds) {
            all.addAll(byDept(id, containChild));
        }
        return all;
    }

    /** 按角色查用户ID */
    private List<Long> byRole(Long roleId) {
        if (roleId == null) {
            return List.of();
        }
        return remote("按角色查用户(roleId=" + roleId + ")", () -> userClient.userIdsByRole(roleId));
    }

    /** 多选角色：逐个查询后合并 */
    private List<Long> byRoleEach(List<Long> roleIds) {
        List<Long> all = new ArrayList<>();
        for (Long id : roleIds) {
            all.addAll(byRole(id));
        }
        return all;
    }

    /** 按岗位查用户ID */
    private List<Long> byPost(Long postId) {
        if (postId == null) {
            return List.of();
        }
        return remote("按岗位查用户(postId=" + postId + ")", () -> userClient.userIdsByPost(postId));
    }

    /** 多选岗位：逐个查询后合并 */
    private List<Long> byPostEach(List<Long> postIds) {
        List<Long> all = new ArrayList<>();
        for (Long id : postIds) {
            all.addAll(byPost(id));
        }
        return all;
    }

    /** 取指定用户的主管用户ID（上级 / 直线经理） */
    private List<Long> leaderId(Long userId) {
        if (userId == null || userId <= 0) {
            return List.of();
        }
        try {
            R<Long> r = userClient.leaderId(userId);
            if (r == null || !r.isSuccess() || r.getData() == null) {
                log.warn("[blade-workflow] 查用户主管(userId={}) 远端返回失败，已降级为空集合（待办回退引擎 assignee）", userId);
                return List.of();
            }
            Long m = r.getData();
            return (m == null || m <= 0) ? List.of() : List.of(m);
        } catch (Exception e) {
            log.warn("[blade-workflow] 查用户主管(userId={}) 远端调用异常，已降级为空集合: {}", userId, e.getMessage());
            return List.of();
        }
    }

    /** 多选用户的主管：逐个查询后合并（字段-人员上级多值时） */
    private List<Long> leaderIdEach(List<Long> userIds) {
        List<Long> all = new ArrayList<>();
        for (Long id : userIds) {
            all.addAll(leaderId(id));
        }
        return all;
    }

    /** 取指定用户所在部门的成员用户ID（本部门） */
    private List<Long> userIdsByDeptOfUser(Long userId, boolean containChild) {
        if (userId == null || userId <= 0) {
            return List.of();
        }
        return remote("按用户部门查成员(userId=" + userId + ", containChild=" + containChild + ")",
            () -> userClient.userIdsByDeptOfUser(userId, containChild));
    }

    /**
     * 统一的远端查询包装：**失败/异常一律告警并降级为空集合**。
     *
     * <p>调用方（advance → 生成待办）在解析结果为空时会回退到「引擎 assignee」的原有行为，
     * 因此这里绝不抛异常，保证用户中心不可用时流转主链路不受影响。</p>
     */
    private List<Long> remote(String desc, Supplier<R<List<Long>>> call) {
        try {
            R<List<Long>> r = call.get();
            if (r == null || !r.isSuccess() || r.getData() == null) {
                log.warn("[blade-workflow] {} 远端返回失败，已降级为空集合（待办回退引擎 assignee）", desc);
                return List.of();
            }
            return r.getData();
        } catch (Exception e) {
            log.warn("[blade-workflow] {} 远端调用异常，已降级为空集合: {}", desc, e.getMessage());
            return List.of();
        }
    }

    /**
     * 显式剔除「离职/无效」人员（按isEmptyOrAllDimissionPerson）：
     * 解析出的办理人里，逻辑删除 或 人员状态为 解聘(4)/退休(5) 的视为无效，从集合中移除。
     *
     * <p>调用用户中心批量判定在职有效性；<b>降级策略</b>：用户中心不可用 / 返回空 map 时，
     * 一律「不过滤、保留原集合」，绝不因人员状态查询失败而误阻塞流转主链路。
     * 不存在于 map 中的 id（已删除/非用户）同样视为无效被剔除。</p>
     *
     * @param ids 解析出的候选办理人（去重后）
     * @return 去掉无效人员后的办理人集合（降级时原样返回）
     */
    private List<Long> filterActive(Set<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<Long> idList = new ArrayList<>(ids);
        try {
            R<Map<Long, Boolean>> r = userClient.activeStatusMap(idList);
            if (r == null || !r.isSuccess() || r.getData() == null || r.getData().isEmpty()) {
                // 降级：拿不到有效性判定时不过滤，避免误阻塞流转
                return idList;
            }
            Map<Long, Boolean> statusMap = r.getData();
            List<Long> active = new ArrayList<>();
            for (Long id : idList) {
                if (Boolean.TRUE.equals(statusMap.get(id))) {
                    active.add(id);
                }
            }
            return active;
        } catch (Exception e) {
            log.warn("[blade-workflow] 批量判定人员在职状态异常，已降级为「不过滤」（不阻塞流转）: {}", e.getMessage());
            return idList;
        }
    }

    /** 取实例最新的表单数据（供「字段-人员」类操作者解析） */
    private Map<String, Object> loadFormData(Long instId) {
        if (instId == null) {
            return Map.of();
        }
        try {
            List<WfFormSnapshot> snaps = snapshotMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<WfFormSnapshot>()
                    .eq(WfFormSnapshot::getInstId, instId)
                    .orderByDesc(WfFormSnapshot::getId)
                    .last("LIMIT 1"));
            if (snaps.isEmpty() || StringUtil.isBlank(snaps.get(0).getDataJson())) {
                return Map.of();
            }
            Map<String, Object> data = JsonUtil.parse(snaps.get(0).getDataJson(), Map.class);
            return data == null ? Map.of() : data;
        } catch (Exception e) {
            log.warn("[blade-workflow] 表单数据解析失败，字段型操作者将跳过: {}", e.getMessage());
            return Map.of();
        }
    }

    private static List<Long> single(Long id) {
        return (id == null || id <= 0) ? List.of() : List.of(id);
    }

    // ---------------------------------------------------------- 矩阵操作者（opType=99）

    /**
     * 矩阵操作者解析：把 {@code matrixJson} 的条件维度映射到表单/系统字段取值，
     * 调 {@link IWfMatrixService#matchUsers} 按 AND 匹配矩阵行，取结果维度人员。
     *
     * <p>matrixJson 结构（详见矩阵落地文档）：</p>
     * <pre>{@code
     * {
     *   "matrixId": "2110000000000000001",   // 也可由 operator.objId 兜底
     *   "valueField": "f3",                  // 结果维度 fieldKey
     *   "conditions": [
     *     { "condField": "f1", "wfField": "dept_field", "bhxj": 0 },
     *     { "condField": "f2", "wfField": "-12",        "bhxj": 0, "objId": "" },
     *     { "condField": "f3", "wfField": "-1",         "bhxj": 0, "objId": "20000000001" }
     *   ]
     * }
     * }</pre>
     *
     * <p>wfField 语义：</p>
     * <ul>
     *   <li>普通字符串 = 表单字段名（{@code formData.get}）</li>
     *   <li>{@code -12} = 创建人部门（{@link IUserClient#userInfo} 取 deptId）</li>
     *   <li>{@code -13} = 创建人分部（经 {@link IDeptClient#divisionIdByDept} 解析：部门 → 所属分部）</li>
     *   <li>{@code -1} / {@code -2} = 指定分部/指定部门：取条件携带的固定 {@code objId}</li>
     * </ul>
     *
     * <p><b>降级策略</b>：解析/匹配失败一律 warn + 返回空集合，交由上游「MI 空集合守卫」拦截，
     * 不抛异常阻塞流转主链路（按其它操作者分支）。</p>
     */
    private List<Long> byMatrix(WfNodeOperator op, Long starter, Long currentOperator, Map<String, Object> formData) {
        String json = op.getMatrixJson();
        String matrixId = StringUtil.isBlank(op.getObjId()) ? null : op.getObjId().trim();
        MatrixCfg cfg = null;
        if (!StringUtil.isBlank(json)) {
            try {
                cfg = JsonUtil.parse(json, MatrixCfg.class);
            } catch (Exception e) {
                // 既有规范 教训 #10：解析失败必须带原文定位，禁止静默吞掉
                log.error("[blade-workflow] 矩阵操作者 matrixJson 解析失败. objId={}, matrixJson={}", op.getObjId(), json, e);
                return List.of();
            }
        }
        if (cfg != null && !StringUtil.isBlank(cfg.matrixId)) {
            matrixId = cfg.matrixId.trim();
        }
        if (StringUtil.isBlank(matrixId) || cfg == null || StringUtil.isBlank(cfg.valueField)) {
            log.warn("[blade-workflow] 矩阵操作者缺少 matrixId 或 valueField，按无操作者处理. objId={}, matrixJson={}",
                op.getObjId(), json);
            return List.of();
        }

        // 载入矩阵字段浏览器类型：仅部门(4/57)/分部(164/194)型条件按 bhxj 做组织展开，其它类型不展开
        Map<String, Integer> browserTypeOf = new HashMap<>();
        try {
            for (WfMatrixField f : matrixService.listFields(Long.valueOf(matrixId))) {
                if (f.getFieldKey() != null) {
                    browserTypeOf.put(f.getFieldKey(), f.getBrowserType());
                }
            }
        } catch (Exception e) {
            log.warn("[blade-workflow] 矩阵字段加载失败，范围(bhxj)将退化为本部匹配. matrixId={}, err={}", matrixId, e.getMessage());
        }

        // 先解析每条条件的原始值（可能为空），并识别逐级向上(bhxj=3)条件
        Map<String, String> rawValues = new LinkedHashMap<>();
        Map<String, MatrixCfg.Cond> condByField = new HashMap<>();
        MatrixCfg.Cond escalate = null;
        if (cfg.conditions != null) {
            for (MatrixCfg.Cond c : cfg.conditions) {
                if (c == null || StringUtil.isBlank(c.condField) || StringUtil.isBlank(c.wfField)) {
                    continue;
                }
                String key = c.condField.trim();
                rawValues.put(key, resolveConditionValue(c.wfField.trim(), c.objId, starter, formData));
                condByField.put(key, c);
                if (Integer.valueOf(3).equals(c.bhxj)) {
                    escalate = c;
                }
            }
        }

        // 逐级向上(bhxj=3)：由近及远逐级取最近命中（按MatrixUtil 逐级分支）
        if (escalate != null) {
            return matchEscalate(matrixId, cfg.valueField.trim(), escalate, rawValues, condByField, browserTypeOf);
        }

        // 普通：按 bhxj 展开组织值后一次性匹配
        Map<String, String> condValues = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : rawValues.entrySet()) {
            String condField = e.getKey();
            String value = e.getValue();
            if (value == null || value.isBlank()) {
            	// 既有规范 按：空值不跳过，按"匹配空行"处理（避免忽略条件导致多派）
            	log.warn("[blade-workflow] 矩阵条件取值为空，按匹配空行处理. matrixId={}, condField={}", matrixId, condField);
            	condValues.put(condField, "");
            	continue;
            }
            MatrixCfg.Cond c = condByField.get(condField);
            int bhxj = (c != null && c.bhxj != null) ? c.bhxj : 0;
            Integer bt = browserTypeOf.get(condField);
            boolean org = bt != null && (bt == 4 || bt == 57 || bt == 164 || bt == 194);
            condValues.put(condField, (org && bhxj > 0) ? expandOrgByBhxj(value, bhxj) : value);
        }

        MatrixMatchVO match = matrixService.matchUsers(Long.valueOf(matrixId), cfg.valueField.trim(), condValues);
        // 既有规范 教训 #10：为空/未命中必须带完整上下文（矩阵名+条件+命中行）定位
        if (match.isEmpty()) {
            log.warn("[blade-workflow] 矩阵解析未命中任何办理人. {}", match.describe());
            return List.of();
        }
        log.info("[blade-workflow] 矩阵解析命中办理人. {}", match.describe());
        return match.getUserIds();
    }

    /**
     * 逐级向上(bhxj=3)：非逐级条件先按各自范围展开为固定值；逐级条件沿祖先链**由近及远**，
     * 每级单独匹配，取**最近一级命中**的办理人（按{@code MatrixUtil} 逐级分支；既有规范 约定逐级仅支持单条件）。
     */
    private List<Long> matchEscalate(String matrixId, String valueField, MatrixCfg.Cond escalate,
                                     Map<String, String> rawValues, Map<String, MatrixCfg.Cond> condByField,
                                     Map<String, Integer> browserTypeOf) {
        Map<String, String> base = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : rawValues.entrySet()) {
            String condField = e.getKey();
            if (condField.equals(escalate.condField.trim())) {
                continue;
            }
            String value = e.getValue();
            if (value == null || value.isBlank()) {
            	base.put(condField, ""); // 既有规范 按：空值匹配空行
            	continue;
            }
            MatrixCfg.Cond c = condByField.get(condField);
            int bhxj = (c != null && c.bhxj != null) ? c.bhxj : 0;
            Integer bt = browserTypeOf.get(condField);
            boolean org = bt != null && (bt == 4 || bt == 57 || bt == 164 || bt == 194);
            base.put(condField, (org && bhxj > 0) ? expandOrgByBhxj(value, bhxj) : value);
        }
        String raw = rawValues.get(escalate.condField.trim());
        if (raw == null || raw.isBlank()) {
            log.warn("[blade-workflow] 矩阵逐级条件取值为空，按无操作者处理. matrixId={}, condField={}", matrixId, escalate.condField);
            return List.of();
        }
        Long id = parseId(raw);
        if (id == null || id <= 0) {
            // 非组织ID：直接按原值匹配一次
            Map<String, String> cv = new LinkedHashMap<>(base);
            cv.put(escalate.condField.trim(), raw);
            MatrixMatchVO m = matrixService.matchUsers(Long.valueOf(matrixId), valueField, cv);
            return m.isEmpty() ? List.of() : m.getUserIds();
        }
        List<Long> chain = new ArrayList<>();
        try {
            R<List<Long>> r = deptClient.ancestorIds(id);
            if (r != null && r.isSuccess() && r.getData() != null && !r.getData().isEmpty()) {
                chain = new ArrayList<>(r.getData());
            }
        } catch (Exception ex) {
            log.warn("[blade-workflow] 矩阵逐级取祖先链失败，退化为仅本级. matrixId={}, deptId={}, err={}", matrixId, id, ex.getMessage());
        }
        if (chain.isEmpty()) {
            chain = new ArrayList<>(List.of(id));
        }
        if (!chain.contains(id)) {
            chain.add(id);
        }
        Collections.reverse(chain); // ancestorIds 为 根→自身，反转为 自身→根（由近及远）
        for (Long level : chain) {
            Map<String, String> cv = new LinkedHashMap<>(base);
            cv.put(escalate.condField.trim(), String.valueOf(level));
            MatrixMatchVO m = matrixService.matchUsers(Long.valueOf(matrixId), valueField, cv);
            if (!m.isEmpty()) {
                log.info("[blade-workflow] 矩阵逐级向上命中. matrixId={}, condField={}, level={}", matrixId, escalate.condField, level);
                return m.getUserIds();
            }
        }
        log.warn("[blade-workflow] 矩阵逐级向上未命中. matrixId={}, condField={}, chain={}", matrixId, escalate.condField, chain);
        return List.of();
    }

    /** 按 bhxj 展开组织值：0本部原值 / 1含下级(childIds) / 2含上级(ancestorIds)；非组织ID或 Feign 失败时退化为原值 */
    private String expandOrgByBhxj(String value, int bhxj) {
        if (bhxj <= 0 || StringUtil.isBlank(value)) {
            return value;
        }
        Long id = parseId(value);
        if (id == null || id <= 0) {
            return value;
        }
        try {
            R<List<Long>> r = (bhxj == 1) ? deptClient.childIds(id) : deptClient.ancestorIds(id);
            List<Long> ids = (r != null && r.isSuccess() && r.getData() != null) ? r.getData() : null;
            if (ids == null || ids.isEmpty()) {
                return value;
            }
            LinkedHashSet<Long> set = new LinkedHashSet<>(ids);
            set.add(id);
            return set.stream().map(String::valueOf).collect(Collectors.joining(","));
        } catch (Exception e) {
            log.warn("[blade-workflow] 矩阵条件范围展开失败，退化为原值. value={}, bhxj={}, err={}", value, bhxj, e.getMessage());
            return value;
        }
    }

    /**
     * 解析单条矩阵条件的取值。
     *
     * @param wfField    条件来源：表单字段名 / -12 / -13 / -1 / -2
     * @param fixedObjId -1/-2（指定分部/部门）时携带的固定 ID
     */
    private String resolveConditionValue(String wfField, String fixedObjId, Long starter, Map<String, Object> formData) {
        if ("-12".equals(wfField)) {
            return creatorDeptId(starter);
        }
        if ("-13".equals(wfField)) {
            // 创建人分部：先取创建人部门ID，再经 IDeptClient 解析其所属分部（部门 → subcompanyId）。
            return creatorDivisionId(starter);
        }
        if ("-1".equals(wfField) || "-2".equals(wfField)) {
            // 指定分部/部门：固定 ID 随条件携带（设计期确定）
            return StringUtil.isBlank(fixedObjId) ? null : fixedObjId.trim();
        }
        // 普通表单字段名
        Object v = formData.get(wfField);
        return v == null ? null : String.valueOf(v).trim();
    }

    /** 取创建人部门ID（取 deptId 逗号串中的第一个） */
    private String creatorDeptId(Long starter) {
        if (starter == null || starter <= 0) {
            return null;
        }
        try {
            R<UserInfo> r = userClient.userInfo(starter);
            if (r == null || !r.isSuccess() || r.getData() == null || r.getData().getUser() == null
                || r.getData().getUser().getId() == null) {
                log.warn("[blade-workflow] 查创建人信息失败，矩阵 -12 条件无法取值. starter={}", starter);
                return null;
            }
            String deptId = r.getData().getUser().getDeptId();
            if (StringUtil.isBlank(deptId)) {
                return null;
            }
            String[] parts = deptId.split("[,，;；\\s]+");
            return parts.length > 0 ? parts[0].trim() : null;
        } catch (Exception e) {
            log.warn("[blade-workflow] 查创建人部门异常，矩阵 -12 条件无法取值: {}", e.getMessage());
            return null;
        }
    }

    /** 取创建人所属分部ID（先取部门，再解析其所属分部；组织服务不可用 → 返回 null，条件不参与匹配） */
    private String creatorDivisionId(Long starter) {
        String deptId = creatorDeptId(starter);
        if (StringUtil.isBlank(deptId)) {
            log.warn("[blade-workflow] 矩阵 -13 条件无法取创建人部门，按无值处理. starter={}", starter);
            return null;
        }
        try {
            R<Long> r = deptClient.divisionIdByDept(Long.valueOf(deptId.trim()));
            if (r == null || !r.isSuccess() || r.getData() == null || r.getData() <= 0) {
                log.warn("[blade-workflow] 查创建人分部失败，矩阵 -13 条件无法取值. starter={}, deptId={}", starter, deptId);
                return null;
            }
            return String.valueOf(r.getData());
        } catch (Exception e) {
            log.warn("[blade-workflow] 查创建人分部异常，矩阵 -13 条件无法取值: {}", e.getMessage());
            return null;
        }
    }

    /** 矩阵操作者 {@code matrixJson} 解析载体（Jackson 反序列化用） */
    public static class MatrixCfg {
        public String matrixId;
        public String valueField;
        public List<Cond> conditions;

        public static class Cond {
            public String condField;
            public String wfField;
            public String objId;
            public Integer bhxj;
        }
    }


    /**
     * 把「逗号/分号/空白分隔的 id 串」解析成 id 列表（支持多选）。
     * 非数字片段（如字段名）会被跳过，绝不抛异常。
     */
    private static List<Long> parseIds(Object v) {
        if (v == null) {
            return List.of();
        }
        List<Long> ids = new ArrayList<>();
        for (String part : String.valueOf(v).split("[,，;；\\s]+")) {
            Long id = parseId(part);
            if (id != null && id > 0) {
                ids.add(id);
            }
        }
        return ids;
    }

    private static Long parseId(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Number) {
            return ((Number) v).longValue();
        }
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            return Long.valueOf(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
