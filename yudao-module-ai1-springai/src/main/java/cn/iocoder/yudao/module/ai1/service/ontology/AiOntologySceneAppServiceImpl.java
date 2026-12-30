package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 本体应用场景 Service 实现
 *
 * <p>采用「模板复制」而非 SQL 种子重放：以来源本体为模板，在单事务内把模式层、实例层、
 * 规则层逐表复制并对所有外键引用做 ID 重映射，再生成一套独立菜单（component_name 全局唯一，
 * 避免 vue-router 同名路由覆盖）并授权；场景元数据落在 ai1_ontology_scene_app。</p>
 *
 * @author yudao
 */
@Service
public class AiOntologySceneAppServiceImpl implements AiOntologySceneAppService {

    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** 场景页面清单：path / 名称 / 图标 / 组件 / 权限 */
    private static final String[][] PAGES = {
            {"dashboard", "监督驾驶舱", "ep:data-board", "ai1/ontology/scene/dashboard/index", "ai1:ontology:data:query"},
            {"clue", "风险线索", "ep:warning", "ai1/ontology/scene/clue/index", "ai1:ontology:data:query"},
            {"rule", "监督规则库", "ep:document", "ai1/ontology/scene/rule/index", "ai1:ontology:query"},
            {"chain", "项目全链路", "ep:connection", "ai1/ontology/scene/chain/index", "ai1:ontology:data:query"},
            {"cq", "能力问题", "ep:chat-dot-round", "ai1/ontology/scene/cq/index", "ai1:ontology:qa:ask"},
            {"data", "数据构建", "ep:setting", "ai1/ontology/scene/data/index", "ai1:ontology:data:query"}
    };

    /** 参与本体清除/复制的表（全部含 ontology_id） */
    private static final String[] ONTOLOGY_TABLES = {
            "ai1_ontology_object_type", "ai1_ontology_property", "ai1_ontology_link_type",
            "ai1_ontology_enum", "ai1_ontology_enum_value", "ai1_ontology_term",
            "ai1_ontology_object", "ai1_ontology_link", "ai1_ontology_rule", "ai1_ontology_cq",
            "ai1_ontology_clue", "ai1_ontology_build_log", "ai1_ontology_version",
            "ai1_ontology_qa_log", "ai1_ontology_extract_task", "ai1_ontology_mapping",
            "ai1_ontology_clue_action", "ai1_ontology_rule_version", "ai1_ontology_rule_run",
            "ai1_ontology_extract_log"
    };

    @Resource
    private DataSource dataSource;

    @Resource
    private AiOntologyScenePermissionService scenePermissionService;

    private volatile boolean tableReady = false;

    // ==================== 对外接口 ====================

    @Override
    public List<Map<String, Object>> list() {
        ensureTable();
        ensureTemplate();
        List<Map<String, Object>> apps = queryRows("SELECT * FROM ai1_ontology_scene_app WHERE deleted = 0 ORDER BY sort, id");
        try (Connection c = dataSource.getConnection()) {
            for (Map<String, Object> a : apps) {
                long ontologyId = longVal(a.get("ontology_id"));
                a.put("ontologyId", ontologyId);
                a.put("appId", a.get("id"));
                a.put("basePath", basePath(c, a));
                a.put("mountName", menuName(c, longVal(a.get("mount_menu_id"))));
                a.put("pages", configObj(a).getJSONArray("pages"));
                a.put("copyOptions", configObj(a).getJSONObject("copyOptions"));
                a.put("copyMode", copyModeOf(configObj(a)));
                a.put("counts", counts(c, ontologyId));
                a.put("menuCount", jdbcOne(c, "SELECT COUNT(*) FROM system_menu WHERE parent_id = "
                        + longVal(a.get("menu_id")) + " AND deleted = 0"));
                // 以场景目录菜单的现有授权为准，供前端下拉回显
                List<Long> roleIds = new ArrayList<>();
                for (Map<String, Object> g : queryRows(c, "SELECT DISTINCT role_id FROM system_role_menu WHERE menu_id = "
                        + longVal(a.get("menu_id")) + " AND deleted = 0 ORDER BY role_id")) {
                    roleIds.add(longVal(g.get("role_id")));
                }
                a.put("roleIds", roleIds);
                a.put("dataScope", AiOntologyScenePermissionServiceImpl.normalizeScope(configObj(a).getStr("dataScope")));
                a.put("ruleAutoRun", configObj(a).getJSONObject("ruleAutoRun"));
            }
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
        return scenePermissionService.visibleApps(apps);
    }

    @Override
    public Map<String, Object> get(Long id) {
        ensureTable();
        List<Map<String, Object>> apps = list();
        for (Map<String, Object> a : apps) {
            if (Objects.equals(String.valueOf(a.get("id")), String.valueOf(id))) return a;
        }
        return Collections.emptyMap();
    }

    @Override
    public Map<String, Object> resolveByPath(String path) {
        if (path == null || path.isEmpty()) return Collections.emptyMap();
        String normalized = path.split("\\?")[0];
        Map<String, Object> best = Collections.emptyMap();
        int bestLen = -1;
        for (Map<String, Object> a : list()) {
            String base = String.valueOf(a.getOrDefault("basePath", ""));
            if (base.isEmpty()) continue;
            if ((normalized.equals(base) || normalized.startsWith(base + "/")) && base.length() > bestLen) {
                best = a;
                bestLen = base.length();
            }
        }
        return best;
    }

    @Override
    public List<Map<String, Object>> mountOptions() {
        ensureTable();
        List<Map<String, Object>> rows = queryRows(
                "SELECT id, name, parent_id, type, path, icon FROM system_menu "
                        + "WHERE deleted = 0 AND type = 1 AND status = 0 ORDER BY parent_id, sort, id");
        Map<Long, String> nameById = new HashMap<>();
        for (Map<String, Object> r : rows) nameById.put(longVal(r.get("id")), String.valueOf(r.get("name")));
        try (Connection c = dataSource.getConnection()) {
            for (Map<String, Object> r : rows) {
                long parent = longVal(r.get("parent_id"));
                String full = nameById.containsKey(parent)
                        ? nameById.get(parent) + " / " + r.get("name") : String.valueOf(r.get("name"));
                r.put("label", full);
                r.put("value", r.get("id"));
                r.put("basePath", menuPath(c, longVal(r.get("id")), true));
            }
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
        return rows;
    }

    @Override
    public Map<String, Object> meta() {
        ensureTable();
        ensureTemplate();
        Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> pages = new ArrayList<>();
        for (String[] p : PAGES) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", p[0]);
            m.put("name", p[1]);
            m.put("icon", p[2]);
            m.put("component", p[3]);
            m.put("permission", p[4]);
            pages.add(m);
        }
        out.put("pages", pages);
        out.put("copyModes", Arrays.asList(
                opt("structure", "仅复制整体结构（场景骨架 / 菜单 / 配置，不含建模与实例内容）", true),
                opt("custom", "自定义内容复制（按模式层 / 规则层 / 实例层选择）", false)));
        out.put("copyOptions", Arrays.asList(
                opt("schema", "模式层（对象类型 / 属性 / 关系类型 / 枚举 / 术语）", true),
                opt("rules", "规则层（监督规则 / 能力问题）", true),
                opt("instances", "实例层（实例对象 / 关系三元组）", true)));
        List<Map<String, Object>> templates = new ArrayList<>();
        for (Map<String, Object> a : list()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", a.get("code"));
            m.put("name", a.get("name"));
            m.put("ontologyId", a.get("ontologyId"));
            m.put("counts", a.get("counts"));
            templates.add(m);
        }
        out.put("templates", templates);
        return out;
    }

    private Map<String, Object> opt(String code, String name, boolean def) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("name", name);
        m.put("defaultValue", def);
        return m;
    }

    @Override
    public Map<String, Object> copy(Map<String, Object> req) {
        ensureTable();
        ensureTemplate();
        String code = str(req.get("code"));
        String name = str(req.get("name"));
        String sourceCode = str(req.get("sourceCode"));
        if (sourceCode.isEmpty()) sourceCode = "bid";
        if (!code.matches("[a-z][a-z0-9_-]{1,31}")) {
            throw new IllegalArgumentException("场景编码需为小写字母开头、2-32 位字母数字/下划线/中划线");
        }
        if (name.isEmpty()) throw new IllegalArgumentException("场景名称不能为空");
        long mountMenuId = longVal(req.get("mountMenuId"), 791L);
        List<String> pages = strList(req.get("pages"));
        if (pages.isEmpty()) pages = defaultPages();
        // structure = 仅复制整体结构（默认）；custom = 按层复制内容
        String copyMode = copyMode(req);
        Map<String, Boolean> options = optionsForMode(req.get("copyOptions"), copyMode);
        String roleIds = roleIdsStr(req.get("roleIds"));

        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try {
                if (jdbcOne(c, "SELECT COUNT(*) FROM ai1_ontology_scene_app WHERE code = '" + esc(code) + "' AND deleted = 0") > 0) {
                    throw new IllegalArgumentException("场景编码已存在：" + code);
                }
                if (jdbcOne(c, "SELECT COUNT(*) FROM system_menu WHERE parent_id = " + mountMenuId
                        + " AND path = '" + esc(code) + "' AND deleted = 0") > 0) {
                    throw new IllegalArgumentException("挂载目录下已存在同名路由：" + code);
                }
                if (jdbcOne(c, "SELECT COUNT(*) FROM system_menu WHERE id = " + mountMenuId + " AND type = 1 AND deleted = 0") == 0) {
                    throw new IllegalArgumentException("挂载目录不存在或不是目录类型");
                }
                Map<String, Object> src = appByCode(c, sourceCode);
                if (src.isEmpty()) throw new IllegalArgumentException("来源场景不存在：" + sourceCode);
                long srcOntologyId = longVal(src.get("ontology_id"));

                long newOntologyId = nextId(c, "ai1_ontology");
                createOntology(c, newOntologyId, req, code, srcOntologyId);
                Map<String, Object> copied = cloneOntology(c, srcOntologyId, newOntologyId, options);

                long appId = nextId(c, "ai1_ontology_scene_app");
                long menuId = createMenus(c, req, code, name, mountMenuId, pages, roleIds);
                JSONObject config = new JSONObject();
                config.set("pages", new JSONArray(pages));
                config.set("copyMode", copyMode);
                config.set("copyOptions", new JSONObject(options));
                config.set("roleIds", new JSONArray(parseRoleIds(roleIds)));
                config.set("theme", str(req.get("color")).isEmpty() ? "#F56C6C" : str(req.get("color")));
                config.set("dataScope", AiOntologyScenePermissionServiceImpl.normalizeScope(str(req.get("dataScope"))));
                if (req.get("ruleAutoRun") != null) {
                    config.set("ruleAutoRun", toJsonObject(req.get("ruleAutoRun")));
                }

                String now = now();
                exec(c, "INSERT INTO ai1_ontology_scene_app "
                                + "(id, code, name, ontology_id, source_code, mount_menu_id, menu_id, icon, color, "
                                + " domain, description, config, is_template, status, sort, creator, create_time, updater, update_time, deleted) "
                                + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,0,?,?,'1',?,'1',?,b'0')",
                        appId, code, name, newOntologyId, sourceCode, mountMenuId, menuId,
                        str(req.get("icon")).isEmpty() ? "ep:aim" : str(req.get("icon")),
                        str(req.get("color")).isEmpty() ? "#F56C6C" : str(req.get("color")),
                        str(req.get("domain")), str(req.get("description")), config.toString(),
                        longVal(req.get("status"), 0L), longVal(req.get("sort"), 30L), now, now);
                logBuild(c, newOntologyId, "COPY", "SUCCESS",
                        "以「" + str(src.get("name")) + "」为模板" + ("structure".equals(copyMode)
                                ? "仅复制整体结构（不含建模与实例内容）初始化场景「" + name + "」"
                                : "按内容层复制初始化场景「" + name + "」"), copied);
                c.commit();
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("id", appId);
                out.put("code", code);
                out.put("name", name);
                out.put("ontologyId", newOntologyId);
                out.put("menuId", menuId);
                out.put("pageCount", pages.size());
                out.put("copyMode", copyMode);
                out.put("structureOnly", "structure".equals(copyMode));
                out.put("copied", copied);
                return out;
            } catch (Exception ex) {
                c.rollback();
                throw ex instanceof IllegalArgumentException ? (IllegalArgumentException) ex : new RuntimeException(ex);
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public Map<String, Object> update(Map<String, Object> req) {
        ensureTable();
        long id = longVal(req.get("id"));
        if (id == 0) throw new IllegalArgumentException("缺少场景 id");
        Map<String, Object> app = get(id);
        if (app.isEmpty()) throw new IllegalArgumentException("场景不存在");
        if (longVal(app.get("is_template")) != 0) {
            // 模板场景只允许改展示信息，不允许改挂载目录、页面与角色授权，防止破坏既有路由
            req.remove("mountMenuId");
            req.remove("pages");
            req.remove("roleIds");
            req.remove("copyMode");
            req.remove("copyOptions");
        }
        String roleIds = req.containsKey("roleIds") ? roleIdsStr(req.get("roleIds")) : roleIdsStr(app.get("roleIds"));
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try {
                String name = req.containsKey("name") ? str(req.get("name")) : str(app.get("name"));
                String icon = req.containsKey("icon") ? str(req.get("icon")) : str(app.get("icon"));
                String color = req.containsKey("color") ? str(req.get("color")) : str(app.get("color"));
                String domain = req.containsKey("domain") ? str(req.get("domain")) : str(app.get("domain"));
                String desc = req.containsKey("description") ? str(req.get("description")) : str(app.get("description"));
                long status = req.containsKey("status") ? longVal(req.get("status")) : longVal(app.get("status"));
                long mount = req.containsKey("mountMenuId") ? longVal(req.get("mountMenuId")) : longVal(app.get("mount_menu_id"));
                if (req.containsKey("mountMenuId") && jdbcOne(c, "SELECT COUNT(*) FROM system_menu WHERE id = "
                        + mount + " AND type = 1 AND deleted = 0") == 0) {
                    throw new IllegalArgumentException("挂载目录不存在或不是目录类型");
                }
                long menuId = longVal(app.get("menu_id"));
                exec(c, "UPDATE system_menu SET name = ?, icon = ?, parent_id = ?, status = ?, update_time = ? WHERE id = ?",
                        name, icon, mount, status, now(), menuId);
                exec(c, "UPDATE ai1_ontology SET name = ?, icon = ?, color = ?, domain = ?, description = ?, "
                                + "status = ?, update_time = ? WHERE id = ?",
                        name, icon, color, domain, desc, status, now(), longVal(app.get("ontology_id")));

                JSONObject config = configObj(app);
                if (req.containsKey("pages")) {
                    List<String> pages = strList(req.get("pages"));
                    config.set("pages", new JSONArray(pages));
                    syncPageMenus(c, menuId, str(app.get("code")), pages, roleIds);
                }
                if (req.containsKey("roleIds")) {
                    // 角色变更需覆盖场景目录与全部已有页面，而非只影响新增页面
                    syncRoleGrant(c, menuId, roleIds);
                    config.set("roleIds", new JSONArray(parseRoleIds(roleIds)));
                }
                if (req.containsKey("color")) config.set("theme", color);
                // 数据权限：ALL 全部 / DEPT 本部门 / SELF 仅本人（作用于线索与驾驶舱统计）
                if (req.containsKey("dataScope")) {
                    config.set("dataScope", AiOntologyScenePermissionServiceImpl.normalizeScope(str(req.get("dataScope"))));
                }
                // 定时执行配置：{enabled, cron}
                if (req.containsKey("ruleAutoRun")) {
                    Object rawAuto = req.get("ruleAutoRun");
                    if (rawAuto == null || JSONUtil.parseObj(rawAuto).isEmpty()) {
                        config.remove("ruleAutoRun");
                    } else {
                        config.set("ruleAutoRun", toJsonObject(rawAuto));
                    }
                }
                if (req.containsKey("copyMode") || req.containsKey("copyOptions")) {
                    String mode = req.containsKey("copyMode") ? copyMode(req) : copyModeOf(config);
                    Object raw = req.containsKey("copyOptions") ? req.get("copyOptions") : config.get("copyOptions");
                    config.set("copyMode", mode);
                    config.set("copyOptions", new JSONObject(optionsForMode(raw, mode)));
                }
                exec(c, "UPDATE ai1_ontology_scene_app SET name = ?, icon = ?, color = ?, domain = ?, description = ?, "
                                + "mount_menu_id = ?, config = ?, status = ?, sort = ?, update_time = ? WHERE id = ?",
                        name, icon, color, domain, desc, mount, config.toString(), status,
                        req.containsKey("sort") ? longVal(req.get("sort")) : longVal(app.get("sort")), now(), id);
                c.commit();
                return get(id);
            } catch (Exception ex) {
                c.rollback();
                throw ex instanceof IllegalArgumentException ? (IllegalArgumentException) ex : new RuntimeException(ex);
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public Boolean delete(Long id) {
        ensureTable();
        Map<String, Object> app = get(id);
        if (app.isEmpty()) throw new IllegalArgumentException("场景不存在");
        if (longVal(app.get("is_template")) != 0) throw new IllegalArgumentException("模板场景不可删除");
        long ontologyId = longVal(app.get("ontology_id"));
        long menuId = longVal(app.get("menu_id"));
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try {
                purgeOntology(c, ontologyId);
                List<Map<String, Object>> children = queryRows(c,
                        "SELECT id FROM system_menu WHERE parent_id = " + menuId + " AND deleted = 0");
                for (Map<String, Object> ch : children) {
                    long mid = longVal(ch.get("id"));
                    exec(c, "DELETE FROM system_role_menu WHERE menu_id = " + mid);
                    exec(c, "DELETE FROM system_menu WHERE id = " + mid);
                }
                exec(c, "DELETE FROM system_role_menu WHERE menu_id = " + menuId);
                exec(c, "DELETE FROM system_menu WHERE id = " + menuId);
                exec(c, "DELETE FROM ai1_ontology_scene_app WHERE id = " + id);
                c.commit();
                return true;
            } catch (Exception ex) {
                c.rollback();
                throw new RuntimeException(ex);
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public Map<String, Object> rebuild(Long ontologyId) {
        ensureTable();
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try {
                List<Map<String, Object>> apps = queryRows(c,
                        "SELECT * FROM ai1_ontology_scene_app WHERE ontology_id = " + ontologyId + " AND deleted = 0");
                if (apps.isEmpty()) throw new IllegalArgumentException("该本体未绑定场景应用，无法重建");
                Map<String, Object> app = apps.get(0);
                if (longVal(app.get("is_template")) != 0) {
                    throw new IllegalArgumentException("模板场景请使用种子数据构建接口 /scene/data/build");
                }
                Map<String, Object> src = appByCode(c, str(app.get("source_code")));
                if (src.isEmpty()) throw new IllegalArgumentException("来源场景已不存在，无法重建");
                purgeOntology(c, ontologyId);
                // purgeOntology 会删掉本体行，这里恢复一条壳
                createOntology(c, ontologyId, app, str(app.get("code")), longVal(src.get("ontology_id")));
                String mode = copyModeOf(configObj(app));
                Map<String, Boolean> opts = optionsForMode(configObj(app).getJSONObject("copyOptions"), mode);
                Map<String, Object> copied = cloneOntology(c, longVal(src.get("ontology_id")), ontologyId, opts);
                logBuild(c, ontologyId, "REBUILD", "SUCCESS",
                        "按来源场景「" + str(src.get("name")) + "」"
                                + ("structure".equals(mode) ? "仅复制整体结构重新初始化" : "按内容层重新复制初始化"), copied);
                c.commit();
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("ontologyId", ontologyId);
                out.put("sourceCode", app.get("source_code"));
                out.put("copyMode", mode);
                out.put("copied", copied);
                return out;
            } catch (Exception ex) {
                c.rollback();
                throw ex instanceof IllegalArgumentException ? (IllegalArgumentException) ex : new RuntimeException(ex);
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public Map<String, Object> bindOntology(Long appId, Long ontologyId) {
        ensureTable();
        if (appId == null || ontologyId == null) throw new IllegalArgumentException("appId 与 ontologyId 不能为空");
        Map<String, Object> app = get(appId);
        if (app.isEmpty()) throw new IllegalArgumentException("场景不存在");
        if (longVal(app.get("is_template")) != 0) {
            throw new IllegalArgumentException("模板场景不支持更换绑定主题");
        }
        if (longVal(app.get("ontology_id")) == ontologyId) return app;
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try {
                if (jdbcOne(c, "SELECT COUNT(*) FROM ai1_ontology WHERE id = " + ontologyId + " AND deleted = 0") == 0) {
                    throw new IllegalArgumentException("主题不存在或已删除：" + ontologyId);
                }
                List<Map<String, Object>> occupied = queryRows(c,
                        "SELECT name FROM ai1_ontology_scene_app WHERE ontology_id = " + ontologyId
                                + " AND deleted = 0 AND id <> " + appId);
                if (!occupied.isEmpty()) {
                    throw new IllegalArgumentException("该主题已绑定场景「" + str(occupied.get(0).get("name"))
                            + "」，请先解除或选择其他主题");
                }
                exec(c, "UPDATE ai1_ontology_scene_app SET ontology_id = ?, update_time = ? WHERE id = ?",
                        ontologyId, now(), appId);
                c.commit();
            } catch (Exception ex) {
                c.rollback();
                throw ex instanceof IllegalArgumentException ? (IllegalArgumentException) ex : new RuntimeException(ex);
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return get(appId);
    }

    // ==================== 复制核心 ====================

    /** 逐表复制本体数据并做 ID 重映射，返回各表复制行数 */
    private Map<String, Object> cloneOntology(Connection c, long src, long dst, Map<String, Boolean> options)
            throws SQLException {
        Map<String, Map<Long, Long>> maps = new HashMap<>();
        Map<String, Object> result = new LinkedHashMap<>();
        boolean schema = options.get("schema");
        boolean rules = options.get("rules");
        boolean instances = options.get("instances");
        if (schema) {
            maps.put("objectType", cloneTable(c, "ai1_ontology_object_type", src, dst, maps));
            maps.put("enum", cloneTable(c, "ai1_ontology_enum", src, dst, maps));
            cloneTable(c, "ai1_ontology_enum_value", src, dst, maps, ref("enum_id", "enum"));
            maps.put("property", cloneTable(c, "ai1_ontology_property", src, dst, maps,
                    ref("object_type_id", "objectType"), ref("enum_id", "enum"),
                    ref("ref_object_type_id", "objectType")));
            maps.put("linkType", cloneTable(c, "ai1_ontology_link_type", src, dst, maps,
                    ref("source_object_type_id", "objectType"), ref("target_object_type_id", "objectType")));
            cloneTable(c, "ai1_ontology_term", src, dst, maps,
                    ref("object_type_id", "objectType"), ref("property_id", "property"));
        }
        if (rules) {
            cloneTable(c, "ai1_ontology_rule", src, dst, maps, ref("object_type_id", "objectType"));
            cloneTable(c, "ai1_ontology_cq", src, dst, maps);
        }
        if (instances) {
            maps.put("object", cloneTable(c, "ai1_ontology_object", src, dst, maps,
                    ref("object_type_id", "objectType")));
            cloneTable(c, "ai1_ontology_link", src, dst, maps,
                    ref("link_type_id", "linkType"), ref("source_object_id", "object"),
                    ref("target_object_id", "object"));
        }
        for (Map.Entry<String, Map<Long, Long>> e : maps.entrySet()) result.put(e.getKey(), e.getValue().size());
        result.put("schema", schema);
        result.put("rules", rules);
        result.put("instances", instances);
        return result;
    }

    private static String[] ref(String column, String map) {
        return new String[]{column, map};
    }

    /**
     * 通用表复制：为源本体下每行分配新主键，按 refs 把引用列换成新 ID，
     * ontology_id 换成新本体，审计字段重置，其余列原样保留。
     */
    private Map<Long, Long> cloneTable(Connection c, String table, long src, long dst,
                                       Map<String, Map<Long, Long>> maps, String[]... refs) throws SQLException {
        Map<Long, Long> idMap = new LinkedHashMap<>();
        long nextId = nextId(c, table);
        Map<String, String> refCols = new HashMap<>();
        if (refs != null) for (String[] r : refs) refCols.put(r[0], r[1]);

        List<String> cols = new ArrayList<>();
        List<Object[]> values = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT * FROM " + table + " WHERE ontology_id = ? AND deleted = b'0' ORDER BY id")) {
            ps.setLong(1, src);
            try (ResultSet rs = ps.executeQuery()) {
                ResultSetMetaData md = rs.getMetaData();
                for (int i = 1; i <= md.getColumnCount(); i++) cols.add(md.getColumnLabel(i));
                while (rs.next()) {
                    long oldId = rs.getLong("id");
                    long newId = nextId++;
                    idMap.put(oldId, newId);
                    Object[] row = new Object[cols.size()];
                    for (int i = 0; i < cols.size(); i++) {
                        String col = cols.get(i);
                        Object v = rs.getObject(col);
                        if ("id".equals(col)) v = newId;
                        else if ("ontology_id".equals(col)) v = dst;
                        else if ("creator".equals(col) || "updater".equals(col)) v = "1";
                        else if ("create_time".equals(col) || "update_time".equals(col)
                                || "sync_time".equals(col) && v != null) v = now();
                        else if (refCols.containsKey(col) && v != null) {
                            Map<Long, Long> m = maps.get(refCols.get(col));
                            if (m != null) {
                                Long mapped = m.get(longVal(v));
                                v = mapped == null ? null : mapped;
                            }
                        }
                        row[i] = v;
                    }
                    values.add(row);
                }
            }
        }
        if (!values.isEmpty()) {
            String marks = String.join(",", Collections.nCopies(cols.size(), "?"));
            String sql = "INSERT INTO " + table + " (" + String.join(",", cols) + ") VALUES (" + marks + ")";
            try (PreparedStatement ins = c.prepareStatement(sql)) {
                for (Object[] row : values) {
                    for (int i = 0; i < row.length; i++) ins.setObject(i + 1, row[i]);
                    ins.addBatch();
                }
                ins.executeBatch();
            }
        }
        return idMap;
    }

    private void createOntology(Connection c, long newId, Map<String, Object> req, String code, long srcOntologyId)
            throws SQLException {
        String name = str(req.get("name"));
        String now = now();
        exec(c, "INSERT INTO ai1_ontology (id, name, code, domain, description, icon, color, owner_user_id, "
                        + "status, remark, creator, create_time, updater, update_time, deleted, tenant_id) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?, '1', ?, '1', ?, b'0', 1)",
                newId, name.isEmpty() ? code : name, code + "_ontology",
                str(req.get("domain")), str(req.get("description")),
                str(req.get("icon")).isEmpty() ? "ep:aim" : str(req.get("icon")),
                str(req.get("color")).isEmpty() ? "#F56C6C" : str(req.get("color")),
                1L, longVal(req.get("status"), 0L),
                "复制自本体 " + srcOntologyId, now, now);
    }

    /** 清空某本体全部数据（不删场景元数据与菜单） */
    private void purgeOntology(Connection c, long ontologyId) throws SQLException {
        for (String t : ONTOLOGY_TABLES) {
            exec(c, "DELETE FROM " + t + " WHERE ontology_id = " + ontologyId);
        }
        exec(c, "DELETE FROM ai1_ontology WHERE id = " + ontologyId);
    }

    // ==================== 菜单 ====================

    private long createMenus(Connection c, Map<String, Object> req, String code, String name,
                             long mountMenuId, List<String> pages, String roleIds) throws SQLException {
        long menuId = nextId(c, "system_menu");
        String now = now();
        exec(c, "INSERT INTO system_menu (id, name, permission, type, sort, parent_id, path, icon, component, "
                        + "component_name, status, visible, keep_alive, always_show, creator, create_time, updater, update_time, deleted) "
                        + "VALUES (?,?,'',1,?,?,?,?,NULL,?,0,b'1',b'1',b'1','1',?,'1',?,b'0')",
                menuId, name, longVal(req.get("sort"), 30L), mountMenuId, code,
                str(req.get("icon")).isEmpty() ? "ep:aim" : str(req.get("icon")),
                "Scene" + pascal(code) + "Root", now, now);
        grant(c, menuId, roleIds);
        syncPageMenus(c, menuId, code, pages, roleIds);
        return menuId;
    }

    /** 按页面清单同步子菜单：新增缺失项、删除多余项，保留已有项 ID */
    private void syncPageMenus(Connection c, long menuId, String code, List<String> pages, String roleIds)
            throws SQLException {
        Set<String> wanted = new LinkedHashSet<>(pages);
        List<Map<String, Object>> exists = queryRows(c,
                "SELECT id, path FROM system_menu WHERE parent_id = " + menuId + " AND deleted = 0");
        Set<String> existing = new HashSet<>();
        for (Map<String, Object> m : exists) {
            String p = str(m.get("path"));
            if (!wanted.contains(p)) {
                long mid = longVal(m.get("id"));
                exec(c, "DELETE FROM system_role_menu WHERE menu_id = " + mid);
                exec(c, "DELETE FROM system_menu WHERE id = " + mid);
            } else existing.add(p);
        }
        long next = nextId(c, "system_menu");
        String now = now();
        int sort = 1;
        for (String[] page : PAGES) {
            sort++;
            if (!wanted.contains(page[0]) || existing.contains(page[0])) continue;
            long mid = next++;
            exec(c, "INSERT INTO system_menu (id, name, permission, type, sort, parent_id, path, icon, component, "
                            + "component_name, status, visible, keep_alive, always_show, creator, create_time, updater, update_time, deleted) "
                            + "VALUES (?,?,?,2,?,?,?,?,?,?,0,b'1',b'1',b'1','1',?,'1',?,b'0')",
                    mid, page[1], page[4], sort, menuId, page[0], page[2], page[3],
                    "Scene" + pascal(code) + pascal(page[0]), now, now);
            grant(c, mid, roleIds);
        }
    }

    /** 重新授权场景目录及其全部页面菜单，保证目录与页面授权一致 */
    private void syncRoleGrant(Connection c, long menuId, String roleIds) throws SQLException {
        List<Long> menuIds = new ArrayList<>();
        menuIds.add(menuId);
        for (Map<String, Object> m : queryRows(c, "SELECT id FROM system_menu WHERE parent_id = "
                + menuId + " AND deleted = 0")) {
            menuIds.add(longVal(m.get("id")));
        }
        for (long mid : menuIds) exec(c, "DELETE FROM system_role_menu WHERE menu_id = " + mid);
        for (long mid : menuIds) grant(c, mid, roleIds);
    }

    /** 兼容前端传数组或逗号分隔字符串，统一规范化为逗号分隔的角色 ID */
    /** 将 Map / JSON 字符串归一为 JSONObject（用于 ruleAutoRun 等嵌套配置） */
    @SuppressWarnings("unchecked")
    private static JSONObject toJsonObject(Object raw) {
        if (raw == null) return new JSONObject();
        if (raw instanceof JSONObject) return (JSONObject) raw;
        if (raw instanceof Map) return new JSONObject((Map<String, Object>) raw);
        String s = String.valueOf(raw).trim();
        if (s.isEmpty()) return new JSONObject();
        return JSONUtil.parseObj(s);
    }

    private static String roleIdsStr(Object raw) {
        List<Long> ids = parseRoleIds(raw);
        if (ids.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Long id : ids) {
            if (sb.length() > 0) sb.append(',');
            sb.append(id);
        }
        return sb.toString();
    }

    private static List<Long> parseRoleIds(Object raw) {
        List<Long> out = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        List<String> parts = new ArrayList<>();
        if (raw instanceof Iterable) {
            for (Object o : (Iterable<?>) raw) if (o != null) parts.add(String.valueOf(o).trim());
        } else if (raw != null) {
            for (String s : String.valueOf(raw).split(",")) parts.add(s.trim());
        }
        for (String s : parts) {
            long id = longVal(s);
            if (id > 0 && seen.add(id)) out.add(id);
        }
        return out;
    }

    private void grant(Connection c, long menuId, String roleIds) throws SQLException {
        String[] ids = roleIds.isEmpty() ? new String[]{"1"} : roleIds.split(",");
        long next = nextId(c, "system_role_menu");
        String now = now();
        for (String rid : ids) {
            if (rid.trim().isEmpty()) continue;
            exec(c, "INSERT INTO system_role_menu (id, role_id, menu_id, creator, create_time, updater, update_time, deleted, tenant_id) "
                            + "VALUES (?,?,?,'1',?,'1',?,b'0',1)",
                    next++, longVal(rid.trim()), menuId, now, now);
        }
    }

    /** 场景访问前缀：挂载目录自身路由 + 场景编码，例如 /ai1/finance */
    private String basePath(Connection c, Map<String, Object> app) {
        String prefix = menuPath(c, longVal(app.get("mount_menu_id")), true);
        return (prefix.endsWith("/") ? prefix : prefix + "/") + str(app.get("code"));
    }

    /** 递归拼出菜单的路由前缀；includeSelf=false 时只拼到父级 */
    private String menuPath(Connection c, long menuId, boolean includeSelf) {
        long cur = menuId;
        if (!includeSelf) {
            List<Map<String, Object>> self = queryRows(c, "SELECT parent_id FROM system_menu WHERE id = " + menuId);
            cur = self.isEmpty() ? 0 : longVal(self.get(0).get("parent_id"));
        }
        List<String> segs = new ArrayList<>();
        int guard = 0;
        while (cur > 0 && guard++ < 10) {
            List<Map<String, Object>> rows = queryRows(c,
                    "SELECT id, parent_id, path FROM system_menu WHERE id = " + cur + " AND deleted = 0");
            if (rows.isEmpty()) break;
            Map<String, Object> r = rows.get(0);
            String p = str(r.get("path"));
            if (!p.isEmpty() && !p.startsWith("http")) segs.add(0, p.replaceAll("^/+|/+$", ""));
            cur = longVal(r.get("parent_id"));
        }
        segs.removeIf(String::isEmpty);
        return segs.isEmpty() ? "" : "/" + String.join("/", segs);
    }

    private String menuName(Connection c, long id) {
        List<Map<String, Object>> rows = queryRows(c, "SELECT name FROM system_menu WHERE id = " + id + " AND deleted = 0");
        return rows.isEmpty() ? "" : str(rows.get(0).get("name"));
    }

    // ==================== 元数据表与模板 ====================

    private void ensureTable() {
        if (tableReady) return;
        synchronized (this) {
            if (tableReady) return;
            execAuto("CREATE TABLE IF NOT EXISTS ai1_ontology_scene_app ("
                    + "id bigint NOT NULL PRIMARY KEY, code varchar(64) NOT NULL, name varchar(100) NOT NULL, "
                    + "ontology_id bigint NOT NULL, source_code varchar(64) DEFAULT NULL, "
                    + "mount_menu_id bigint NOT NULL DEFAULT 791, menu_id bigint NOT NULL, "
                    + "icon varchar(64) DEFAULT 'ep:aim', color varchar(32) DEFAULT '#F56C6C', "
                    + "domain varchar(64) DEFAULT NULL, description varchar(500) DEFAULT NULL, "
                    + "config text, is_template tinyint NOT NULL DEFAULT 0, status tinyint NOT NULL DEFAULT 0, "
                    + "sort int NOT NULL DEFAULT 30, creator varchar(64) DEFAULT '', create_time datetime DEFAULT CURRENT_TIMESTAMP, "
                    + "updater varchar(64) DEFAULT '', update_time datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, "
                    + "deleted bit(1) NOT NULL DEFAULT b'0', UNIQUE KEY uk_code (code), UNIQUE KEY uk_ontology (ontology_id)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci");
            tableReady = true;
        }
    }

    /** 把既有招采监督场景登记为模板，保证「复制初始化」有源可依 */
    private void ensureTemplate() {
        try (Connection c = dataSource.getConnection()) {
            if (jdbcOne(c, "SELECT COUNT(*) FROM ai1_ontology_scene_app WHERE code = 'bid' AND deleted = 0") > 0) return;
            JSONObject config = new JSONObject();
            config.set("pages", new JSONArray(defaultPages()));
            JSONObject options = new JSONObject();
            options.set("schema", true);
            options.set("rules", true);
            options.set("instances", true);
            config.set("copyOptions", options);
            config.set("theme", "#F56C6C");
            String now = now();
            exec(c, "INSERT INTO ai1_ontology_scene_app "
                    + "(id, code, name, ontology_id, source_code, mount_menu_id, menu_id, icon, color, domain, "
                    + " description, config, is_template, status, sort, creator, create_time, updater, update_time, deleted) "
                    + "VALUES (1, 'bid', '招采监督', 100, NULL, 791, 30040, 'ep:aim', '#F56C6C', '招投标采购', "
                    + " ?, ?, 1, 0, 21, '1', ?, '1', ?, b'0')",
                    "政府采购 + 工程建设招标全场景，内置纪委监委监督风控视角", config.toString(), now, now);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private Map<String, Object> appByCode(Connection c, String code) {
        List<Map<String, Object>> rows = queryRows(c,
                "SELECT * FROM ai1_ontology_scene_app WHERE code = '" + esc(code) + "' AND deleted = 0");
        return rows.isEmpty() ? Collections.emptyMap() : rows.get(0);
    }

    private Map<String, Object> counts(Connection c, long ontologyId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("objectTypeCount", jdbcOne(c, "SELECT COUNT(*) FROM ai1_ontology_object_type WHERE ontology_id = " + ontologyId + " AND deleted = 0"));
        m.put("propertyCount", jdbcOne(c, "SELECT COUNT(*) FROM ai1_ontology_property WHERE ontology_id = " + ontologyId + " AND deleted = 0"));
        m.put("linkTypeCount", jdbcOne(c, "SELECT COUNT(*) FROM ai1_ontology_link_type WHERE ontology_id = " + ontologyId + " AND deleted = 0"));
        m.put("objectCount", jdbcOne(c, "SELECT COUNT(*) FROM ai1_ontology_object WHERE ontology_id = " + ontologyId + " AND deleted = 0"));
        m.put("linkCount", jdbcOne(c, "SELECT COUNT(*) FROM ai1_ontology_link WHERE ontology_id = " + ontologyId + " AND deleted = 0"));
        m.put("ruleCount", jdbcOne(c, "SELECT COUNT(*) FROM ai1_ontology_rule WHERE ontology_id = " + ontologyId + " AND deleted = 0"));
        m.put("cqCount", jdbcOne(c, "SELECT COUNT(*) FROM ai1_ontology_cq WHERE ontology_id = " + ontologyId + " AND deleted = 0"));
        return m;
    }

    private void logBuild(Connection c, long ontologyId, String action, String status, String detail,
                          Map<String, Object> copied) throws SQLException {
        int items = 0;
        for (Object v : copied.values()) if (v instanceof Number) items += ((Number) v).intValue();
        exec(c, "INSERT INTO ai1_ontology_build_log (id, ontology_id, action, status, detail, item_count, creator, create_time, deleted, tenant_id) "
                        + "VALUES (?,?,?,?,?,?,'1',?,b'0',1)",
                nextId(c, "ai1_ontology_build_log"), ontologyId, action, status,
                detail.length() > 900 ? detail.substring(0, 900) : detail, items, now());
    }

    // ==================== JDBC 工具 ====================

    private List<Map<String, Object>> queryRows(String sql) {
        try (Connection c = dataSource.getConnection()) {
            return queryRows(c, sql);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private List<Map<String, Object>> queryRows(Connection c, String sql) {
        List<Map<String, Object>> out = new ArrayList<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            ResultSetMetaData md = rs.getMetaData();
            while (rs.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int i = 1; i <= md.getColumnCount(); i++) {
                    Object v = rs.getObject(i);
                    if (v instanceof Timestamp) v = ((Timestamp) v).toLocalDateTime().format(DT);
                    else if (v instanceof byte[]) v = new String((byte[]) v);
                    row.put(md.getColumnLabel(i), v);
                }
                out.add(row);
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return out;
    }

    private long jdbcOne(Connection c, String sql) {
        List<Map<String, Object>> rows = queryRows(c, sql);
        if (rows.isEmpty()) return 0;
        Object v = rows.get(0).values().iterator().next();
        return v == null ? 0 : longVal(v);
    }

    private long nextId(Connection c, String table) throws SQLException {
        return jdbcOne(c, "SELECT IFNULL(MAX(id), 0) + 1 FROM " + table);
    }

    private void exec(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            ps.execute();
        }
    }

    private void execAuto(String sql) {
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            st.execute(sql);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static JSONObject configObj(Map<String, Object> app) {
        Object cfg = app.get("config");
        try {
            return cfg == null ? new JSONObject() : JSONUtil.parseObj(String.valueOf(cfg));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    /** 复制范围：structure=仅整体结构；custom=按层复制内容。兼容旧调用（只传 copyOptions 视为 custom） */
    private static String copyMode(Map<String, Object> req) {
        if (req == null) return "structure";
        String mode = str(req.get("copyMode"));
        if ("structure".equalsIgnoreCase(mode) || "custom".equalsIgnoreCase(mode)) return mode.toLowerCase();
        if (boolVal(req.get("structureOnly"), false)) return "structure";
        return req.containsKey("copyOptions") ? "custom" : "structure";
    }

    /** 从场景配置回显复制范围，兼容没有 copyMode 的历史数据 */
    private static String copyModeOf(JSONObject config) {
        String mode = str(config.get("copyMode"));
        if ("structure".equalsIgnoreCase(mode) || "custom".equalsIgnoreCase(mode)) return mode.toLowerCase();
        JSONObject o = config.getJSONObject("copyOptions");
        if (o != null && !boolVal(o.get("schema"), true) && !boolVal(o.get("rules"), true)
                && !boolVal(o.get("instances"), true)) return "structure";
        return "custom";
    }

    /** 按复制范围生成最终的三层开关；结构模式下全部关闭，不复制任何建模/实例内容 */
    private static Map<String, Boolean> optionsForMode(Object raw, String mode) {
        Map<String, Boolean> m = options(raw);
        if ("structure".equals(mode)) {
            m.put("schema", false);
            m.put("rules", false);
            m.put("instances", false);
        } else if (m.get("instances") || m.get("rules")) {
            // 实例层 / 规则层依赖模式层，避免引用映射缺失
            m.put("schema", true);
        }
        return m;
    }

    private static Map<String, Boolean> options(Object raw) {
        Map<String, Boolean> m = new HashMap<>();
        m.put("schema", true);
        m.put("rules", true);
        m.put("instances", true);
        if (raw instanceof Map) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) raw).entrySet()) {
                m.put(String.valueOf(e.getKey()), boolVal(e.getValue(), true));
            }
        } else if (raw instanceof JSONObject) {
            for (Map.Entry<String, Object> e : ((JSONObject) raw).entrySet()) {
                m.put(e.getKey(), boolVal(e.getValue(), true));
            }
        }
        return m;
    }

    private static List<String> strList(Object raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        if (raw instanceof Iterable) {
            for (Object o : (Iterable<?>) raw) if (o != null && !String.valueOf(o).isEmpty()) out.add(String.valueOf(o));
        } else if (!String.valueOf(raw).isEmpty()) {
            for (String s : String.valueOf(raw).split(",")) if (!s.trim().isEmpty()) out.add(s.trim());
        }
        Set<String> valid = new HashSet<>();
        for (String[] p : PAGES) valid.add(p[0]);
        out.removeIf(s -> !valid.contains(s));
        return out;
    }

    private static List<String> defaultPages() {
        List<String> out = new ArrayList<>();
        for (String[] p : PAGES) out.add(p[0]);
        return out;
    }

    private static boolean boolVal(Object v, boolean def) {
        if (v == null) return def;
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return ((Number) v).intValue() != 0;
        String s = String.valueOf(v);
        return "true".equalsIgnoreCase(s) || "1".equals(s) || "yes".equalsIgnoreCase(s);
    }

    private static long longVal(Object v) {
        return longVal(v, 0L);
    }

    private static long longVal(Object v, long def) {
        if (v == null) return def;
        if (v instanceof Number) return ((Number) v).longValue();
        try {
            return Long.parseLong(String.valueOf(v).trim());
        } catch (Exception e) {
            return def;
        }
    }

    private static String str(Object v) {
        return v == null || "null".equals(String.valueOf(v)) ? "" : String.valueOf(v);
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("'", "''").replace("\\", "\\\\");
    }

    private static String pascal(String s) {
        StringBuilder sb = new StringBuilder();
        boolean upper = true;
        for (char ch : s.toCharArray()) {
            if (ch == '-' || ch == '_' || ch == ' ') {
                upper = true;
            } else if (upper) {
                sb.append(Character.toUpperCase(ch));
                upper = false;
            } else sb.append(ch);
        }
        return sb.toString();
    }

    private static String now() {
        return LocalDateTime.now().format(DT);
    }
}
