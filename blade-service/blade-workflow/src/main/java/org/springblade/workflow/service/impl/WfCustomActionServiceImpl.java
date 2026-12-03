package org.springblade.workflow.service.impl;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.core.secure.BladeUser;
import org.springblade.core.secure.utils.AuthUtil;
import org.springblade.message.constant.MessageConstant;
import org.springblade.message.dto.NoticeBizStateDTO;
import org.springblade.message.dto.NoticeSendDTO;
import org.springblade.message.feign.INoticeClient;
import org.springblade.workflow.spi.IWfCustomAction;
import org.springblade.workflow.config.WfDynamicActionProperties;
import org.springblade.workflow.constant.WorkflowConstant;
import org.springblade.workflow.entity.WfCustomAction;
import org.springblade.workflow.entity.WfCustomActionAudit;
import org.springblade.workflow.mapper.WfCustomActionAuditMapper;
import org.springblade.workflow.mapper.WfCustomActionMapper;
import org.springblade.workflow.script.DynamicActionSupport;
import org.springblade.workflow.service.IWfCustomActionService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 自定义接口动作注册表服务实现。
 *
 * <p>保存时做两重校验（按说明里的两条约束）：</p>
 * <ul>
 *   <li>「不能重名」→ 入库前按 actionName / actionKey / className 三项查重（均排除自身）；</li>
 *   <li>「接口动作类文件必须是类全名，该类必须实现指定接口」→ 反射校验存在性、无参构造与接口实现。</li>
 * </ul>
 *
 * <p>在线源码受两层安全控制：</p>
 * <ol>
 *   <li>{@code blade.workflow.dynamic-action.enabled=false}（默认）时完全禁止在线源码；</li>
 *   <li>开启后默认仍需审核：提交只存待审核源码并校验可编译，审核通过才热加载生效；
 *       关闭审核时才恢复「保存即生效」。每次提交/审核/驳回/清空/删除都写审计表。</li>
 * </ol>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WfCustomActionServiceImpl implements IWfCustomActionService {

    private static final Pattern CLASS_NAME_PATTERN =
        Pattern.compile("^[A-Za-z_$][\\w$]*(\\.[A-Za-z_$][\\w$]*)+$");
    private static final String SOURCE_SUB_PATH = "blade-service/blade-workflow/src/main/java";

    private static final String AUDIT_SUBMIT = "SOURCE_SUBMIT";
    private static final String AUDIT_SAVE = "SOURCE_SAVE";
    private static final String AUDIT_APPROVE = "SOURCE_APPROVE";
    private static final String AUDIT_REJECT = "SOURCE_REJECT";
    private static final String AUDIT_CLEAR = "SOURCE_CLEAR";
    private static final String AUDIT_DELETE = "DELETE";

    private final WfCustomActionMapper customActionMapper;
    private final WfCustomActionAuditMapper auditMapper;
    private final WfDynamicActionProperties dynamicProperties;
    private final INoticeClient noticeClient;

    @Override
    public List<WfCustomAction> listAll() {
        return customActionMapper.selectList(Wrappers.<WfCustomAction>lambdaQuery()
            .orderByDesc(WfCustomAction::getCreateTime));
    }

    @Override
    public WfCustomAction getByKey(String actionKey) {
        if (actionKey == null || actionKey.isBlank()) {
            return null;
        }
        WfCustomAction action = customActionMapper.selectOne(Wrappers.<WfCustomAction>lambdaQuery()
            .eq(WfCustomAction::getActionKey, actionKey)
            .last("LIMIT 1"));
        // 服务重启后热加载缓存为空；只恢复「已审核且未驳回」的源码，待审核源码不生效。
        if (action != null && action.getSourceCode() != null && !action.getSourceCode().isBlank()
            && dynamicProperties.isEnabled()
            && isApproved(action)
            && !DynamicActionSupport.hasClass(action.getClassName())) {
            restoreDynamicAction(action);
        }
        return action;
    }

    @Override
    public WfCustomAction getDetail(Long id) {
        return id == null ? null : customActionMapper.selectById(id);
    }

    @Override
    public String getSourceCode(String className) {
        if (className == null || !CLASS_NAME_PATTERN.matcher(className.trim()).matches()) {
            throw new ServiceException("类全名不合法：" + className);
        }
        if (!className.trim().startsWith(WorkflowConstant.ACTION_CLASS_PACKAGE_PREFIX)) {
            throw new ServiceException("类全名不在允许的包下：" + className);
        }
        String relative = className.trim().replace('.', '/') + ".java";
        List<Path> roots = sourceRoots();
        for (Path root : roots) {
            Path file = root.resolve(relative).normalize();
            if (!file.startsWith(root) || !Files.isRegularFile(file)) {
                continue;
            }
            try {
                String source = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
                log.info("[blade-workflow] 回显工程源码. className={}, file={}", className, file);
                return source;
            } catch (Exception e) {
                throw new ServiceException("读取工程源码失败：" + file + " - " + e.getMessage());
            }
        }
        throw new ServiceException("未找到工程源码文件：" + className + "（可点「填入模板」自行编写）");
    }

    private List<Path> sourceRoots() {
        List<Path> roots = new ArrayList<>();
        String configured = System.getProperty("blade.workflow.source-root");
        if (configured != null && !configured.isBlank()) {
            roots.add(Paths.get(configured).toAbsolutePath().normalize());
        }
        Path cwd = Paths.get("").toAbsolutePath().normalize();
        Path cursor = cwd;
        for (int i = 0; i < 4 && cursor != null; i++) {
            roots.add(cursor.resolve(SOURCE_SUB_PATH).normalize());
            roots.add(cursor.resolve("springBlade").resolve(SOURCE_SUB_PATH).normalize());
            cursor = cursor.getParent();
        }
        return roots;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean saveAction(WfCustomAction action) {
        if (action == null) {
            return false;
        }
        String key = action.getActionKey() == null ? "" : action.getActionKey().trim();
        if (key.isEmpty()) {
            throw new ServiceException("接口动作标识不能为空");
        }
        String name = action.getActionName() == null ? "" : action.getActionName().trim();
        if (name.isEmpty()) {
            throw new ServiceException("接口动作名称不能为空");
        }
        String className = action.getClassName() == null ? "" : action.getClassName().trim();
        if (className.isEmpty()) {
            throw new ServiceException("接口动作类文件不能为空");
        }
        if (!className.startsWith(WorkflowConstant.ACTION_CLASS_PACKAGE_PREFIX)) {
            throw new ServiceException("接口动作类文件必须位于 "
                + WorkflowConstant.ACTION_CLASS_PACKAGE_PREFIX + " 包下：" + className);
        }
        action.setActionName(name);
        action.setActionKey(key);
        action.setClassName(className);

        // ① 三项都不允许重名（排除自身）：名称 / 标识 / 类全名
        WfCustomAction exist = getByKey(key);
        if (exist != null && (action.getId() == null || !exist.getId().equals(action.getId()))) {
            throw new ServiceException("接口动作标识不能重复：" + key);
        }
        WfCustomAction sameName = customActionMapper.selectOne(Wrappers.<WfCustomAction>lambdaQuery()
            .eq(WfCustomAction::getActionName, name)
            .last("LIMIT 1"));
        if (sameName != null && (action.getId() == null || !sameName.getId().equals(action.getId()))) {
            throw new ServiceException("接口动作名称不能重复：" + name);
        }
        WfCustomAction sameClass = customActionMapper.selectOne(Wrappers.<WfCustomAction>lambdaQuery()
            .eq(WfCustomAction::getClassName, className)
            .last("LIMIT 1"));
        if (sameClass != null && (action.getId() == null || !sameClass.getId().equals(action.getId()))) {
            throw new ServiceException("接口动作类文件不能重复：" + className);
        }
        WfCustomAction current = action.getId() == null ? null : customActionMapper.selectById(action.getId());
        if (current != null && !className.equals(current.getClassName())) {
            // 类全名变了：旧热加载类必须卸载，旧的生效源码也不能挂到新类上
            DynamicActionSupport.uninstall(current.getClassName());
            current.setSourceCode("");
            current.setSourceVersion(0L);
        }

        // ② 源码模式：开关校验 → 先编译验证；按审核配置决定「立即生效」还是「待审核」
        DynamicActionSupport.DynamicAction snapshot = null;
        boolean onlineSource = action.getSourceCode() != null && !action.getSourceCode().isBlank();
        if (onlineSource && !dynamicProperties.isEnabled()) {
            throw new ServiceException("在线源码编译已关闭（blade.workflow.dynamic-action.enabled=false），"
                + "请清空源码改用工程内已有动作类，或由管理员开启开关");
        }
        boolean pendingApproval = onlineSource && dynamicProperties.isApprovalRequired();
        if (onlineSource) {
            // 先编译验证（黑名单 / 类名一致 / 接口实现 / 无参构造均由 compile + install 校验）
            DynamicActionSupport.CompiledSource compiled =
                DynamicActionSupport.compile(className, action.getSourceCode());
            if (pendingApproval) {
                // 只保存待审核源码，不 install；原生效版本保持不变
                action.setPendingSourceCode(compiled.sourceCode());
                action.setPendingSourceVersion(baseVersion(current, exist) + 1);
                action.setSourceStatus(WorkflowConstant.SOURCE_STATUS_PENDING);
                action.setSourceCode(current == null ? "" : nvl(current.getSourceCode()));
                action.setSourceVersion(current == null ? 0L : nvl0(current.getSourceVersion()));
            } else {
                snapshot = DynamicActionSupport.snapshot(className);
                DynamicActionSupport.install(compiled);
                action.setPendingSourceCode("");
                action.setPendingSourceVersion(0L);
                action.setSourceStatus(WorkflowConstant.SOURCE_STATUS_APPROVED);
                action.setSourceCode(compiled.sourceCode());
                action.setSourceVersion(baseVersion(current, exist) + 1);
            }
        } else {
            // 不使用在线源码：卸载热加载类，恢复工程 classpath 的类
            action.setPendingSourceCode("");
            action.setPendingSourceVersion(0L);
            action.setSourceStatus(WorkflowConstant.SOURCE_STATUS_APPROVED);
            action.setSourceCode("");
            action.setSourceVersion(0L);
            DynamicActionSupport.uninstall(className);
        }

        // ③ 类文件可用（在线源码已由 compile/install 校验；待审核源码只编译未 install；静态类走 classpath 校验）
        if (!pendingApproval) {
            validateClass(className);
        }

        boolean ok;
        try {
            ok = action.getId() == null
                ? customActionMapper.insert(action) > 0
                : customActionMapper.updateById(action) > 0;
        } catch (Exception e) {
            if (snapshot != null) {
                DynamicActionSupport.restore(className, snapshot);
            }
            throw e;
        }
        if (!ok && snapshot != null) {
            DynamicActionSupport.restore(className, snapshot);
        }
        if (ok) {
            String hash = pendingApproval
                ? sourceHash(action.getPendingSourceCode())
                : (onlineSource ? sourceHash(action.getSourceCode()) : null);
            recordAudit(action, pendingApproval ? AUDIT_SUBMIT : (onlineSource ? AUDIT_SAVE : AUDIT_CLEAR),
                hash, pendingApproval ? "源码已提交，等待审核后生效" : null);
            if (pendingApproval) {
                pushAuditNotice(action);
            }
        }
        log.info("[blade-workflow] 保存自定义接口动作. id={}, actionKey={}, className={}, onlineSource={}, pending={}, ok={}",
            action.getId(), key, className, onlineSource, pendingApproval, ok);
        return ok;
    }

    @Override
    public boolean removeAction(Long id) {
        if (id == null) {
            return false;
        }
        WfCustomAction action = customActionMapper.selectById(id);
        boolean ok = customActionMapper.hardDeleteById(id) > 0;
        if (ok && action != null) {
            DynamicActionSupport.uninstall(action.getClassName());
            recordAudit(action, AUDIT_DELETE, sourceHash(action.getSourceCode()), "删除自定义接口动作");
        }
        return ok;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean approveAction(Long id, boolean approve, String remark) {
        if (id == null) {
            return false;
        }
        if (!dynamicProperties.isEnabled()) {
            throw new ServiceException("在线源码编译已关闭，无法审核源码");
        }
        WfCustomAction action = customActionMapper.selectById(id);
        if (action == null) {
            throw new ServiceException("接口动作不存在：" + id);
        }
        if (!WorkflowConstant.SOURCE_STATUS_PENDING.equals(action.getSourceStatus())
            || action.getPendingSourceCode() == null || action.getPendingSourceCode().isBlank()) {
            throw new ServiceException("该动作没有待审核源码");
        }
        String pending = action.getPendingSourceCode();
        String hash = sourceHash(pending);
        if (!approve) {
            action.setPendingSourceCode("");
            action.setPendingSourceVersion(0L);
            action.setSourceStatus(WorkflowConstant.SOURCE_STATUS_REJECTED);
            boolean ok = customActionMapper.updateById(action) > 0;
            if (ok) {
                recordAudit(action, AUDIT_REJECT, hash, remark);
                markAuditNotice(action, MessageConstant.BIZ_STATE_FINISHED);
            }
            return ok;
        }

        DynamicActionSupport.CompiledSource compiled =
            DynamicActionSupport.compile(action.getClassName(), pending);
        DynamicActionSupport.DynamicAction snapshot =
            DynamicActionSupport.snapshot(action.getClassName());
        DynamicActionSupport.install(compiled);
        long nextVersion = action.getPendingSourceVersion() == null
            ? nvl0(action.getSourceVersion()) + 1 : action.getPendingSourceVersion();
        action.setSourceCode(compiled.sourceCode());
        action.setSourceVersion(nextVersion);
        action.setPendingSourceCode("");
        action.setPendingSourceVersion(0L);
        action.setSourceStatus(WorkflowConstant.SOURCE_STATUS_APPROVED);
        boolean ok;
        try {
            ok = customActionMapper.updateById(action) > 0;
        } catch (Exception e) {
            DynamicActionSupport.restore(action.getClassName(), snapshot);
            throw e;
        }
        if (!ok) {
            DynamicActionSupport.restore(action.getClassName(), snapshot);
        } else {
            recordAudit(action, AUDIT_APPROVE, compiled.sourceHash(), remark);
            markAuditNotice(action, MessageConstant.BIZ_STATE_HANDLED);
        }
        log.info("[blade-workflow] 审核自定义接口动作源码. id={}, key={}, approve={}, version={}, ok={}",
            id, action.getActionKey(), approve, nextVersion, ok);
        return ok;
    }

    @Override
    public List<WfCustomActionAudit> listAudit(Long actionId) {
        if (actionId == null) {
            return Collections.emptyList();
        }
        return auditMapper.selectList(Wrappers.<WfCustomActionAudit>lambdaQuery()
            .eq(WfCustomActionAudit::getActionId, actionId)
            .orderByDesc(WfCustomActionAudit::getCreateTime));
    }

    private static boolean isApproved(WfCustomAction action) {
        return action.getSourceStatus() == null
            || WorkflowConstant.SOURCE_STATUS_APPROVED.equals(action.getSourceStatus());
    }

    private static long baseVersion(WfCustomAction current, WfCustomAction byKey) {
        if (current != null) {
            return nvl0(current.getSourceVersion());
        }
        return byKey == null ? 0L : nvl0(byKey.getSourceVersion());
    }

    private static String nvl(String value) {
        return value == null ? "" : value;
    }

    private static long nvl0(Long value) {
        return value == null ? 0L : value;
    }

    /** 服务重启后按数据库源码恢复热加载类。 */
    private void restoreDynamicAction(WfCustomAction action) {
        DynamicActionSupport.CompiledSource compiled = DynamicActionSupport.compile(
            action.getClassName(), action.getSourceCode());
        DynamicActionSupport.install(compiled);
        log.info("[blade-workflow] 从数据库恢复在线源码动作. actionKey={}, className={}, hash={}",
            action.getActionKey(), action.getClassName(), compiled.sourceHash());
    }

    /** 校验类全名：可加载、有无参构造、实现 {@link IWfCustomAction} */
    private void validateClass(String className) {
        try {
            Class<?> clazz = DynamicActionSupport.loadClass(className);
            if (!IWfCustomAction.class.isAssignableFrom(clazz)) {
                throw new ServiceException("接口动作类必须实现 " + IWfCustomAction.class.getName() + "：" + className);
            }
            clazz.getDeclaredConstructor();
        } catch (ServiceException e) {
            throw e;
        } catch (ClassNotFoundException e) {
            throw new ServiceException("接口动作类文件不存在（须为类全名且已在 classpath 中）：" + className);
        } catch (NoSuchMethodException e) {
            throw new ServiceException("接口动作类缺少无参构造函数：" + className);
        }
    }

    /** 提交待审核源码后推送消息中心；通知失败不影响保存。 */
    private void pushAuditNotice(WfCustomAction action) {
        List<Long> userIds = dynamicProperties.getAuditorUserIds();
        if (userIds == null || userIds.isEmpty()) {
            return;
        }
        try {
            BladeUser user = AuthUtil.getUser();
            String operator = user == null ? "未知用户" : nvl(user.getUserName());
            NoticeSendDTO dto = new NoticeSendDTO();
            dto.setTenantId(action.getTenantId() == null
                ? WorkflowConstant.DEFAULT_TENANT_ID : action.getTenantId());
            dto.setUserIds(new ArrayList<>(userIds));
            dto.setContent("自定义接口动作【" + nvl(action.getActionName()) + " / " + nvl(action.getActionKey())
                + "】提交了待审核源码，提交人：" + operator + "，请在消息中心预览并审核");
            dto.setBizRefType(WorkflowConstant.BIZ_REF_TYPE_ACTION_AUDIT);
            dto.setBizRefId(String.valueOf(action.getId()));
            noticeClient.sendToUsers(dto);
            log.info("[blade-workflow] 源码审核通知已投递. id={}, key={}, users={}",
                action.getId(), action.getActionKey(), userIds);
        } catch (Exception e) {
            log.warn("[blade-workflow] 源码审核通知投递失败（忽略）. id={}, err={}", action.getId(), e.getMessage());
        }
    }

    /** 审核完成后回写消息中心的业务状态，通知卡片不再显示「待办」。 */
    private void markAuditNotice(WfCustomAction action, Integer state) {
        if (action == null || action.getId() == null) {
            return;
        }
        try {
            NoticeBizStateDTO dto = new NoticeBizStateDTO();
            dto.setTenantId(action.getTenantId() == null
                ? WorkflowConstant.DEFAULT_TENANT_ID : action.getTenantId());
            dto.setBizRefType(WorkflowConstant.BIZ_REF_TYPE_ACTION_AUDIT);
            dto.setBizRefId(String.valueOf(action.getId()));
            dto.setBizState(state);
            noticeClient.markBizState(dto);
        } catch (Exception e) {
            log.warn("[blade-workflow] 源码审核通知状态回写失败（忽略）. id={}, err={}", action.getId(), e.getMessage());
        }
    }

    /** 写审计日志：失败仅告警，不影响主流程（与编号业务日志同口径）。 */
    private void recordAudit(WfCustomAction action, String changeType, String sourceHash, String detail) {
        try {
            WfCustomActionAudit row = new WfCustomActionAudit();
            row.setId(IdWorker.getId());
            row.setActionId(action.getId());
            row.setActionKey(action.getActionKey());
            row.setActionName(action.getActionName());
            row.setClassName(action.getClassName());
            row.setSourceVersion(action.getSourceVersion());
            row.setSourceHash(sourceHash);
            row.setChangeType(changeType);
            row.setDetail(detail == null ? null : detail.substring(0, Math.min(detail.length(), 500)));
            row.setStatus(1);
            row.setIsDeleted(0);
            row.setCreateTime(new Date());
            BladeUser user = AuthUtil.getUser();
            if (user != null) {
                row.setOperatorId(user.getUserId());
                row.setOperatorName(user.getUserName());
                row.setTenantId(user.getTenantId());
                row.setCreateUser(user.getUserId());
            }
            auditMapper.insert(row);
        } catch (Exception e) {
            log.warn("[blade-workflow] 自定义动作审计写入失败. key={}, type={}, err={}",
                action.getActionKey(), changeType, e.getMessage());
        }
    }

    private static String sourceHash(String source) {
        if (source == null) {
            return null;
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b & 0xff));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }
}
