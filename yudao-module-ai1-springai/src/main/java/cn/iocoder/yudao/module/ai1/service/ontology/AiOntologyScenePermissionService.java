package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyClueDO;

import java.util.List;
import java.util.Map;

/**
 * 本体场景数据权限 Service
 *
 * <p>账号数据控制分三层：
 * 1）场景准入：账号角色须命中场景授权角色（场景 config.roleIds 或场景目录菜单的角色授权，超级管理员直通）；
 * 2）数据范围：场景 config.dataScope = ALL / DEPT / SELF，线索按承办人、承办部门、创建人/核查人过滤；
 * 3）操作校验：分办 / 核查 / 处置等动作须对该线索具备可见性。</p>
 *
 * @author yudao
 */
public interface AiOntologyScenePermissionService {

    /** 当前登录账号（不含场景校验） */
    SceneAccess current();

    /** 校验并返回当前账号在指定本体场景下的访问上下文 */
    SceneAccess requireAccess(Long ontologyId);

    /** 仅超级管理员可执行（场景管理类操作） */
    SceneAccess requireSuperAdmin();

    /** 按账号可见性过滤场景列表 */
    List<Map<String, Object>> visibleApps(List<Map<String, Object>> apps);

    /** 线索是否对当前账号可见 */
    boolean canSeeClue(SceneAccess access, AiOntologyClueDO clue);

    /** 校验线索可见性，不可见时抛出拒绝访问异常 */
    void requireClue(SceneAccess access, AiOntologyClueDO clue);

    /** 过滤账号可见线索 */
    List<AiOntologyClueDO> filterClues(SceneAccess access, List<AiOntologyClueDO> clues);

    /** 数据范围口径说明，如：全部数据 / 本部门数据 / 仅本人数据 */
    String scopeLabel(SceneAccess access);

    /** 解析指定系统用户（用于线索分办），返回 username / nickname / deptId / deptName */
    java.util.Map<String, Object> describeUser(Long userId);

    /** 可分办的启用账号列表（id / username / nickname / deptId / deptName） */
    java.util.List<java.util.Map<String, Object>> assignableUsers(SceneAccess access);

    /** 场景访问上下文 */
    class SceneAccess {
        public Long userId;
        public String username = "";
        public String nickname = "";
        public Long deptId;
        public String deptName = "";
        public boolean superAdmin;
        public java.util.Set<Long> roleIds = new java.util.HashSet<>();
        public java.util.Set<String> roleCodes = new java.util.HashSet<>();
        public Long sceneAppId;
        public String sceneCode = "";
        public String sceneName = "";
        /** ALL / DEPT / SELF */
        public String dataScope = "ALL";
        /** 是否无限制（超管或 dataScope=ALL） */
        public boolean unrestricted() {
            return superAdmin || "ALL".equals(dataScope);
        }
    }

    /** 场景访问被拒绝（控制器映射为 403 业务码） */
    class SceneAccessDeniedException extends RuntimeException {
        public SceneAccessDeniedException(String message) {
            super(message);
        }
    }
}
