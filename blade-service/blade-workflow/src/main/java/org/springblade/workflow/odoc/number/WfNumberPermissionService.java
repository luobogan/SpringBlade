package org.springblade.workflow.odoc.number;

import lombok.extern.slf4j.Slf4j;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.core.secure.BladeUser;
import org.springblade.core.secure.utils.AuthUtil;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 流程编号维护权限：对齐 E9 四级 operateLevel。
 *
 * <p>-1 无权限 / 0 查看 / 1 编辑 / 2 完全控制。仅「编号维护」入口显式传 maintenance=true
 * 时才校验，避免影响设计器内编号配置与普通表单侧取号。</p>
 */
@Slf4j
@Component
public class WfNumberPermissionService {

    public static final String START_CODE = "StartCode:Maintenance";
    public static final String RESERVED_CODE = "ReservedCode:Maintenance";
    public static final String FLOWCODE_ALL = "FLOWCODE:All";

    private static final String ROLE_ADMIN = "administrator";
    private static final String ROLE_WORKFLOW = "workflow";
    private static final String ROLE_ID_ADMIN = "4000000002";
    private static final String ROLE_ID_WORKFLOW = "4000000001";

    /** 返回当前用户对三类权限的操作级别。 */
    public Map<String, Integer> levels() {
        Map<String, Integer> result = new LinkedHashMap<>();
        result.put(START_CODE, level(START_CODE));
        result.put(RESERVED_CODE, level(RESERVED_CODE));
        result.put(FLOWCODE_ALL, level(FLOWCODE_ALL));
        return result;
    }

    public int level(String permission) {
        BladeUser user = AuthUtil.getUser();
        if (user == null) {
            return -1;
        }
        boolean admin = hasToken(user.getRoleName(), ROLE_ADMIN) || hasToken(user.getRoleId(), ROLE_ID_ADMIN);
        boolean workflow = hasToken(user.getRoleName(), ROLE_WORKFLOW) || hasToken(user.getRoleId(), ROLE_ID_WORKFLOW);
        if (FLOWCODE_ALL.equals(permission)) {
            return admin ? 2 : -1;
        }
        if (admin) {
            return 2;
        }
        return workflow ? 1 : -1;
    }

    public void requireView(String permission) {
        if (level(permission) < 0) {
            throw new ServiceException("无编号维护查看权限：" + permission);
        }
    }

    public void requireEdit(String permission) {
        if (level(permission) < 1) {
            throw new ServiceException("无编号维护编辑权限：" + permission);
        }
    }

    private boolean hasToken(String raw, String token) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        for (String part : raw.split("[,，\\s]+")) {
            if (token.equalsIgnoreCase(part)) {
                return true;
            }
        }
        return false;
    }
}
