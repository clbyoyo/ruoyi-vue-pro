package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.*;
import cn.iocoder.yudao.module.ai1.dal.mysql.ontology.*;
import jakarta.annotation.Resource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 招采监督场景 - 数据构建 Service 实现
 *
 * <p>种子数据以 classpath 资源 {@code bid/bid-supervision-seed.sql} 为单一来源，
 * 与 {@code .workbuddy/scripts/gen_bid_seed.py} 同步生成；页面构建与脚本灌数结果完全一致。</p>
 *
 * @author yudao
 */
@Service
public class AiOntologySceneDataServiceImpl implements AiOntologySceneDataService {

    private static final String SEED_RESOURCE = "bid/bid-supervision-seed.sql";

    /** 参与构建状态统计的表（白名单，避免任意表名拼接） */
    private static final String[][] COUNT_TABLES = {
            {"ai1_ontology_object_type", "objectTypeCount"},
            {"ai1_ontology_property", "propertyCount"},
            {"ai1_ontology_link_type", "linkTypeCount"},
            {"ai1_ontology_enum", "enumCount"},
            {"ai1_ontology_enum_value", "enumValueCount"},
            {"ai1_ontology_term", "termCount"},
            {"ai1_ontology_object", "objectCount"},
            {"ai1_ontology_link", "linkCount"},
            {"ai1_ontology_rule", "ruleCount"},
            {"ai1_ontology_cq", "cqCount"},
            {"ai1_ontology_clue", "clueCount"}
    };

    @Resource
    private DataSource dataSource;
    @Resource
    private AiOntologyObjectTypeMapper objectTypeMapper;
    @Resource
    private AiOntologyLinkTypeMapper linkTypeMapper;
    @Resource
    private AiOntologyRuleMapper ruleMapper;
    @Resource
    private AiOntologySceneAppService sceneAppService;

    private volatile boolean logTableReady = false;

    @Override
    public Map<String, Object> status(Long ontologyId) {
        ensureLogTable();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ontologyId", ontologyId);
        out.put("ontologyExists", jdbcLong("SELECT COUNT(*) FROM ai1_ontology WHERE id = " + ontologyId) > 0);
        out.put("counts", counts(ontologyId));
        out.put("logs", buildLogs(ontologyId, 10));
        out.put("seedStatements", readSeedStatements().size());
        Map<String, Object> last = new LinkedHashMap<>();
        List<Map<String, Object>> lastLog = queryRows(
                "SELECT action, status, detail, create_time FROM ai1_ontology_build_log "
                        + "WHERE ontology_id = " + ontologyId + " AND action = 'BUILD' "
                        + "ORDER BY id DESC LIMIT 1");
        last.put("exists", !lastLog.isEmpty());
        if (!lastLog.isEmpty()) last.putAll(lastLog.get(0));
        out.put("lastBuild", last);
        return out;
    }

    @Override
    public Map<String, Object> build(Long ontologyId) {
        ensureLogTable();
        if (ontologyId == null) throw new IllegalArgumentException("ontologyId 不能为空");
        // 派生场景没有独立种子 SQL，按来源场景重新复制初始化，保证所有场景都能一键重建
        if (ontologyId != 100L) {
            Map<String, Object> rebuilt = sceneAppService.rebuild(ontologyId);
            log(ontologyId, "BUILD", "SUCCESS", "按来源场景重新复制初始化完成", 0);
            rebuilt.put("statements", 0);
            rebuilt.put("mode", "copy");
            return rebuilt;
        }
        Map<String, Object> before = counts(ontologyId);
        List<String> stmts = readSeedStatements();
        long start = System.currentTimeMillis();
        try (Connection conn = dataSource.getConnection()) {
            boolean oldAuto = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try (Statement st = conn.createStatement()) {
                st.execute("SET NAMES utf8mb4");
                for (String sql : stmts) st.execute(sql);
                conn.commit();
            } catch (Exception ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(oldAuto);
            }
        } catch (Exception e) {
            log(ontologyId, "BUILD", "FAIL", "重建失败：" + rootMessage(e), 0);
            throw new IllegalStateException("种子数据重建失败：" + rootMessage(e), e);
        }
        Map<String, Object> after = counts(ontologyId);
        long cost = System.currentTimeMillis() - start;
        String detail = String.format("执行 %d 条幂等语句，耗时 %d ms；实例 %s → %s，关系 %s → %s，规则 %s → %s",
                stmts.size(), cost, before.get("objectCount"), after.get("objectCount"),
                before.get("linkCount"), after.get("linkCount"), before.get("ruleCount"), after.get("ruleCount"));
        log(ontologyId, "BUILD", "SUCCESS", detail, stmts.size());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("statements", stmts.size());
        out.put("costMs", cost);
        out.put("before", before);
        out.put("after", after);
        out.put("detail", detail);
        return out;
    }

    @Override
    public Map<String, Object> clearClues(Long ontologyId) {
        ensureLogTable();
        Long clueTypeId = objectTypeMapper.selectListByOntologyId(ontologyId).stream()
                .filter(t -> "clue".equals(t.getCode())).map(AiOntologyObjectTypeDO::getId)
                .findFirst().orElse(null);
        Long hasClueId = linkTypeMapper.selectListByOntologyId(ontologyId).stream()
                .filter(t -> "has_clue".equals(t.getCode())).map(AiOntologyLinkTypeDO::getId)
                .findFirst().orElse(null);
        int clues = jdbcUpdate("DELETE FROM ai1_ontology_clue WHERE ontology_id = " + ontologyId);
        int links = hasClueId == null ? 0
                : jdbcUpdate("DELETE FROM ai1_ontology_link WHERE ontology_id = " + ontologyId
                + " AND link_type_id = " + hasClueId);
        int nodes = clueTypeId == null ? 0
                : jdbcUpdate("DELETE FROM ai1_ontology_object WHERE ontology_id = " + ontologyId
                + " AND object_type_id = " + clueTypeId + " AND code LIKE 'CL-%'");
        jdbcUpdate("UPDATE ai1_ontology_rule SET hit_count = 0, last_run_time = NULL WHERE ontology_id = " + ontologyId);
        String detail = String.format("清空 %d 条线索、%d 个图谱线索节点、%d 条 has_clue 关系", clues, nodes, links);
        log(ontologyId, "CLEAR", "SUCCESS", detail, clues + nodes + links);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("clues", clues);
        out.put("nodes", nodes);
        out.put("links", links);
        out.put("detail", detail);
        out.put("counts", counts(ontologyId));
        return out;
    }

    @Override
    public List<Map<String, Object>> buildLogs(Long ontologyId, Integer limit) {
        ensureLogTable();
        int n = limit == null ? 10 : Math.max(1, Math.min(limit, 50));
        return queryRows("SELECT id, action, status, detail, item_count, creator, create_time "
                + "FROM ai1_ontology_build_log WHERE ontology_id = " + ontologyId
                + " ORDER BY id DESC LIMIT " + n);
    }

    // ==================== 内部方法 ====================

    private Map<String, Object> counts(Long ontologyId) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (String[] t : COUNT_TABLES) {
            // 与 MyBatis 逻辑删口径保持一致，避免统计到 deleted=1 的行
            m.put(t[1], jdbcLong("SELECT COUNT(*) FROM " + t[0]
                    + " WHERE ontology_id = " + ontologyId + " AND deleted = b'0'"));
        }
        return m;
    }

    /** 种子 SQL 每条语句占一行（JSON 值中可能含半角分号，不能按分号切分） */
    private List<String> readSeedStatements() {
        List<String> out = new ArrayList<>();
        try (InputStream in = new ClassPathResource(SEED_RESOURCE).getInputStream()) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            for (String line : text.split("\\r?\\n")) {
                String s = line.trim();
                if (s.isEmpty() || s.startsWith("--")) continue;
                if (s.endsWith(";")) s = s.substring(0, s.length() - 1).trim();
                if (!s.isEmpty()) out.add(s);
            }
        } catch (Exception e) {
            throw new IllegalStateException("读取种子数据资源失败：" + e.getMessage(), e);
        }
        if (out.isEmpty()) throw new IllegalStateException("种子数据资源为空");
        return out;
    }

    private void ensureLogTable() {
        if (logTableReady) return;
        jdbcUpdate("CREATE TABLE IF NOT EXISTS ai1_ontology_build_log ("
                + "id bigint NOT NULL AUTO_INCREMENT,"
                + "ontology_id bigint NOT NULL,"
                + "action varchar(32) NOT NULL,"
                + "status varchar(16) NOT NULL DEFAULT 'SUCCESS',"
                + "detail varchar(1000) DEFAULT NULL,"
                + "item_count int NOT NULL DEFAULT 0,"
                + "creator varchar(64) DEFAULT '',"
                + "create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,"
                + "deleted bit(1) NOT NULL DEFAULT b'0',"
                + "tenant_id bigint NOT NULL DEFAULT 0,"
                + "PRIMARY KEY (id), KEY idx_onto (ontology_id, id)"
                + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='招采场景数据构建日志'");
        logTableReady = true;
    }

    private void log(Long ontologyId, String action, String status, String detail, int itemCount) {
        String d = detail == null ? "" : detail.replace("'", "''");
        if (d.length() > 990) d = d.substring(0, 990);
        jdbcUpdate("INSERT INTO ai1_ontology_build_log(ontology_id,action,status,detail,item_count,creator,create_time,deleted,tenant_id) "
                + "VALUES(" + ontologyId + ",'" + action + "','" + status + "','" + d + "',"
                + itemCount + ",'1',NOW(),b'0',1)");
    }

    private long jdbcLong(String sql) {
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getLong(1) : 0L;
        } catch (SQLException e) {
            throw new IllegalStateException("查询失败：" + sql + " -> " + e.getMessage(), e);
        }
    }

    private int jdbcUpdate(String sql) {
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            return st.executeUpdate(sql);
        } catch (SQLException e) {
            throw new IllegalStateException("执行失败：" + sql + " -> " + e.getMessage(), e);
        }
    }

    private List<Map<String, Object>> queryRows(String sql) {
        List<Map<String, Object>> rows = new ArrayList<>();
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            ResultSetMetaData md = rs.getMetaData();
            while (rs.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int i = 1; i <= md.getColumnCount(); i++) {
                    Object v = rs.getObject(i);
                    if (v instanceof Timestamp) {
                        // MySQL DATETIME 可能被驱动返回 Timestamp / LocalDateTime / java.util.Date，
                        // 统一转字符串，避免 Jackson 序列化成 epoch 毫秒数
                        v = ((Timestamp) v).toLocalDateTime().toString();
                    } else if (v instanceof java.time.LocalDateTime) {
                        v = String.valueOf(v).replace('T', ' ');
                    } else if (v instanceof java.util.Date) {
                        v = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format((java.util.Date) v);
                    }
                    row.put(md.getColumnLabel(i), v);
                }
                rows.add(row);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("查询失败：" + e.getMessage(), e);
        }
        return rows;
    }

    private static String rootMessage(Throwable e) {
        Throwable cur = e;
        while (cur.getCause() != null) cur = cur.getCause();
        return cur.getMessage() == null ? e.toString() : cur.getMessage();
    }

    private static Long longVal(Object o) {
        if (o == null) return null;
        try { return Long.valueOf(String.valueOf(o)); } catch (Exception e) { return null; }
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }
}
