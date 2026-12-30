package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.hutool.crypto.SecureUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import javax.sql.DataSource;
import java.sql.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AI 本体 - 数据管理（多类型 JDBC 连接配置）Service 实现
 *
 * <p>安全前提：表名/字段名只允许 Unicode 字母与数字（含中文）、下划线、$，允许以数字开头（如「01招投标项目信息」），
 * 不含引号/分号等 SQL 元字符；预览按方言加引用符并转义且只读；
 * 密码按框架 mybatis-plus.encryptor.password 做 AES 加密存储，接口一律不回显。</p>
 *
 * @author yudao
 */
@Slf4j
@Service
@Validated
public class AiOntologyDatasourceServiceImpl implements AiOntologyDatasourceService {

    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Pattern SAFE_CODE = Pattern.compile("^[a-z][a-z0-9_-]{1,31}$");
    /** 表名/字段名：Unicode 字母数字（含中文）、下划线、$，允许数字开头（实际使用的 SQL 一律加引用符并转义） */
    private static final Pattern SAFE_IDENTIFIER = Pattern.compile("^[\\p{L}\\p{N}_$]{1,128}$");
    private static final Pattern MYSQL_TYPE_ARGS = Pattern.compile("\\((\\d+)(?:,(\\d+))?\\)");
    private static final int MAX_TABLES = 2000;
    private static final int MAX_PREVIEW_ROWS = 50;

    /** code -> {名称, 驱动类, 默认端口, URL 模板, 引用符, 限量写法} */
    private static final Map<String, String[]> DB_TYPES = new LinkedHashMap<>();

    static {
        DB_TYPES.put("mysql", new String[]{"MySQL", "com.mysql.cj.jdbc.Driver", "3306",
                "jdbc:mysql://{host}:{port}/{db}?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false", "`", "LIMIT"});
        DB_TYPES.put("sqlserver", new String[]{"SQL Server", "com.microsoft.sqlserver.jdbc.SQLServerDriver", "1433",
                "jdbc:sqlserver://{host}:{port};DatabaseName={db};encrypt=false;trustServerCertificate=true", "[]", "TOP"});
        DB_TYPES.put("oracle", new String[]{"Oracle", "oracle.jdbc.OracleDriver", "1521",
                "jdbc:oracle:thin:@//{host}:{port}/{db}", "\"\"", "FETCH"});
        DB_TYPES.put("postgresql", new String[]{"PostgreSQL", "org.postgresql.Driver", "5432",
                "jdbc:postgresql://{host}:{port}/{db}", "\"\"", "LIMIT"});
        // 达梦默认为大小写敏感/非 MySQL 兼容模式：标识符用双引号（反引号仅 MySQL 兼容模式支持），分页用标准 FETCH FIRST
        DB_TYPES.put("dm", new String[]{"达梦 DM", "dm.jdbc.driver.DmDriver", "5236",
                "jdbc:dm://{host}:{port}/{db}", "\"\"", "FETCH"});
    }

    @Resource
    private DataSource dataSource;

    @Value("${mybatis-plus.encryptor.password:}")
    private String encryptKey;

    private volatile boolean tableReady = false;

    // ==================== 对外接口 ====================

    @Override
    public List<Map<String, Object>> types() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, String[]> e : DB_TYPES.entrySet()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", e.getKey());
            m.put("name", e.getValue()[0]);
            m.put("driverClass", e.getValue()[1]);
            m.put("defaultPort", Integer.parseInt(e.getValue()[2]));
            m.put("urlTemplate", e.getValue()[3]);
            out.add(m);
        }
        return out;
    }

    @Override
    public List<Map<String, Object>> list() {
        ensureTable();
        List<Map<String, Object>> rows = queryRows(
                "SELECT id, code, name, db_type, driver_class, jdbc_url, host, port, db_name, username, "
                        + "password, status, remark, create_time, update_time "
                        + "FROM ai1_ontology_datasource WHERE deleted = 0 ORDER BY sort, id");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) out.add(publicRow(r));
        return out;
    }

    @Override
    public Map<String, Object> get(Long id) {
        Map<String, Object> row = row(id);
        return row.isEmpty() ? Collections.emptyMap() : publicRow(row);
    }

    @Override
    public Map<String, Object> save(Map<String, Object> req) {
        ensureTable();
        long id = longVal(req.get("id"));
        String code = str(req.get("code"));
        String name = str(req.get("name"));
        String dbType = str(req.get("dbType"));
        if (!SAFE_CODE.matcher(code).matches()) {
            throw new IllegalArgumentException("连接编码需为小写字母开头、2-32 位字母数字/下划线/中划线");
        }
        if (name.isEmpty()) throw new IllegalArgumentException("连接名称不能为空");
        if (!DB_TYPES.containsKey(dbType)) throw new IllegalArgumentException("不支持的数据库类型：" + dbType);
        String host = str(req.get("host"));
        int port = (int) longVal(req.get("port"), Long.parseLong(DB_TYPES.get(dbType)[2]));
        String dbName = str(req.get("dbName"));
        String jdbcUrl = str(req.get("jdbcUrl"));
        if (jdbcUrl.isEmpty()) jdbcUrl = buildUrl(dbType, host, port, dbName);
        if (jdbcUrl.isEmpty()) throw new IllegalArgumentException("请填写 JDBC URL 或主机/端口/库名");
        String driverClass = str(req.get("driverClass"));
        if (driverClass.isEmpty()) driverClass = DB_TYPES.get(dbType)[1];
        String username = str(req.get("username"));
        String password = str(req.get("password"));

        String now = now();
        try (Connection c = dataSource.getConnection()) {
            long dup = jdbcOne(c, "SELECT COUNT(*) FROM ai1_ontology_datasource WHERE code = '" + esc(code)
                    + "' AND deleted = 0 AND id <> " + id);
            if (dup > 0) throw new IllegalArgumentException("连接编码已存在：" + code);
            if (id == 0) {
                // 清掉同名历史（逻辑删除）行，避免 uk_ds_code 唯一键导致同名重建失败
                exec(c, "DELETE FROM ai1_ontology_datasource WHERE code = ? AND deleted = b'1'", code);
                id = jdbcOne(c, "SELECT IFNULL(MAX(id), 0) + 1 FROM ai1_ontology_datasource");
                exec(c, "INSERT INTO ai1_ontology_datasource (id, code, name, db_type, driver_class, jdbc_url, host, "
                                + "port, db_name, username, password, status, sort, remark, "
                                + "creator, create_time, updater, update_time, deleted, tenant_id) "
                                + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,'1',?,'1',?,b'0',1)",
                        id, code, name, dbType, driverClass, jdbcUrl, host, port, dbName, username,
                        encrypt(password), longVal(req.get("status"), 0L), longVal(req.get("sort"), 30L),
                        str(req.get("remark")), now, now);
            } else {
                if (row(id).isEmpty()) throw new IllegalArgumentException("数据源配置不存在：" + id);
                if (password.isEmpty()) {
                    exec(c, "UPDATE ai1_ontology_datasource SET code=?, name=?, db_type=?, driver_class=?, jdbc_url=?, "
                                    + "host=?, port=?, db_name=?, username=?, status=?, remark=?, update_time=? WHERE id=?",
                            code, name, dbType, driverClass, jdbcUrl, host, port, dbName, username,
                            longVal(req.get("status"), 0L), str(req.get("remark")), now, id);
                } else {
                    exec(c, "UPDATE ai1_ontology_datasource SET code=?, name=?, db_type=?, driver_class=?, jdbc_url=?, "
                                    + "host=?, port=?, db_name=?, username=?, password=?, status=?, remark=?, update_time=? WHERE id=?",
                            code, name, dbType, driverClass, jdbcUrl, host, port, dbName, username,
                            encrypt(password), longVal(req.get("status"), 0L), str(req.get("remark")), now, id);
                }
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        Map<String, Object> out = get(id);
        out.put("saved", true);
        return out;
    }

    @Override
    public Boolean delete(Long id) {
        ensureTable();
        if (row(id).isEmpty()) throw new IllegalArgumentException("数据源配置不存在：" + id);
        // 配置行无下游引用，物理删除可释放 uk_ds_code，允许后续用同名编码重建
        execAuto("DELETE FROM ai1_ontology_datasource WHERE id = " + id);
        return true;
    }

    @Override
    public Map<String, Object> test(Map<String, Object> req) {
        ensureTable();
        Map<String, Object> cfg = new HashMap<>(req);
        long id = longVal(req.get("id"));
        Map<String, Object> stored = id == 0 ? Collections.emptyMap() : row(id);
        // 表单未填 URL 时按 id 取已存配置；密码留空时复用已存密码
        if (str(cfg.get("jdbcUrl")).isEmpty() && !stored.isEmpty()) {
            cfg.put("jdbcUrl", str(stored.get("jdbc_url")));
            cfg.put("dbType", str(stored.get("db_type")));
            cfg.put("driverClass", str(stored.get("driver_class")));
            cfg.put("username", str(stored.get("username")));
            cfg.put("host", str(stored.get("host")));
            cfg.put("port", stored.get("port"));
            cfg.put("dbName", str(stored.get("db_name")));
        }
        if (str(cfg.get("password")).isEmpty() && !stored.isEmpty()) {
            cfg.put("password", decrypt(str(stored.get("password"))));
        }
        String dbType = str(cfg.get("dbType"));
        String jdbcUrl = str(cfg.get("jdbcUrl"));
        String driverClass = str(cfg.get("driverClass"));
        if (jdbcUrl.isEmpty()) jdbcUrl = buildUrl(dbType, str(cfg.get("host")),
                (int) longVal(cfg.get("port"), 0L), str(cfg.get("dbName")));
        if (jdbcUrl.isEmpty()) throw new IllegalArgumentException("请填写 JDBC URL 或主机/端口/库名");
        if (driverClass.isEmpty()) driverClass = DB_TYPES.getOrDefault(dbType, new String[]{"", ""})[1];

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("jdbcUrl", jdbcUrl);
        long start = System.currentTimeMillis();
        try {
            if (!driverClass.isEmpty()) Class.forName(driverClass);
            DriverManager.setLoginTimeout(5);
            try (Connection conn = DriverManager.getConnection(jdbcUrl, str(cfg.get("username")), str(cfg.get("password")))) {
                DatabaseMetaData md = conn.getMetaData();
                out.put("success", true);
                out.put("product", md.getDatabaseProductName());
                out.put("version", md.getDatabaseProductVersion());
                out.put("driverVersion", md.getDriverVersion());
                out.put("catalog", conn.getCatalog());
                out.put("userName", md.getUserName());
                out.put("message", "连接成功");
            }
        } catch (Exception e) {
            out.put("success", false);
            out.put("message", rootMessage(e));
        }
        out.put("elapsedMs", System.currentTimeMillis() - start);
        return out;
    }

    @Override
    public List<Map<String, Object>> tables(Long id) {
        Map<String, Object> cfg = row(id);
        if (cfg.isEmpty()) throw new IllegalArgumentException("数据源配置不存在：" + id);
        List<Map<String, Object>> out = new ArrayList<>();
        try (Connection conn = connect(cfg)) {
            if (isMySql(conn, str(cfg.get("db_type")))) {
                // MySQL：直接查 information_schema.TABLES 当前库表清单，避免 DatabaseMetaData 全库扫描
                String schema = catalogOf(conn);
                if (schema == null || schema.isEmpty()) schema = str(cfg.get("db_name"));
                for (Map<String, Object> t : mysqlTables(conn, schema)) {
                    if (out.size() >= MAX_TABLES) break;
                    t.put("key", str(t.get("schema")) + "." + str(t.get("name")));
                    out.add(t);
                }
                return out;
            }
            String catalog = catalogOf(conn);
            DatabaseMetaData md = conn.getMetaData();
            // 按数据源配置的当前模式（如达梦连接 INSPUR_BZK）只列该模式下的表，避免被其它模式的表占满上限
            String currentSchema = currentSchema(conn, cfg);
            List<Map<String, Object>> found = currentSchema.isEmpty()
                    ? Collections.emptyList() : readTables(md, catalog, currentSchema);
            if (found.isEmpty()) found = readTables(md, catalog, null);
            if (found.isEmpty()) found = readTables(md, null, null);
            Set<String> seen = new HashSet<>();
            for (Map<String, Object> t : found) {
                String schema = str(t.get("schema")).toLowerCase();
                if (Set.of("information_schema", "performance_schema", "mysql", "sys", "sysaux", "system").contains(schema)) continue;
                String key = schema + "." + str(t.get("name"));
                if (!seen.add(key) || out.size() >= MAX_TABLES) continue;
                t.put("key", key);
                out.add(t);
            }
        } catch (Exception e) {
            throw new RuntimeException("读取表清单失败：" + rootMessage(e));
        }
        return out;
    }

    @Override
    public List<Map<String, Object>> columns(Long id, String table) {
        Map<String, Object> cfg = row(id);
        if (cfg.isEmpty()) throw new IllegalArgumentException("数据源配置不存在：" + id);
        String safe = safeIdentifier(table);
        List<Map<String, Object>> out = new ArrayList<>();
        try (Connection conn = connect(cfg)) {
            if (isMySql(conn, str(cfg.get("db_type")))) {
                // MySQL：SHOW FULL COLUMNS 直查单表（毫秒级），避免 DatabaseMetaData.getColumns
                // 走 information_schema 多表关联在表/字段多的库上阻塞数秒
                MysqlDetail detail = new MysqlDetail();
                loadMysqlColumns(conn, safe, detail);
                for (Map<String, Object> c : detail.columns.getOrDefault(safe, Collections.emptyList())) {
                    Map<String, Object> m = new LinkedHashMap<>(c);
                    m.put("dataType", 0);
                    out.add(m);
                }
                return out;
            }
            String catalog = catalogOf(conn);
            DatabaseMetaData md = conn.getMetaData();
            // Oracle/达梦/PostgreSQL 等同名表可能存在于多个模式（schema）下，先定位表实际所属模式
            String schema = resolveSchema(conn, md, safe);
            Set<String> pks = new HashSet<>();
            try (ResultSet rs = md.getPrimaryKeys(catalog, schema, safe)) {
                while (rs.next()) pks.add(str(rs.getString("COLUMN_NAME")));
            } catch (Exception ignored) { /* 部分驱动不支持，主键集合留空 */ }
            try (ResultSet rs = md.getColumns(catalog, schema, safe, "%")) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("name", rs.getString("COLUMN_NAME"));
                    m.put("typeName", rs.getString("TYPE_NAME"));
                    m.put("dataType", rs.getInt("DATA_TYPE"));
                    m.put("size", rs.getInt("COLUMN_SIZE"));
                    m.put("decimalDigits", rs.getInt("DECIMAL_DIGITS"));
                    m.put("nullable", rs.getInt("NULLABLE") == DatabaseMetaData.columnNullable);
                    m.put("remark", rs.getString("REMARKS"));
                    m.put("primaryKey", pks.contains(rs.getString("COLUMN_NAME")));
                    out.add(m);
                }
            }
        } catch (Exception e) {
            throw new RuntimeException("读取字段失败：" + rootMessage(e));
        }
        return out;
    }

    @Override
    public Map<String, Object> preview(Long id, String table, int limit) {
        Map<String, Object> cfg = row(id);
        if (cfg.isEmpty()) throw new IllegalArgumentException("数据源配置不存在：" + id);
        String safe = safeIdentifier(table);
        int n = Math.max(1, Math.min(limit <= 0 ? 10 : limit, MAX_PREVIEW_ROWS));
        String dbType = str(cfg.get("db_type"));
        String[] meta = DB_TYPES.getOrDefault(dbType, DB_TYPES.get("mysql"));

        List<String> cols = new ArrayList<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        String sql = null;
        try (Connection conn = connect(cfg);
             Statement st = conn.createStatement()) {
            // 非 MySQL（Oracle/达梦/PostgreSQL/SQL Server）表可能不在当前模式，需要带上表实际所属模式限定
            String quoted = qualifiedTable(conn, dbType, safe);
            if ("TOP".equals(meta[5])) sql = "SELECT TOP " + n + " * FROM " + quoted;
            else if ("FETCH".equals(meta[5])) sql = "SELECT * FROM " + quoted + " FETCH FIRST " + n + " ROWS ONLY";
            else sql = "SELECT * FROM " + quoted + " LIMIT " + n;
            try (ResultSet rs = st.executeQuery(sql)) {
                ResultSetMetaData md = rs.getMetaData();
                for (int i = 1; i <= md.getColumnCount(); i++) cols.add(md.getColumnLabel(i));
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int i = 1; i <= md.getColumnCount(); i++) {
                        Object v = rs.getObject(i);
                        row.put(cols.get(i - 1), v == null ? "" : String.valueOf(v));
                    }
                    rows.add(row);
                }
            }
        } catch (Exception e) {
            throw new RuntimeException("数据预览失败：" + rootMessage(e));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("table", safe);
        out.put("sql", sql == null ? "" : sql);
        out.put("columns", cols);
        out.put("rows", rows);
        return out;
    }

    /**
     * 表引用：MySQL 直接使用表名（当前库内解析）；其他数据库解析表实际所属模式后以 "模式"."表" 形式引用，
     * 解决表不在连接默认模式（如达梦默认模式 INSPUR_BZK，而表在 ANALYSIS_DATA）时「无效的表或视图名」的问题。
     */
    private static String qualifiedTable(Connection conn, String dbType, String table) throws SQLException {
        String[] meta = DB_TYPES.getOrDefault(dbType, DB_TYPES.get("mysql"));
        if (isMySql(conn, dbType)) {
            return quote(meta[4], table);
        }
        String schema = resolveSchema(conn, conn.getMetaData(), table);
        if (schema == null || schema.isEmpty()) {
            return quote(meta[4], table);
        }
        return quote(meta[4], schema) + "." + quote(meta[4], table);
    }

    /** 定位表实际所属的模式：优先连接当前模式，否则按表名在元数据中查找（忽略系统模式） */
    private static String resolveSchema(Connection conn, DatabaseMetaData md, String table) {
        try {
            String current = null;
            try {
                current = conn.getSchema();
            } catch (Exception ignored) { /* 部分驱动不支持 getSchema */ }
            if (current != null && !current.isEmpty() && schemaHasTable(md, current, table)) {
                return current;
            }
            String found = findTableSchema(md, table);
            if (found != null && !found.isEmpty()) {
                return found;
            }
            return current;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean schemaHasTable(DatabaseMetaData md, String schema, String table) throws SQLException {
        try (ResultSet rs = md.getTables(null, schema, table, new String[]{"TABLE", "VIEW"})) {
            while (rs.next()) {
                String name = str(rs.getString("TABLE_NAME"));
                if (table.equals(name) || table.equalsIgnoreCase(name)) return true;
            }
        }
        return false;
    }

    private static String findTableSchema(DatabaseMetaData md, String table) throws SQLException {
        String fallback = null;
        try (ResultSet rs = md.getTables(null, null, table, new String[]{"TABLE", "VIEW"})) {
            while (rs.next()) {
                String name = str(rs.getString("TABLE_NAME"));
                if (!table.equals(name) && !table.equalsIgnoreCase(name)) continue;
                String schema = str(rs.getString("TABLE_SCHEM"));
                if (Set.of("information_schema", "performance_schema", "mysql", "sys", "sysaux", "system")
                        .contains(schema.toLowerCase())) continue;
                if (table.equals(name)) return schema;
                if (fallback == null) fallback = schema;
            }
        }
        return fallback;
    }

    @Override
    public Connection connection(Long id) {
        Map<String, Object> cfg = row(id);
        if (cfg.isEmpty()) throw new IllegalArgumentException("数据源配置不存在：" + id);
        try {
            return connect(cfg);
        } catch (Exception e) {
            throw new IllegalStateException("数据源连接失败：" + rootMessage(e), e);
        }
    }

    @Override
    public Map<String, Object> metadata(Long id, List<String> tableNames) {
        Map<String, Object> cfg = row(id);
        if (cfg.isEmpty()) throw new IllegalArgumentException("数据源配置不存在：" + id);
        String dbType = str(cfg.get("db_type"));

        Map<String, Object> info = new LinkedHashMap<>();
        info.put("id", longVal(cfg.get("id")));
        info.put("name", str(cfg.get("name")));
        info.put("code", str(cfg.get("code")));
        info.put("dbType", dbType);
        info.put("dbTypeName", DB_TYPES.getOrDefault(dbType, new String[]{dbType})[0]);
        info.put("dbName", str(cfg.get("db_name")));
        info.put("host", str(cfg.get("host")));
        info.put("port", longVal(cfg.get("port")));
        info.put("username", str(cfg.get("username")));

        List<String> wanted = new ArrayList<>();
        if (tableNames != null) {
            for (String t : tableNames) {
                String safe = safeIdentifier(t);
                if (!wanted.contains(safe)) wanted.add(safe);
            }
        }
        Set<String> wantedSet = new HashSet<>(wanted);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("config", info);
        List<Map<String, Object>> tables = new ArrayList<>();
        Map<String, Object> columns = new LinkedHashMap<>();
        out.put("tables", tables);
        out.put("columns", columns);

        try (Connection conn = connect(cfg)) {
            String catalog = catalogOf(conn);
            DatabaseMetaData md = conn.getMetaData();
            boolean mysql = isMySql(conn, dbType);
            String mysqlSchema = catalog == null ? "" : catalog;
            if (mysqlSchema.isEmpty()) mysqlSchema = str(cfg.get("db_name"));
            // MySQL 大表库（数千表 / 数十万字段）：表清单、字段、主键、唯一索引、外键全部走
            // information_schema 批量查询，避免 Connector/J DatabaseMetaData 每次全库扫描
            // 按数据源当前模式列举（如达梦 INSPUR_BZK / SQL Server dbo / Oracle 用户），无结果再回退全库模式
            List<Map<String, Object>> all;
            if (mysql) {
                all = mysqlTables(conn, mysqlSchema);
            } else {
                String currentSchema = currentSchema(conn, cfg);
                all = currentSchema.isEmpty() ? Collections.emptyList() : readTables(md, catalog, currentSchema);
                if (all.isEmpty()) all = readTables(md, catalog, null);
                if (all.isEmpty()) all = readTables(md, null, null);
            }
            out.put("tableCount", all.size());
            List<Map<String, Object>> targets = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (Map<String, Object> t : all) {
                String name = str(t.get("name"));
                String schema = str(t.get("schema")).toLowerCase();
                if (Set.of("information_schema", "performance_schema", "mysql", "sys", "sysaux", "system").contains(schema)) continue;
                if (!wantedSet.isEmpty() && !wantedSet.contains(name)) continue;
                if (!seen.add(name) || targets.size() >= MAX_TABLES) continue;
                t.put("name", name);
                t.put("remark", str(t.get("remark")));
                targets.add(t);
            }
            Set<String> known = new HashSet<>();
            for (Map<String, Object> t : targets) known.add(str(t.get("name")));

            boolean detail = !wantedSet.isEmpty();
            if (mysql) {
                List<String> mysqlNames = new ArrayList<>();
                for (Map<String, Object> t : targets) mysqlNames.add(str(t.get("name")));
                MysqlDetail mysqlDetail = loadMysqlDetail(conn, mysqlSchema, mysqlNames, detail);
                for (Map<String, Object> t : targets) {
                    String name = str(t.get("name"));
                    List<Map<String, Object>> cols = mysqlDetail.columns.getOrDefault(name, Collections.emptyList());
                    t.put("columnCount", cols.size());
                    if (!detail) {
                        t.put("primaryKeys", Collections.emptyList());
                        t.put("foreignKeyCount", 0);
                        tables.add(t);
                        continue;
                    }
                    Map<String, String[]> fks = mysqlDetail.foreignKeys.getOrDefault(name, Collections.emptyMap());
                    t.put("primaryKeys", new ArrayList<>(mysqlDetail.primaryKeys.getOrDefault(name, Collections.emptySet())));
                    t.put("foreignKeyCount", fks.size());
                    tables.add(t);
                    columns.put(name, cols);
                }
            } else {
                // 一次全库列统计，避免逐表查询字段数
                Map<String, Integer> columnCounts = new HashMap<>();
                try (ResultSet rs = md.getColumns(catalog, null, "%", "%")) {
                    while (rs.next()) {
                        String name = str(rs.getString("TABLE_NAME"));
                        if (known.contains(name)) columnCounts.merge(name, 1, Integer::sum);
                    }
                } catch (Exception ignored) { /* 部分驱动不支持通配，字段数置 0 */ }

                for (Map<String, Object> t : targets) {
                    String name = str(t.get("name"));
                    t.put("columnCount", columnCounts.getOrDefault(name, 0));
                    // 表清单阶段只做一次全库列统计；主键/外键/唯一索引等逐表元数据
                    // 仅在选中具体表（生成草案）时精确读取，避免数百次 JDBC 往返
                    if (!detail) {
                        t.put("primaryKeys", Collections.emptyList());
                        t.put("foreignKeyCount", 0);
                        tables.add(t);
                        continue;
                    }
                    String schema = str(t.get("schema"));
                    String schemaArg = schema.isEmpty() ? null : schema;
                    Set<String> pks = new LinkedHashSet<>();
                    Map<String, String[]> fks = new LinkedHashMap<>();
                    Set<String> uniqueCols = new HashSet<>();
                    try (ResultSet rs = md.getPrimaryKeys(catalog, schemaArg, name)) {
                        while (rs.next()) pks.add(str(rs.getString("COLUMN_NAME")));
                    } catch (Exception ignored) { /* 驱动不支持时主键留空 */ }
                    try (ResultSet rs = md.getImportedKeys(catalog, schemaArg, name)) {
                        while (rs.next()) {
                            fks.put(str(rs.getString("FKCOLUMN_NAME")),
                                    new String[]{str(rs.getString("PKTABLE_NAME")), str(rs.getString("PKCOLUMN_NAME"))});
                        }
                    } catch (Exception ignored) { /* 驱动不支持时外键留空 */ }
                    try (ResultSet rs = md.getIndexInfo(catalog, schemaArg, name, true, false)) {
                        Map<String, List<String>> idx = new LinkedHashMap<>();
                        while (rs.next()) {
                            if (rs.getBoolean("NON_UNIQUE")) continue;
                            idx.computeIfAbsent(str(rs.getString("INDEX_NAME")), k -> new ArrayList<>())
                                    .add(str(rs.getString("COLUMN_NAME")));
                        }
                        idx.values().stream().filter(c -> c.size() == 1).forEach(c -> uniqueCols.addAll(c));
                    } catch (Exception ignored) { /* 唯一索引为增强信息，失败不影响建模 */ }
                    t.put("primaryKeys", new ArrayList<>(pks));
                    t.put("foreignKeyCount", fks.size());
                    tables.add(t);

                    List<Map<String, Object>> cols = new ArrayList<>();
                    try (ResultSet rs = md.getColumns(catalog, schemaArg, name, "%")) {
                        while (rs.next()) {
                            Map<String, Object> m = new LinkedHashMap<>();
                            String col = str(rs.getString("COLUMN_NAME"));
                            String typeName = str(rs.getString("TYPE_NAME")).toLowerCase();
                            int size = rs.getInt("COLUMN_SIZE");
                            m.put("name", col);
                            m.put("typeName", typeName);
                            m.put("jdbcType", rs.getInt("DATA_TYPE"));
                            m.put("size", size);
                            m.put("decimalDigits", rs.getInt("DECIMAL_DIGITS"));
                            m.put("columnType", size > 0 ? typeName + "(" + size + ")" : typeName);
                            m.put("nullable", rs.getInt("NULLABLE") == DatabaseMetaData.columnNullable);
                            m.put("remark", str(rs.getString("REMARKS")));
                            m.put("primaryKey", pks.contains(col));
                            m.put("uniqueFlag", uniqueCols.contains(col));
                            boolean autoIncrement = false;
                            try {
                                autoIncrement = "YES".equalsIgnoreCase(str(rs.getString("IS_AUTOINCREMENT")));
                            } catch (Exception ignored) { /* JDBC4 之前的驱动无此列 */ }
                            m.put("autoIncrement", autoIncrement);
                            String[] fk = fks.get(col);
                            m.put("referencedTable", fk == null ? "" : fk[0]);
                            m.put("referencedColumn", fk == null ? "" : fk[1]);
                            cols.add(m);
                        }
                    }
                    columns.put(name, cols);
                }
            }
        } catch (Exception e) {
            throw new RuntimeException("读取数据源元数据失败：" + rootMessage(e));
        }
        return out;
    }

    // ==================== 内部工具 ====================

    private void ensureTable() {
        if (tableReady) return;
        synchronized (this) {
            if (tableReady) return;
            execAuto("CREATE TABLE IF NOT EXISTS ai1_ontology_datasource ("
                    + "id bigint NOT NULL PRIMARY KEY, code varchar(64) NOT NULL, name varchar(100) NOT NULL, "
                    + "db_type varchar(32) NOT NULL DEFAULT 'mysql', driver_class varchar(200) DEFAULT NULL, "
                    + "jdbc_url varchar(600) NOT NULL, host varchar(128) DEFAULT NULL, port int DEFAULT NULL, "
                    + "db_name varchar(128) DEFAULT NULL, username varchar(128) DEFAULT NULL, password varchar(500) DEFAULT NULL, "
                    + "status tinyint NOT NULL DEFAULT 0, sort int NOT NULL DEFAULT 30, remark varchar(500) DEFAULT NULL, "
                    + "creator varchar(64) DEFAULT '', create_time datetime DEFAULT CURRENT_TIMESTAMP, "
                    + "updater varchar(64) DEFAULT '', update_time datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, "
                    + "deleted bit(1) NOT NULL DEFAULT b'0', tenant_id bigint NOT NULL DEFAULT 1, "
                    + "UNIQUE KEY uk_ds_code (code)"
                    + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci");
            tableReady = true;
        }
    }

    /** 查询单条原始配置（含加密后的密码） */
    private Map<String, Object> row(long id) {
        if (id == 0) return Collections.emptyMap();
        List<Map<String, Object>> rows = queryRows("SELECT * FROM ai1_ontology_datasource WHERE id = " + id + " AND deleted = 0");
        return rows.isEmpty() ? Collections.emptyMap() : rows.get(0);
    }

    /** 对外视图：剔除密码，改为是否已设置标记 */
    private Map<String, Object> publicRow(Map<String, Object> r) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : r.entrySet()) {
            if ("password".equals(e.getKey()) || "tenant_id".equals(e.getKey())) continue;
            Object v = e.getValue();
            m.put(e.getKey(), v instanceof byte[] ? new String((byte[]) v) : v);
        }
        m.put("passwordSet", !str(r.get("password")).isEmpty());
        m.put("dbTypeName", DB_TYPES.getOrDefault(str(r.get("db_type")), new String[]{str(r.get("db_type"))})[0]);
        // camelCase 别名，便于前端表单直接回显
        m.put("dbType", str(r.get("db_type")));
        m.put("driverClass", str(r.get("driver_class")));
        m.put("jdbcUrl", str(r.get("jdbc_url")));
        m.put("host", str(r.get("host")));
        m.put("port", longVal(r.get("port")));
        m.put("dbName", str(r.get("db_name")));
        m.put("username", str(r.get("username")));
        m.put("statusOn", longVal(r.get("status")) == 0);
        m.put("createTime", str(r.get("create_time")));
        m.put("updateTime", str(r.get("update_time")));
        return m;
    }

    private Connection connect(Map<String, Object> cfg) throws Exception {
        String driver = str(cfg.get("driver_class"));
        if (driver.isEmpty()) driver = DB_TYPES.getOrDefault(str(cfg.get("db_type")), new String[]{"", ""})[1];
        if (!driver.isEmpty()) Class.forName(driver);
        DriverManager.setLoginTimeout(5);
        return DriverManager.getConnection(str(cfg.get("jdbc_url")), str(cfg.get("username")),
                decrypt(str(cfg.get("password"))));
    }

    private static String catalogOf(Connection conn) {
        try {
            return conn.getCatalog();
        } catch (Exception e) {
            return null;
        }
    }

    /** 连接当前默认模式：优先 JDBC 的 currentSchema（达梦连接库名对应默认模式 INSPUR_BZK），取不到时回退数据源库名 */
    private static String currentSchema(Connection conn, Map<String, Object> cfg) {
        try {
            String s = conn.getSchema();
            if (s != null && !s.trim().isEmpty()) return s.trim();
        } catch (Exception ignored) { /* 部分驱动不支持 getSchema */ }
        return str(cfg.get("db_name"));
    }

    private static List<Map<String, Object>> readTables(DatabaseMetaData md, String catalog, String schema) throws SQLException {
        List<Map<String, Object>> out = new ArrayList<>();
        try (ResultSet rs = md.getTables(catalog, schema, "%", new String[]{"TABLE", "VIEW"})) {
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("name", rs.getString("TABLE_NAME"));
                m.put("schema", rs.getString("TABLE_SCHEM"));
                m.put("type", rs.getString("TABLE_TYPE"));
                m.put("remark", rs.getString("REMARKS"));
                m.put("catalog", rs.getString("TABLE_CAT"));
                out.add(m);
            }
        }
        return out;
    }

    // ==================== MySQL 批量元数据（information_schema） ====================

    /** MySQL 批量元数据容器：与逐表 DatabaseMetaData 输出结构保持一致 */
    private static class MysqlDetail {
        private final Map<String, List<Map<String, Object>>> columns = new LinkedHashMap<>();
        private final Map<String, Set<String>> primaryKeys = new HashMap<>();
        private final Map<String, Set<String>> uniqueColumns = new HashMap<>();
        private final Map<String, Map<String, String[]>> foreignKeys = new HashMap<>();
    }

    private static boolean isMySql(Connection conn, String dbType) {
        if ("mysql".equalsIgnoreCase(str(dbType))) return true;
        try {
            String product = conn.getMetaData().getDatabaseProductName();
            String p = product == null ? "" : product.toLowerCase();
            return p.contains("mysql") || p.contains("mariadb");
        } catch (Exception e) {
            return false;
        }
    }

    private static List<Map<String, Object>> mysqlTables(Connection conn, String schema) throws SQLException {
        List<Map<String, Object>> out = new ArrayList<>();
        if (schema == null || schema.isEmpty()) return out;
        String sql = "SELECT TABLE_NAME, TABLE_TYPE, TABLE_COMMENT FROM information_schema.TABLES "
                + "WHERE TABLE_SCHEMA = ? AND TABLE_TYPE IN ('BASE TABLE', 'VIEW') ORDER BY TABLE_NAME";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, schema);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    String type = str(rs.getString("TABLE_TYPE"));
                    m.put("name", rs.getString("TABLE_NAME"));
                    m.put("schema", schema);
                    m.put("type", "VIEW".equalsIgnoreCase(type) ? "VIEW" : "TABLE");
                    m.put("remark", str(rs.getString("TABLE_COMMENT")));
                    m.put("catalog", schema);
                    out.add(m);
                }
            }
        }
        return out;
    }

    /**
     * 读取 MySQL 元数据：逐表 SHOW FULL COLUMNS 只读表定义本身（毫秒级），
     * 唯一索引与外键走批量 information_schema（STATISTICS / KEY_COLUMN_USAGE，亚秒级）；
     * 不使用 information_schema.COLUMNS（8 千表 / 30 万字段的库上一次查询约 10 秒）。
     */
    private static MysqlDetail loadMysqlDetail(Connection conn, String schema, List<String> names, boolean detail) {
        MysqlDetail result = new MysqlDetail();
        if (names.isEmpty()) return result;
        for (String table : names) loadMysqlColumns(conn, table, result);
        if (detail && schema != null && !schema.isEmpty()) {
            final int chunkSize = 300;
            for (int from = 0; from < names.size(); from += chunkSize) {
                List<String> chunk = names.subList(from, Math.min(names.size(), from + chunkSize));
                String placeholders = String.join(",", Collections.nCopies(chunk.size(), "?"));
                loadMysqlUniqueColumns(conn, schema, chunk, placeholders, result);
                loadMysqlForeignKeys(conn, schema, chunk, placeholders, result);
            }
        }
        // 汇总主键/唯一/外键标记到列对象，字段结构与逐表 JDBC 路径一致
        for (Map.Entry<String, List<Map<String, Object>>> entry : result.columns.entrySet()) {
            String table = entry.getKey();
            Set<String> pks = result.primaryKeys.getOrDefault(table, Collections.emptySet());
            Set<String> uniques = result.uniqueColumns.getOrDefault(table, Collections.emptySet());
            Map<String, String[]> fks = result.foreignKeys.getOrDefault(table, Collections.emptyMap());
            for (Map<String, Object> col : entry.getValue()) {
                String colName = str(col.get("name"));
                col.put("primaryKey", pks.contains(colName));
                col.put("uniqueFlag", uniques.contains(colName));
                String[] fk = fks.get(colName);
                col.put("referencedTable", fk == null ? "" : fk[0]);
                col.put("referencedColumn", fk == null ? "" : fk[1]);
            }
        }
        return result;
    }

    private static void loadMysqlColumns(Connection conn, String table, MysqlDetail detail) {
        List<Map<String, Object>> cols = new ArrayList<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SHOW FULL COLUMNS FROM " + mysqlQuote(table))) {
            while (rs.next()) {
                String colName = str(rs.getString("Field"));
                String columnType = str(rs.getString("Type")).toLowerCase();
                String typeName = mysqlBaseType(columnType);
                int size = 0;
                int decimalDigits = 0;
                Matcher matcher = MYSQL_TYPE_ARGS.matcher(columnType);
                if (matcher.find()) {
                    size = Integer.parseInt(matcher.group(1));
                    if (matcher.group(2) != null) decimalDigits = Integer.parseInt(matcher.group(2));
                }
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("name", colName);
                m.put("typeName", typeName);
                m.put("jdbcType", 0);
                m.put("size", size);
                m.put("decimalDigits", decimalDigits);
                m.put("columnType", columnType);
                m.put("nullable", "YES".equalsIgnoreCase(str(rs.getString("Null"))));
                m.put("remark", str(rs.getString("Comment")));
                m.put("primaryKey", false);
                m.put("uniqueFlag", false);
                m.put("autoIncrement", str(rs.getString("Extra")).toLowerCase().contains("auto_increment"));
                m.put("referencedTable", "");
                m.put("referencedColumn", "");
                cols.add(m);
                if ("PRI".equalsIgnoreCase(str(rs.getString("Key")))) {
                    detail.primaryKeys.computeIfAbsent(table, k -> new LinkedHashSet<>()).add(colName);
                }
            }
        } catch (SQLException ignored) { /* 单表元数据失败按无字段处理，与其他驱动容错口径一致 */ }
        if (!cols.isEmpty()) detail.columns.put(table, cols);
    }

    private static String mysqlQuote(String name) {
        return "`" + name.replace("`", "``") + "`";
    }

    /** 取类型基名：varchar(50) → varchar，int unsigned → int，decimal(18,2) → decimal */
    private static String mysqlBaseType(String columnType) {
        String t = columnType.trim();
        int cut = t.length();
        int p = t.indexOf('(');
        if (p >= 0) cut = Math.min(cut, p);
        int sp = t.indexOf(' ');
        if (sp >= 0) cut = Math.min(cut, sp);
        return t.substring(0, cut);
    }

    private static void loadMysqlUniqueColumns(Connection conn, String schema, List<String> chunk, String placeholders,
                                               MysqlDetail detail) {
        String sql = "SELECT TABLE_NAME, INDEX_NAME, COLUMN_NAME FROM information_schema.STATISTICS "
                + "WHERE TABLE_SCHEMA = ? AND NON_UNIQUE = 0 AND TABLE_NAME IN (" + placeholders + ") "
                + "ORDER BY TABLE_NAME, INDEX_NAME, SEQ_IN_INDEX";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, schema);
            for (int i = 0; i < chunk.size(); i++) ps.setString(i + 2, chunk.get(i));
            try (ResultSet rs = ps.executeQuery()) {
                Map<String, Map<String, List<String>>> idxCols = new HashMap<>();
                while (rs.next()) {
                    String col = str(rs.getString("COLUMN_NAME"));
                    if (col.isEmpty()) continue; // MySQL 8 函数索引无列名
                    String table = str(rs.getString("TABLE_NAME"));
                    String idx = str(rs.getString("INDEX_NAME"));
                    idxCols.computeIfAbsent(table, k -> new LinkedHashMap<>())
                            .computeIfAbsent(idx, k -> new ArrayList<>())
                            .add(col);
                }
                idxCols.forEach((table, idxs) -> idxs.values().stream().filter(cols -> cols.size() == 1)
                        .forEach(cols -> detail.uniqueColumns.computeIfAbsent(table, k -> new HashSet<>()).add(cols.get(0))));
            }
        } catch (SQLException ignored) { /* 唯一索引为增强信息，失败不影响建模 */ }
    }

    private static void loadMysqlForeignKeys(Connection conn, String schema, List<String> chunk, String placeholders,
                                             MysqlDetail detail) {
        String sql = "SELECT TABLE_NAME, COLUMN_NAME, REFERENCED_TABLE_NAME, REFERENCED_COLUMN_NAME "
                + "FROM information_schema.KEY_COLUMN_USAGE "
                + "WHERE TABLE_SCHEMA = ? AND REFERENCED_TABLE_NAME IS NOT NULL AND TABLE_NAME IN (" + placeholders + ")";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, schema);
            for (int i = 0; i < chunk.size(); i++) ps.setString(i + 2, chunk.get(i));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String table = str(rs.getString("TABLE_NAME"));
                    String col = str(rs.getString("COLUMN_NAME"));
                    detail.foreignKeys.computeIfAbsent(table, k -> new LinkedHashMap<>())
                            .put(col, new String[]{str(rs.getString("REFERENCED_TABLE_NAME")),
                                    str(rs.getString("REFERENCED_COLUMN_NAME"))});
                }
            }
        } catch (SQLException ignored) { /* 外键为增强信息，失败不影响建模 */ }
    }

    private static String buildUrl(String dbType, String host, int port, String dbName) {
        String[] meta = DB_TYPES.get(dbType);
        if (meta == null || host.isEmpty() || dbName.isEmpty() || port <= 0) return "";
        return meta[3].replace("{host}", host).replace("{port}", String.valueOf(port)).replace("{db}", dbName);
    }

    private static String quote(String style, String name) {
        if ("[]".equals(style)) return "[" + name.replace("]", "]]") + "]";
        if ("\"\"".equals(style)) return "\"" + name.replace("\"", "\"\"") + "\"";
        return "`" + name.replace("`", "``") + "`";
    }

    private static String safeIdentifier(String table) {
        String s = str(table);
        if (!SAFE_IDENTIFIER.matcher(s).matches()) throw new IllegalArgumentException("非法表名：" + s);
        return s;
    }

    private String encrypt(String raw) {
        if (raw == null || raw.isEmpty() || encryptKey == null || encryptKey.isEmpty()) return raw;
        return SecureUtil.aes(encryptKey.getBytes()).encryptBase64(raw);
    }

    private String decrypt(String value) {
        if (value == null || value.isEmpty() || encryptKey == null || encryptKey.isEmpty()) return value == null ? "" : value;
        try {
            return SecureUtil.aes(encryptKey.getBytes()).decryptStr(value);
        } catch (Exception e) {
            // 兼容历史明文数据
            return value;
        }
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) t = t.getCause();
        String s = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
        return s.length() > 300 ? s.substring(0, 300) : s;
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("'", "''").replace("\\", "\\\\");
    }

    private static String str(Object v) {
        return v == null || "null".equals(String.valueOf(v)) ? "" : String.valueOf(v);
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

    private static String now() {
        return LocalDateTime.now().format(DT);
    }

    // ==================== 主库 JDBC 工具 ====================

    private List<Map<String, Object>> queryRows(String sql) {
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            List<Map<String, Object>> out = new ArrayList<>();
            ResultSetMetaData md = rs.getMetaData();
            while (rs.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int i = 1; i <= md.getColumnCount(); i++) row.put(md.getColumnLabel(i), rs.getObject(i));
                out.add(row);
            }
            return out;
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    private long jdbcOne(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? longVal(rs.getObject(1)) : 0;
        }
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
}
