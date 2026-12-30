package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyClueDO;
import cn.iocoder.yudao.module.system.api.dept.DeptApi;
import cn.iocoder.yudao.module.system.api.dept.dto.DeptRespDTO;
import cn.iocoder.yudao.module.system.api.permission.PermissionApi;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 本体场景数据权限 Service 实现
 *
 * @author yudao
 */
@Service
@Slf4j
public class AiOntologyScenePermissionServiceImpl implements AiOntologyScenePermissionService {

    private static final String SUPER_ADMIN_CODE = "super_admin";

    @Resource
    private DataSource dataSource;
    @Resource
    private AdminUserApi adminUserApi;
    @Resource
    private DeptApi deptApi;
    @Resource
    private PermissionApi permissionApi;

    @Override
    public SceneAccess current() {
        Long userId = SecurityFrameworkUtils.getLoginUserId();
        if (userId == null) {
            throw new SceneAccessDeniedException("未登录，无法访问场景数据");
        }
        SceneAccess a = new SceneAccess();
        a.userId = userId;
        AdminUserRespDTO user = null;
        try {
            user = adminUserApi.getUser(userId);
        } catch (Exception ex) {
            log.warn("[ontology-scene] 获取登录用户失败 userId={} msg={}", userId, ex.getMessage());
        }
        if (user != null) {
            a.username = user.getUsername() == null ? "" : user.getUsername();
            a.nickname = user.getNickname() == null ? "" : user.getNickname();
            a.deptId = user.getDeptId();
            if (a.deptId != null) {
                try {
                    DeptRespDTO dept = deptApi.getDept(a.deptId);
                    if (dept != null && dept.getName() != null) a.deptName = dept.getName();
                } catch (Exception ignore) { }
            }
        }
        if (a.username.isEmpty()) a.username = "user-" + userId;
        try {
            List<Long> roleIds = queryRoleIds(userId);
            a.roleIds.addAll(roleIds);
        } catch (Exception ex) {
            log.warn("[ontology-scene] 查询账号角色失败 userId={} msg={}", userId, ex.getMessage());
        }
        try {
            Set<String> codes = permissionApi.getEnabledUserRoleCodeList(userId);
            if (codes != null) {
                a.roleCodes.addAll(codes);
                if (codes.contains(SUPER_ADMIN_CODE)) a.superAdmin = true;
            }
        } catch (Exception ex) {
            log.warn("[ontology-scene] 查询账号角色编码失败 userId={} msg={}", userId, ex.getMessage());
        }
        return a;
    }

    @Override
    public SceneAccess requireAccess(Long ontologyId) {
        SceneAccess a = current();
        if (ontologyId == null) {
            if (!a.superAdmin) a.dataScope = "SELF";
            return a;
        }
        Map<String, Object> scene = sceneByOntology(ontologyId);
        if (scene == null) {
            // 未绑定场景应用的本体（如建模页）：仅超级管理员可调用场景业务数据接口
            if (!a.superAdmin) {
                throw new SceneAccessDeniedException("该本体未绑定场景应用，仅超级管理员可访问");
            }
            return a;
        }
        a.sceneAppId = longVal(scene.get("id"));
        a.sceneCode = str(scene.get("code"));
        a.sceneName = str(scene.get("name"));
        JSONObject config = parseObject(scene.get("config"));
        a.dataScope = normalizeScope(config == null ? null : config.getStr("dataScope"));
        if (a.superAdmin) {
            return a;
        }
        Set<Long> allowed = allowedRoleIds(scene, config);
        if (!allowed.isEmpty()) {
            boolean hit = a.roleIds.stream().anyMatch(allowed::contains);
            if (!hit) {
                throw new SceneAccessDeniedException("当前账号无权访问场景「" + a.sceneName + "」的数据");
            }
        }
        return a;
    }

    @Override
    public SceneAccess requireSuperAdmin() {
        SceneAccess a = current();
        if (!a.superAdmin) {
            throw new SceneAccessDeniedException("仅超级管理员可执行场景配置管理操作");
        }
        return a;
    }

    @Override
    public List<Map<String, Object>> visibleApps(List<Map<String, Object>> apps) {
        if (apps == null) return Collections.emptyList();
        SceneAccess a;
        try {
            a = current();
        } catch (Exception ex) {
            return Collections.emptyList();
        }
        if (a.superAdmin) return apps;
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> app : apps) {
            Set<Long> allowed = allowedRoleIds(app, parseObject(app.get("config")));
            if (allowed.isEmpty() || a.roleIds.stream().anyMatch(allowed::contains)) {
                out.add(app);
            }
        }
        return out;
    }

    @Override
    public boolean canSeeClue(SceneAccess a, AiOntologyClueDO clue) {
        if (clue == null) return false;
        if (a == null || a.unrestricted()) return true;
        boolean own = eq(a.username, clue.getAssignee()) || eq(a.nickname, clue.getAssigneeName())
                || eq(String.valueOf(a.userId), clue.getCreator()) || eq(a.username, clue.getCreator())
                || eq(a.username, clue.getCheckUser());
        if (own) return true;
        if ("DEPT".equals(a.dataScope)) {
            return a.deptId != null && a.deptId.equals(clue.getAssigneeDeptId());
        }
        return false;
    }

    @Override
    public void requireClue(SceneAccess a, AiOntologyClueDO clue) {
        if (!canSeeClue(a, clue)) {
            throw new SceneAccessDeniedException("当前账号无权访问该线索的数据");
        }
    }

    @Override
    public List<AiOntologyClueDO> filterClues(SceneAccess a, List<AiOntologyClueDO> clues) {
        if (clues == null) return Collections.emptyList();
        if (a == null || a.unrestricted()) return clues;
        return clues.stream().filter(c -> canSeeClue(a, c)).collect(Collectors.toList());
    }

    @Override
    public String scopeLabel(SceneAccess a) {
        if (a == null) return "未登录";
        if (a.superAdmin) return "超级管理员（全部数据）";
        if ("DEPT".equals(a.dataScope)) {
            return "本部门数据" + (a.deptName == null || a.deptName.isEmpty() ? "" : "（" + a.deptName + "）");
        }
        if ("SELF".equals(a.dataScope)) return "仅本人数据";
        return "全部数据";
    }

    @Override
    public Map<String, Object> describeUser(Long userId) {
        if (userId == null) throw new IllegalArgumentException("请选择承办人");
        AdminUserRespDTO user;
        try {
            user = adminUserApi.getUser(userId);
        } catch (Exception ex) {
            user = null;
        }
        if (user == null) throw new IllegalArgumentException("承办人不存在或已停用：" + userId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("userId", user.getId());
        m.put("username", user.getUsername() == null ? "" : user.getUsername());
        m.put("nickname", user.getNickname() == null ? "" : user.getNickname());
        m.put("deptId", user.getDeptId());
        String deptName = "";
        if (user.getDeptId() != null) {
            try {
                DeptRespDTO dept = deptApi.getDept(user.getDeptId());
                if (dept != null && dept.getName() != null) deptName = dept.getName();
            } catch (Exception ignore) { }
        }
        m.put("deptName", deptName);
        return m;
    }

    @Override
    public List<Map<String, Object>> assignableUsers(SceneAccess access) {
        if (access == null) throw new SceneAccessDeniedException("未登录");
        boolean onlyDept = "DEPT".equals(access.dataScope) && !access.superAdmin && access.deptId != null;
        String sql = "SELECT u.id, u.username, u.nickname, u.dept_id, d.name AS dept_name "
                + "FROM system_users u LEFT JOIN system_dept d ON d.id = u.dept_id AND d.deleted = 0 "
                + "WHERE u.deleted = 0 AND u.status = 0"
                + (onlyDept ? " AND u.dept_id = ?" : "")
                + " ORDER BY u.id LIMIT 300";
        List<Map<String, Object>> out = new ArrayList<>();
        try (Connection c = dataSource.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            if (onlyDept) ps.setLong(1, access.deptId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", rs.getLong("id"));
                    m.put("userId", rs.getLong("id"));
                    m.put("username", rs.getString("username"));
                    m.put("nickname", rs.getString("nickname"));
                    m.put("deptId", rs.getObject("dept_id") == null ? null : rs.getLong("dept_id"));
                    m.put("deptName", rs.getString("dept_name") == null ? "" : rs.getString("dept_name"));
                    out.add(m);
                }
            }
        } catch (Exception ex) {
            log.warn("[ontology-scene] 查询可分办账号失败 msg={}", ex.getMessage());
        }
        return out;
    }

    // ==================== 内部方法 ====================

    public static String normalizeScope(String raw) {
        if (raw == null) return "ALL";
        String s = raw.trim().toUpperCase(Locale.ROOT);
        return ("DEPT".equals(s) || "SELF".equals(s)) ? s : "ALL";
    }

    private Set<Long> allowedRoleIds(Map<String, Object> app, JSONObject config) {
        Set<Long> allowed = new HashSet<>();
        if (config != null) {
            JSONArray arr = config.getJSONArray("roleIds");
            if (arr != null) {
                for (Object o : arr) {
                    try {
                        allowed.add(Long.valueOf(String.valueOf(o)));
                    } catch (Exception ignore) { }
                }
            }
        }
        if (allowed.isEmpty()) {
            long menuId = longVal(app.get("menu_id"));
            if (menuId > 0) {
                try {
                    allowed.addAll(queryMenuRoleIds(menuId));
                } catch (Exception ex) {
                    log.warn("[ontology-scene] 查询菜单角色授权失败 menuId={} msg={}", menuId, ex.getMessage());
                }
            }
        }
        return allowed;
    }

    private Map<String, Object> sceneByOntology(Long ontologyId) {
        String sql = "SELECT id, code, name, ontology_id, menu_id, config FROM ai1_ontology_scene_app "
                + "WHERE ontology_id = ? AND deleted = 0 ORDER BY id LIMIT 1";
        try (Connection c = dataSource.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, ontologyId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", rs.getLong("id"));
                m.put("code", rs.getString("code"));
                m.put("name", rs.getString("name"));
                m.put("ontology_id", rs.getLong("ontology_id"));
                m.put("menu_id", rs.getLong("menu_id"));
                m.put("config", rs.getString("config"));
                return m;
            }
        } catch (Exception ex) {
            log.warn("[ontology-scene] 读取场景配置失败 ontologyId={} msg={}", ontologyId, ex.getMessage());
            return null;
        }
    }

    private List<Long> queryRoleIds(Long userId) throws Exception {
        List<Long> list = new ArrayList<>();
        try (Connection c = dataSource.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT role_id FROM system_user_role WHERE user_id = ? AND deleted = 0")) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(rs.getLong(1));
            }
        }
        return list;
    }

    private Set<Long> queryMenuRoleIds(Long menuId) throws Exception {
        Set<Long> set = new HashSet<>();
        try (Connection c = dataSource.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT DISTINCT role_id FROM system_role_menu WHERE menu_id = ? AND deleted = 0")) {
            ps.setLong(1, menuId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) set.add(rs.getLong(1));
            }
        }
        return set;
    }

    private static JSONObject parseObject(Object raw) {
        if (raw == null) return null;
        try {
            if (raw instanceof JSONObject) return (JSONObject) raw;
            String s = String.valueOf(raw).trim();
            if (s.isEmpty() || !s.startsWith("{")) return null;
            return JSONUtil.parseObj(s);
        } catch (Exception ex) {
            return null;
        }
    }

    private static boolean eq(String a, String b) {
        return a != null && !a.isEmpty() && a.equals(b);
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    private static long longVal(Object v) {
        if (v == null) return 0L;
        try {
            return Long.parseLong(String.valueOf(v));
        } catch (Exception ex) {
            return 0L;
        }
    }
}
