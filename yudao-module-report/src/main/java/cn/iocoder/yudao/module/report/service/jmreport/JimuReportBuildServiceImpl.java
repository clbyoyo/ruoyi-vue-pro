package cn.iocoder.yudao.module.report.service.jmreport;

import cn.hutool.core.util.IdUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.SecureUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai1.service.modeling.AiModelingService;
import cn.iocoder.yudao.module.ai1.service.modeling.AiModelingSqlCompiler;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 积木报表构建 Service 实现
 *
 * 直接写入积木报表的标准表结构：
 * 1. jimu_report：报表主表（type=0 普通报表、template=0 非模板、del_flag=0），json_str 为单元格设计数据
 * 2. jimu_report_db：SQL 数据集（db_type=0 SQL、db_source 为空使用默认数据源）
 * 3. jimu_report_db_field：数据集字段（字段名 + 表头显示名）
 *
 * @author yudao
 */
@Service
@Slf4j
public class JimuReportBuildServiceImpl implements JimuReportBuildService {

    /** 报表编码：字母开头，字母数字下划线中划线，最长 50 */
    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Za-z][A-Za-z0-9_\\-]{0,49}$");
    /** 字段名：用于 #{dsCode.field} 表达式，避免空格与特殊符号 */
    private static final Pattern FIELD_PATTERN = Pattern.compile("^[A-Za-z0-9_\\u4e00-\\u9fa5]+$");
    /** 只读 SQL：禁止写操作关键字 */
    private static final Pattern UNSAFE_SQL = Pattern.compile(
            "(?i)\\b(INSERT|UPDATE|DELETE|DROP|ALTER|TRUNCATE|GRANT|REVOKE|CREATE|REPLACE|MERGE|CALL|EXEC|SET|LOCK|UNLOCK)\\b");
    private static final int MAX_NAME_LENGTH = 50;
    private static final int MAX_CODE_LENGTH = 50;
    private static final int MAX_NOTE_LENGTH = 255;
    private static final int PREVIEW_MAX_ROWS = 20;
    private static final int PREVIEW_QUERY_TIMEOUT_SECONDS = 180;
    /** 构建报表时的数据集基础来源：宽表编译 SQL */
    static final String SOURCE_SQL = "SQL";
    /** 构建报表时的数据集基础来源：宽表发布模型已输出并落地的实体表 */
    static final String SOURCE_ENTITY_TABLE = "ENTITY_TABLE";
    /**
     * MySQL / MariaDB 会话级内存参数：复杂宽表（多表关联、聚合、自关联）使用默认 16MB 临时表会落盘导致极慢，
     * 与宽表建模预览（AiModelingServiceImpl#previewModel）保持一致的调优参数
     */
    private static final String MYSQL_SESSION_VARIABLES = "sessionVariables=tmp_table_size=1073741824,"
            + "max_heap_table_size=1073741824,join_buffer_size=16777216,sort_buffer_size=16777216";
    private static final String[] MYSQL_SESSION_TUNING_SQL = {
            "SET SESSION tmp_table_size = 1073741824",
            "SET SESSION max_heap_table_size = 1073741824",
            "SET SESSION join_buffer_size = 16777216",
            "SET SESSION sort_buffer_size = 16777216"
    };

    @Resource
    private JdbcTemplate jdbcTemplate;
    @Resource
    private DataSource dataSource;
    @Resource
    private AiModelingService modelingService;

    /** 建模数据源密码解密密钥（与建模模块读取 ai1_ontology_datasource 时一致） */
    @Value("${mybatis-plus.encryptor.password:}")
    private String encryptKey;

    // ==================== 构建 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> buildFromModel(Map<String, Object> req, Long userId) {
        Long modelId = longVal(req == null ? null : req.get("modelId"));
        if (modelId == null) {
            throw new IllegalArgumentException("缺少宽表编号 modelId");
        }
        // 1. 宽表信息与编译 SQL
        Map<String, Object> model = modelingService.getModel(modelId);
        if (model == null) {
            throw new IllegalArgumentException("宽表不存在：" + modelId);
        }
        Map<String, Object> compileReq = new LinkedHashMap<>();
        compileReq.put("modelId", modelId);
        Map<String, Object> compiled = modelingService.compileModel(compileReq);
        String compiledSql = str(compiled.get("sql"));
        List<Map<String, Object>> compiledColumns = asMapList(compiled.get("columns"));
        if (StrUtil.isBlank(compiledSql)) {
            throw new IllegalArgumentException("宽表编译未返回 SQL");
        }
        // 宽表编译 SQL 可能带 JDBC 占位符（如 WHERE status = ?），积木数据集不支持占位符参数，需按实参内联为字面量
        compiledSql = inlineParams(compiledSql, asList(compiled.get("params")));
        if (compiledColumns.isEmpty()) {
            throw new IllegalArgumentException("宽表没有输出字段，无法构建报表");
        }

        Long datasourceId = longVal(model.get("datasourceId"));
        // 宽表所引用的建模数据源同步为积木报表数据源（默认主库时为空，走积木默认数据源）
        String jimuDbSource = ensureJimuDataSource(datasourceId, userId);

        // 发布的宽表模型已输出为实体表：直接拿实体表作为数据集的基础表；未生成实体表（或实体表不存在）则使用宽表编译 SQL
        String sql = compiledSql;
        List<Map<String, Object>> columns = compiledColumns;
        String sourceType = SOURCE_SQL;
        String entityTableUsed = "";
        String entityTableName = resolveEntityTableName(model);
        if (StrUtil.isNotBlank(entityTableName)) {
            Map<String, Object> entity = inspectEntityTable(entityTableName, datasourceId);
            if (entity != null) {
                sql = str(entity.get("sql"));
                List<Map<String, Object>> entityColumns = mergeEntityColumns(asMapList(entity.get("columns")), compiledColumns);
                if (!entityColumns.isEmpty()) {
                    columns = entityColumns;
                }
                entityTableUsed = str(entity.get("table"));
                sourceType = SOURCE_ENTITY_TABLE;
                log.info("[buildFromModel][宽表({}) 使用实体表「{}」作为数据集基础表]", modelId, entityTableUsed);
            } else {
                log.info("[buildFromModel][宽表({}) 配置的实体表「{}」在数据源中不存在，回退使用宽表编译 SQL]", modelId, entityTableName);
            }
        }

        // 2. 名称、编码默认值取自宽表
        Map<String, Object> build = new LinkedHashMap<>(req);
        if (StrUtil.isBlank(str(build.get("name")))) {
            build.put("name", StrUtil.blankToDefault(str(model.get("name")), "宽表") + "报表");
        }
        if (StrUtil.isBlank(str(build.get("code")))) {
            build.put("code", defaultCode(str(model.get("code"))));
        }
        build.put("sql", sql);
        build.put("columns", columns);
        build.put("dbSource", jimuDbSource);
        Map<String, Object> result = doBuild(build, userId, str(model.get("name")));
        result.put("sourceType", sourceType);
        if (SOURCE_ENTITY_TABLE.equals(sourceType)) {
            result.put("entityTable", entityTableUsed);
        }
        return result;
    }

    /**
     * 解析宽表模型「已输出实体表」的表名：取发布版本（无发布版本时取草稿画布）的输出节点，
     * 仅当输出节点开启「生成实体表」时返回表名；未指定实体表名时沿用组件名称，未开启返回空串
     */
    static String resolveEntityTableName(Map<String, Object> model) {
        if (model == null) {
            return "";
        }
        Map<String, Object> graph = AiModelingSqlCompiler.asMap(model.get("publishedGraph"));
        if (graph == null || AiModelingSqlCompiler.nodesOf(graph).isEmpty()) {
            graph = AiModelingSqlCompiler.asMap(model.get("graph"));
        }
        if (graph == null) {
            return "";
        }
        List<Map<String, Object>> nodes = AiModelingSqlCompiler.nodesOf(graph);
        if (nodes.isEmpty()) {
            return "";
        }
        // 输出节点：没有出边的最后一个节点（与编译器 findOutputNode 规则一致）
        Set<String> hasOut = new HashSet<>();
        for (Map<String, Object> e : AiModelingSqlCompiler.edgesOf(graph)) {
            hasOut.add(AiModelingSqlCompiler.str(e.get("source")));
        }
        String outputId = null;
        for (Map<String, Object> n : nodes) {
            String id = AiModelingSqlCompiler.str(n.get("id"));
            if (!id.isEmpty() && !hasOut.contains(id)) {
                outputId = id;
            }
        }
        if (outputId == null) {
            return "";
        }
        for (Map<String, Object> n : nodes) {
            if (!outputId.equals(AiModelingSqlCompiler.str(n.get("id")))) {
                continue;
            }
            Map<String, Object> data = AiModelingSqlCompiler.asMap(n.get("data"));
            if (data == null || !AiModelingSqlCompiler.boolVal(data.get("entityTable"), false)) {
                return "";
            }
            String specified = AiModelingSqlCompiler.str(data.get("entityTableName"));
            if (!specified.isEmpty()) {
                return specified;
            }
            String componentName = AiModelingSqlCompiler.str(data.get("label"));
            return componentName.isEmpty() ? "输出" : componentName;
        }
        return "";
    }

    /**
     * 检查实体表是否已在模型数据源中落地；存在则返回表名、基础查询 SQL 与表字段，不存在/连接失败返回 null（回退用 SQL）
     */
    private Map<String, Object> inspectEntityTable(String entityTable, Long datasourceId) {
        List<String> parts = splitTableRef(entityTable);
        if (parts.isEmpty() || parts.size() > 2) {
            return null;
        }
        String schema = parts.size() == 2 ? parts.get(0) : null;
        String table = parts.get(parts.size() - 1);
        Connection conn = null;
        try {
            conn = openModelConnection(datasourceId);
            if (conn == null) {
                return null;
            }
            String found = findExistingTable(conn, schema, table);
            if (found == null) {
                return null;
            }
            String tableRef = quoteTableRef(conn, schema, found);
            List<Map<String, Object>> tableColumns = describeTableColumns(conn, tableRef);
            if (tableColumns.isEmpty()) {
                return null;
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("table", schema == null ? found : schema + "." + found);
            out.put("sql", "SELECT * FROM " + tableRef);
            out.put("columns", tableColumns);
            return out;
        } catch (Exception e) {
            log.warn("[inspectEntityTable][实体表 {} 检查失败，回退使用宽表编译 SQL：{}]", entityTable, e.getMessage());
            return null;
        } finally {
            if (conn != null) {
                try {
                    conn.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /** 按模型数据源（ai1_ontology_datasource）打开只读连接；默认主库时走平台默认数据源 */
    private Connection openModelConnection(Long datasourceId) throws Exception {
        if (datasourceId == null || datasourceId <= 0) {
            return dataSource.getConnection();
        }
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM ai1_ontology_datasource WHERE id = ? AND deleted = 0", datasourceId);
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, Object> ds = rows.get(0);
        String dbType = jimuDbType(str(ds.get("db_type")));
        String driver = StrUtil.blankToDefault(str(ds.get("driver_class")), defaultDriver(dbType));
        if (StrUtil.isNotBlank(driver)) {
            Class.forName(driver);
        }
        DriverManager.setLoginTimeout(5);
        return DriverManager.getConnection(str(ds.get("jdbc_url")), str(ds.get("username")),
                decryptDatasourcePassword(str(ds.get("password"))));
    }

    /** 在数据源中查找实体表（大小写不敏感），返回数据源中的实际表名；不存在返回 null */
    private static String findExistingTable(Connection conn, String schema, String table) throws Exception {
        String product = conn.getMetaData().getDatabaseProductName();
        boolean mysql = product != null
                && (product.toLowerCase(Locale.ROOT).contains("mysql") || product.toLowerCase(Locale.ROOT).contains("mariadb"));
        if (mysql) {
            String sql = StrUtil.isBlank(schema)
                    ? "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE() AND LOWER(table_name) = LOWER(?)"
                    : "SELECT table_name FROM information_schema.tables WHERE table_schema = ? AND LOWER(table_name) = LOWER(?)";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                int idx = 1;
                if (StrUtil.isNotBlank(schema)) {
                    ps.setString(idx++, schema);
                }
                ps.setString(idx, table);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getString(1) : null;
                }
            }
        }
        // 通用 JDBC 元数据：转义通配符后按表/视图匹配，再按忽略大小写比对
        DatabaseMetaData md = conn.getMetaData();
        String escape = md.getSearchStringEscape();
        String pattern = table;
        if (escape != null && !escape.isEmpty()) {
            pattern = table.replace(escape, escape + escape).replace("_", escape + "_").replace("%", escape + "%");
        }
        try (ResultSet rs = md.getTables(conn.getCatalog(), schema, pattern, new String[]{"TABLE", "VIEW"})) {
            while (rs.next()) {
                String name = rs.getString("TABLE_NAME");
                if (name != null && name.equalsIgnoreCase(table)) {
                    return name;
                }
            }
        }
        return null;
    }

    /** 实体表字段 → 报表字段：按宽表输出字段顺序对齐（表头沿用宽表输出名），表里多出的字段接在末尾 */
    private static List<Map<String, Object>> mergeEntityColumns(List<Map<String, Object>> tableColumns,
                                                                 List<Map<String, Object>> modelColumns) {
        Map<String, Map<String, Object>> modelByKey = new LinkedHashMap<>();
        for (Map<String, Object> mc : modelColumns) {
            String name = str(mc.get("name"));
            if (!name.isEmpty()) {
                modelByKey.putIfAbsent(bindingName(name), mc);
            }
        }
        Map<String, Map<String, Object>> tableByKey = new LinkedHashMap<>();
        for (Map<String, Object> tc : tableColumns) {
            String name = str(tc.get("name"));
            if (!name.isEmpty()) {
                tableByKey.putIfAbsent(bindingName(name), tc);
            }
        }
        List<Map<String, Object>> result = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (Map.Entry<String, Map<String, Object>> e : modelByKey.entrySet()) {
            Map<String, Object> tc = tableByKey.get(e.getKey());
            if (tc == null) {
                continue;
            }
            Map<String, Object> mc = e.getValue();
            Map<String, Object> col = new LinkedHashMap<>();
            col.put("name", str(tc.get("name")));
            col.put("label", str(mc.get("name")));
            col.put("type", StrUtil.blankToDefault(str(tc.get("type")), str(mc.get("type"))));
            result.add(col);
            used.add(e.getKey());
        }
        for (Map.Entry<String, Map<String, Object>> e : tableByKey.entrySet()) {
            if (!used.add(e.getKey())) {
                continue;
            }
            Map<String, Object> tc = e.getValue();
            Map<String, Object> col = new LinkedHashMap<>();
            col.put("name", str(tc.get("name")));
            col.put("label", str(tc.get("name")));
            col.put("type", str(tc.get("type")));
            result.add(col);
        }
        return result;
    }

    /** 拆分实体表引用（支持 schema.table / `schema`.`table` / "schema"."table"），去掉标识符引号 */
    static List<String> splitTableRef(String raw) {
        List<String> parts = new ArrayList<>();
        if (raw == null) {
            return parts;
        }
        String s = raw.trim();
        if (s.isEmpty()) {
            return parts;
        }
        StringBuilder cur = new StringBuilder();
        char close = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (close != 0) {
                if (c == close) {
                    if (i + 1 < s.length() && s.charAt(i + 1) == close) {
                        cur.append(c);
                        i++;
                    } else {
                        close = 0;
                    }
                } else {
                    cur.append(c);
                }
                continue;
            }
            if (c == '`' || c == '"' || c == '\'') {
                close = c;
            } else if (c == '[') {
                close = ']';
            } else if (c == '.') {
                addTableRefPart(parts, cur);
            } else {
                cur.append(c);
            }
        }
        addTableRefPart(parts, cur);
        return parts;
    }

    private static void addTableRefPart(List<String> parts, StringBuilder cur) {
        String part = cur.toString().trim();
        if (!part.isEmpty()) {
            parts.add(part);
        }
        cur.setLength(0);
    }

    /** 按驱动支持的引号形式引用标识符（MySQL 反引号、SQLServer 方括号、PostgreSQL/Oracle 双引号） */
    static String quoteIdentifier(String quote, String name) {
        if (StrUtil.isBlank(name)) {
            return "";
        }
        if (StrUtil.isBlank(quote)) {
            return name;
        }
        String q = quote.trim();
        if (q.isEmpty()) {
            return name;
        }
        String close = "[".equals(q) ? "]" : q;
        return q + name.replace(close, close + close) + close;
    }

    private static String quoteTableRef(Connection conn, String schema, String table) throws Exception {
        String quote = "";
        try {
            String s = conn.getMetaData().getIdentifierQuoteString();
            if (s != null) {
                quote = s;
            }
        } catch (Exception ignored) {
        }
        String ref = quoteIdentifier(quote, table);
        return StrUtil.isBlank(schema) ? ref : quoteIdentifier(quote, schema) + "." + ref;
    }

    /** 读取实体表字段（WHERE 1 = 0 只取元数据不扫数据） */
    private static List<Map<String, Object>> describeTableColumns(Connection conn, String tableRef) throws Exception {
        List<Map<String, Object>> columns = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM " + tableRef + " WHERE 1 = 0");
             ResultSet rs = ps.executeQuery()) {
            ResultSetMetaData meta = rs.getMetaData();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                String name = meta.getColumnLabel(i);
                if (StrUtil.isBlank(name)) {
                    name = meta.getColumnName(i);
                }
                Map<String, Object> col = new LinkedHashMap<>();
                col.put("name", name);
                col.put("type", meta.getColumnTypeName(i));
                columns.add(col);
            }
        }
        return columns;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> buildFromSql(Map<String, Object> req, Long userId) {
        String sql = str(req == null ? null : req.get("sql")).trim();
        if (StrUtil.isBlank(sql)) {
            throw new IllegalArgumentException("缺少 SQL");
        }
        if (StrUtil.isBlank(str(req.get("name")))) {
            throw new IllegalArgumentException("缺少报表名称");
        }
        List<Map<String, Object>> columns = describeColumns(sql);
        Map<String, Object> build = new LinkedHashMap<>(req);
        if (StrUtil.isBlank(str(build.get("code")))) {
            build.put("code", defaultCode(null));
        }
        build.put("sql", sql);
        build.put("columns", columns);
        return doBuild(build, userId, null);
    }

    /**
     * 构建并落库：校验 → 生成设计 JSON → 写入报表 / 数据集 / 字段
     */
    private Map<String, Object> doBuild(Map<String, Object> req, Long userId, String modelName) {
        // 1. 校验基础参数
        String name = str(req.get("name")).trim();
        String code = str(req.get("code")).trim();
        String note = truncate(str(req.get("description")), MAX_NOTE_LENGTH);
        if (StrUtil.isBlank(name)) {
            throw new IllegalArgumentException("报表名称不能为空");
        }
        if (name.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("报表名称不能超过 " + MAX_NAME_LENGTH + " 个字符");
        }
        if (!CODE_PATTERN.matcher(code).matches()) {
            throw new IllegalArgumentException("报表编码需以字母开头，只含字母、数字、下划线、中划线，最长 " + MAX_CODE_LENGTH + " 个字符");
        }
        if (isCodeExists(code)) {
            throw new IllegalArgumentException("报表编码「" + code + "」已存在，请更换编码");
        }
        String sql = str(req.get("sql")).trim();
        validateReadOnlySql(sql);
        List<Map<String, Object>> columns = normalizeColumns(asMapList(req.get("columns")), asStringMap(req.get("fieldLabels")));
        if (columns.isEmpty()) {
            throw new IllegalArgumentException("数据集没有可用字段");
        }

        // 2. 生成主键与编码
        String reportId = IdUtil.getSnowflakeNextIdStr();
        String dbId = IdUtil.getSnowflakeNextIdStr();
        String tenantId = TenantContextHolder.getTenantId() == null ? null : String.valueOf(TenantContextHolder.getTenantId());
        String operator = userId == null ? null : String.valueOf(userId);
        Date now = new Date();
        String dbCode = "ds_" + reportId.substring(Math.max(0, reportId.length() - 12));
        String dbChName = truncate(name + "数据集", 100);

        // 3. 写入报表
        String jsonStr = JsonUtils.toJsonString(buildSheetJson(name, dbCode, columns));
        jdbcTemplate.update("INSERT INTO jimu_report (id, code, name, note, status, type, json_str, create_by, create_time, "
                        + "update_by, update_time, del_flag, template, view_count, tenant_id, update_count, submit_form, is_multi_sheet) "
                        + "VALUES (?, ?, ?, ?, '1', '0', ?, ?, ?, ?, ?, 0, 0, 0, ?, 0, 0, 0)",
                reportId, code, name, note, jsonStr, operator, now, operator, now, tenantId);
        // 4. 写入数据集（db_source 为积木数据源编号，空串使用积木默认数据源）
        jdbcTemplate.update("INSERT INTO jimu_report_db (id, jimu_report_id, create_by, create_time, update_by, update_time, "
                        + "db_code, db_ch_name, db_type, db_dyn_sql, is_list, is_page, db_source, db_source_type) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, '0', ?, '1', '0', ?, 'mysql')",
                dbId, reportId, operator, now, operator, now, dbCode, dbChName, sql, str(req.get("dbSource")));
        // 5. 写入数据集字段
        for (int i = 0; i < columns.size(); i++) {
            Map<String, Object> col = columns.get(i);
            jdbcTemplate.update("INSERT INTO jimu_report_db_field (id, create_by, create_time, jimu_report_db_id, "
                            + "field_name, field_text, widget_type, order_num) VALUES (?, ?, ?, ?, ?, ?, '', ?)",
                    IdUtil.getSnowflakeNextIdStr(), operator, now, dbId,
                    str(col.get("field")), str(col.get("label")), i + 1);
        }

        // 6. 返回结果
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", reportId);
        result.put("code", code);
        result.put("name", name);
        result.put("description", note);
        result.put("datasetId", dbId);
        result.put("dbCode", dbCode);
        result.put("fields", columns);
        result.put("designerPath", "/jmreport/index/" + reportId);
        result.put("viewPath", "/jmreport/view/" + reportId);
        if (StrUtil.isNotBlank(modelName)) {
            result.put("modelName", modelName);
        }
        log.info("[doBuild][积木报表创建成功 id={} code={} name={} sqlLength={} columns={}]",
                reportId, code, name, sql.length(), columns.size());
        return result;
    }

    /**
     * 生成积木报表设计 JSON（单 Sheet）：标题行（合并）+ 表头行 + 数据行（#{dsCode.field} 纵向扩展）
     */
    private Map<String, Object> buildSheetJson(String title, String dbCode, List<Map<String, Object>> columns) {
        int colCount = columns.size();
        Map<String, Object> border = new LinkedHashMap<>();
        for (String side : new String[]{"top", "bottom", "left", "right"}) {
            List<String> line = new ArrayList<>();
            line.add("thin");
            line.add("#d0d7de");
            border.put(side, line);
        }
        // 样式 0：标题；1：表头；2：数据单元格
        Map<String, Object> titleStyle = new LinkedHashMap<>();
        titleStyle.put("bgcolor", "#ffffff");
        titleStyle.put("align", "center");
        titleStyle.put("valign", "middle");
        titleStyle.put("font", font(16, true));
        titleStyle.put("color", "#1f2d3d");
        Map<String, Object> headerStyle = new LinkedHashMap<>();
        headerStyle.put("bgcolor", "#eef4ff");
        headerStyle.put("align", "center");
        headerStyle.put("valign", "middle");
        headerStyle.put("font", font(11, true));
        headerStyle.put("color", "#1f2d3d");
        headerStyle.put("border", border);
        Map<String, Object> dataStyle = new LinkedHashMap<>();
        dataStyle.put("align", "left");
        dataStyle.put("valign", "middle");
        dataStyle.put("font", font(10, false));
        dataStyle.put("color", "#1f2d3d");
        dataStyle.put("border", border);
        dataStyle.put("textwrap", true);
        List<Map<String, Object>> styles = new ArrayList<>();
        styles.add(titleStyle);
        styles.add(headerStyle);
        styles.add(dataStyle);

        // 行：0 标题（合并整行）、1 表头、2 数据行
        Map<String, Object> titleCells = new LinkedHashMap<>();
        // 积木表格以单元格 merge=[向下跨行数, 向右跨列数] 作为合并的权威来源（加载时会据此重建 merges 列表）
        Map<String, Object> titleCell = cell(title, 0);
        if (colCount > 1) {
            List<Integer> titleMerge = new ArrayList<>();
            titleMerge.add(0);
            titleMerge.add(colCount - 1);
            titleCell.put("merge", titleMerge);
        }
        titleCells.put("0", titleCell);
        Map<String, Object> headerCells = new LinkedHashMap<>();
        Map<String, Object> dataCells = new LinkedHashMap<>();
        Map<String, Object> cols = new LinkedHashMap<>();
        for (int i = 0; i < colCount; i++) {
            Map<String, Object> col = columns.get(i);
            String label = str(col.get("label"));
            String field = str(col.get("field"));
            headerCells.put(String.valueOf(i), cell(label, 1));
            dataCells.put(String.valueOf(i), cell("#{" + dbCode + "." + field + "}", 2));
            Map<String, Object> colDef = new LinkedHashMap<>();
            colDef.put("width", columnWidth(label));
            cols.put(String.valueOf(i), colDef);
        }
        cols.put("len", 50);

        Map<String, Object> rows = new LinkedHashMap<>();
        rows.put("0", row(titleCells, 36));
        rows.put("1", row(headerCells, 28));
        rows.put("2", row(dataCells, 26));
        rows.put("len", 100);

        // 合并：标题行横跨所有列（积木表格 merges 为区域字符串列表，如 "A1:F1"）
        List<String> merges = new ArrayList<>();
        if (colCount > 1) {
            merges.add("A1:" + excelColumnName(colCount - 1) + "1");
        }

        Map<String, Object> sheet = new LinkedHashMap<>();
        sheet.put("name", "sheet1");
        sheet.put("freeze", "A3");
        sheet.put("freezeLineColor", "rgb(185, 185, 185)");
        sheet.put("styles", styles);
        sheet.put("displayConfig", new LinkedHashMap<>());
        Map<String, Object> printConfig = new LinkedHashMap<>();
        printConfig.put("paper", "A4");
        printConfig.put("width", 210);
        printConfig.put("height", 297);
        printConfig.put("definition", 1);
        printConfig.put("isBackend", false);
        printConfig.put("marginX", 10);
        printConfig.put("marginY", 10);
        printConfig.put("layout", "portrait");
        printConfig.put("printCallBackUrl", "");
        sheet.put("printConfig", printConfig);
        sheet.put("merges", merges);
        sheet.put("rows", rows);
        sheet.put("cols", cols);
        sheet.put("validations", new ArrayList<>());
        sheet.put("autofilter", new LinkedHashMap<>());
        sheet.put("dbexps", new ArrayList<>());
        sheet.put("dicts", new ArrayList<>());
        sheet.put("loopBlockList", new ArrayList<>());
        sheet.put("zonedEditionList", new ArrayList<>());
        sheet.put("fixedPrintHeadRows", new ArrayList<>());
        sheet.put("fixedPrintTailRows", new ArrayList<>());
        Map<String, Object> rpbar = new LinkedHashMap<>();
        rpbar.put("show", true);
        rpbar.put("pageSize", "");
        rpbar.put("btnList", new ArrayList<>());
        sheet.put("rpbar", rpbar);
        Map<String, Object> fillFormToolbar = new LinkedHashMap<>();
        fillFormToolbar.put("show", true);
        List<String> btnList = new ArrayList<>();
        for (String btn : new String[]{"save", "subTable_add", "verify", "subTable_del", "print", "close", "first",
                "prev", "next", "paging", "total", "last", "exportPDF", "exportExcel", "exportWord"}) {
            btnList.add(btn);
        }
        fillFormToolbar.put("btnList", btnList);
        sheet.put("fillFormToolbar", fillFormToolbar);
        sheet.put("hiddenCells", new ArrayList<>());
        Map<String, Object> hidden = new LinkedHashMap<>();
        hidden.put("rows", new ArrayList<>());
        hidden.put("cols", new ArrayList<>());
        Map<String, Object> conditions = new LinkedHashMap<>();
        conditions.put("rows", new LinkedHashMap<>());
        conditions.put("cols", new LinkedHashMap<>());
        hidden.put("conditions", conditions);
        sheet.put("hidden", hidden);
        Map<String, Object> fillFormInfo = new LinkedHashMap<>();
        Map<String, Object> layout = new LinkedHashMap<>();
        layout.put("direction", "horizontal");
        layout.put("width", 200);
        layout.put("height", 45);
        fillFormInfo.put("layout", layout);
        sheet.put("fillFormInfo", fillFormInfo);
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("group", new ArrayList<>());
        record.put("record", new ArrayList<>());
        record.put("range", new ArrayList<>());
        sheet.put("recordSubTableOrCollection", record);
        sheet.put("sheetId", "default");
        sheet.put("sheetName", "默认Sheet");
        sheet.put("sheetOrder", 0);
        sheet.put("background", false);
        sheet.put("area", false);
        // settings：查看器渲染依赖默认行高、列宽、默认样式
        Map<String, Object> settings = new LinkedHashMap<>();
        Map<String, Object> rowSetting = new LinkedHashMap<>();
        rowSetting.put("len", 100);
        rowSetting.put("height", 25);
        rowSetting.put("minRowResizerHeight", 1);
        settings.put("row", rowSetting);
        Map<String, Object> colSetting = new LinkedHashMap<>();
        colSetting.put("len", 50);
        colSetting.put("width", 100);
        colSetting.put("indexWidth", 60);
        colSetting.put("minWidth", 60);
        colSetting.put("height", 0);
        colSetting.put("minColResizerHeight", 1);
        settings.put("col", colSetting);
        Map<String, Object> defaultStyle = new LinkedHashMap<>();
        defaultStyle.put("bgcolor", "#ffffff");
        defaultStyle.put("align", "left");
        defaultStyle.put("valign", "middle");
        defaultStyle.put("textwrap", false);
        defaultStyle.put("strike", false);
        defaultStyle.put("underline", false);
        defaultStyle.put("color", "#0a0a0a");
        defaultStyle.put("font", font(10, false));
        settings.put("style", defaultStyle);
        settings.put("showGrid", true);
        settings.put("showToolbar", true);
        settings.put("showContextmenu", true);
        settings.put("readOnly", false);
        List<Integer> pageSize = new ArrayList<>();
        pageSize.add(10);
        pageSize.add(20);
        pageSize.add(30);
        settings.put("pageSize", pageSize);
        sheet.put("settings", settings);
        return sheet;
    }

    private static Map<String, Object> font(int size, boolean bold) {
        Map<String, Object> font = new LinkedHashMap<>();
        font.put("name", "Microsoft YaHei");
        font.put("size", size);
        font.put("bold", bold);
        font.put("italic", false);
        return font;
    }

    private static Map<String, Object> cell(String text, int style) {
        Map<String, Object> cell = new LinkedHashMap<>();
        cell.put("text", text);
        cell.put("style", style);
        return cell;
    }

    private static Map<String, Object> row(Map<String, Object> cells, int height) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("cells", cells);
        row.put("height", height);
        return row;
    }

    /** 列下标（从 0 开始）→ Excel 列名：0→A、25→Z、26→AA */
    private static String excelColumnName(int index) {
        StringBuilder sb = new StringBuilder();
        int n = index;
        while (n >= 0) {
            sb.insert(0, (char) ('A' + n % 26));
            n = n / 26 - 1;
        }
        return sb.toString();
    }

    /** 列宽：按表头文字宽度估算，限制在 90 ~ 260 之间 */
    private static int columnWidth(String label) {
        int width = 0;
        for (int i = 0; i < label.length(); i++) {
            width += label.charAt(i) > 127 ? 18 : 10;
        }
        return Math.max(110, Math.min(320, width + 44));
    }

    /**
     * 规范化字段：字段名合法校验 + 表头显示名合并（fieldLabels > label > name）
     */
    private List<Map<String, Object>> normalizeColumns(List<Map<String, Object>> rawColumns, Map<String, String> fieldLabels) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> raw : rawColumns) {
            String name = str(raw.get("name")).trim();
            if (StrUtil.isBlank(name)) {
                continue;
            }
            if (name.length() > 64) {
                throw new IllegalArgumentException("字段名过长：" + name);
            }
            if (!FIELD_PATTERN.matcher(name).matches()) {
                throw new IllegalArgumentException("字段名包含不支持的字符（仅支持中文、字母、数字、下划线）：" + name);
            }
            String label = fieldLabels.get(name);
            if (StrUtil.isBlank(label)) {
                label = str(raw.get("label"));
            }
            if (StrUtil.isBlank(label)) {
                label = name;
            }
            Map<String, Object> col = new LinkedHashMap<>();
            col.put("name", name);
            // 积木报表 SQL 数据集返回的列名统一小写（如「投标人A」→「投标人a」），模板表达式和字段定义需用小写绑定名
            col.put("field", bindingName(name));
            col.put("label", label);
            col.put("type", str(raw.get("type")));
            result.add(col);
        }
        return result;
    }

    /** 数据集字段绑定名：与积木报表返回的小写列名保持一致 */
    static String bindingName(String fieldName) {
        return fieldName == null ? null : fieldName.toLowerCase(Locale.ROOT);
    }

    private String defaultCode(String base) {
        String normalized = base == null ? "" : base.replaceAll("[^A-Za-z0-9_]", "_");
        String root = normalized.length() > 40 ? normalized.substring(0, 40) : normalized;
        if (root.isEmpty() || !Character.isLetter(root.charAt(0))) {
            root = "rpt_" + (root.isEmpty() ? IdUtil.fastSimpleUUID().substring(0, 6) : root);
        }
        root = root + "_rpt";
        String candidate = root.length() > MAX_CODE_LENGTH ? root.substring(0, MAX_CODE_LENGTH) : root;
        for (int i = 1; i < 100 && isCodeExists(candidate); i++) {
            String suffix = "_" + i;
            candidate = (root.length() + suffix.length() > MAX_CODE_LENGTH
                    ? root.substring(0, MAX_CODE_LENGTH - suffix.length()) : root) + suffix;
        }
        return candidate;
    }

    // ==================== 查询 / 预览 / 删除 ====================

    @Override
    public boolean isCodeExists(String code) {
        if (StrUtil.isBlank(code)) {
            return false;
        }
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(1) FROM jimu_report WHERE code = ?", Integer.class, code.trim());
        return count != null && count > 0;
    }

    @Override
    public List<Map<String, Object>> listReports(String keyword) {
        StringBuilder sql = new StringBuilder("SELECT id, code, name, note, type, create_time, update_time, tenant_id "
                + "FROM jimu_report WHERE del_flag = 0 AND template = 0 AND type = '0'");
        List<Object> args = new ArrayList<>();
        Long tenantId = TenantContextHolder.getTenantId();
        if (tenantId != null) {
            sql.append(" AND tenant_id = ?");
            args.add(String.valueOf(tenantId));
        }
        if (StrUtil.isNotBlank(keyword)) {
            sql.append(" AND (name LIKE ? OR code LIKE ?)");
            String like = "%" + keyword.trim() + "%";
            args.add(like);
            args.add(like);
        }
        sql.append(" ORDER BY create_time DESC LIMIT 50");
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql.toString(), args.toArray());
        List<Map<String, Object>> result = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", str(row.get("id")));
            item.put("code", str(row.get("code")));
            item.put("name", str(row.get("name")));
            item.put("note", str(row.get("note")));
            item.put("createTime", timeStr(row.get("create_time")));
            item.put("updateTime", timeStr(row.get("update_time")));
            item.put("designerPath", "/jmreport/index/" + str(row.get("id")));
            item.put("viewPath", "/jmreport/view/" + str(row.get("id")));
            result.add(item);
        }
        return result;
    }

    /**
     * 预览查询相关说明：如果报表数据集关联了非默认积木数据源（db_source 非空），
     * 预览连接按 jimu_report_data_source 的配置建立
     */
    @Override
    public Map<String, Object> getReport(String id) {
        Map<String, Object> report = queryReport(id);
        if (report == null) {
            throw new IllegalArgumentException("积木报表不存在：" + id);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", str(report.get("id")));
        result.put("code", str(report.get("code")));
        result.put("name", str(report.get("name")));
        result.put("note", str(report.get("note")));
        result.put("type", str(report.get("type")));
        result.put("createTime", timeStr(report.get("create_time")));
        result.put("updateTime", timeStr(report.get("update_time")));
        result.put("designerPath", "/jmreport/index/" + str(report.get("id")));
        result.put("viewPath", "/jmreport/view/" + str(report.get("id")));
        // 数据集与字段
        List<Map<String, Object>> dbRows = jdbcTemplate.queryForList(
                "SELECT id, db_code, db_ch_name, db_type, db_dyn_sql, db_source FROM jimu_report_db WHERE jimu_report_id = ? ORDER BY create_time ASC, id ASC",
                str(report.get("id")));
        List<Map<String, Object>> datasets = new ArrayList<>(dbRows.size());
        for (Map<String, Object> db : dbRows) {
            Map<String, Object> ds = new LinkedHashMap<>();
            ds.put("id", str(db.get("id")));
            ds.put("dbCode", str(db.get("db_code")));
            ds.put("dbChName", str(db.get("db_ch_name")));
            ds.put("dbType", str(db.get("db_type")));
            ds.put("sql", str(db.get("db_dyn_sql")));
            ds.put("dbSource", str(db.get("db_source")));
            List<Map<String, Object>> fieldRows = jdbcTemplate.queryForList(
                    "SELECT field_name, field_text, order_num FROM jimu_report_db_field WHERE jimu_report_db_id = ? ORDER BY order_num ASC, id ASC",
                    str(db.get("id")));
            List<Map<String, Object>> fields = new ArrayList<>(fieldRows.size());
            for (Map<String, Object> f : fieldRows) {
                Map<String, Object> field = new LinkedHashMap<>();
                field.put("field", str(f.get("field_name")));
                field.put("label", str(f.get("field_text")));
                fields.add(field);
            }
            ds.put("fields", fields);
            datasets.add(ds);
        }
        result.put("datasets", datasets);
        return result;
    }

    @Override
    public Map<String, Object> previewData(String id, Integer limit) {
        Map<String, Object> report = queryReport(id);
        if (report == null) {
            throw new IllegalArgumentException("积木报表不存在：" + id);
        }
        List<Map<String, Object>> dbRows = jdbcTemplate.queryForList(
                "SELECT db_code, db_dyn_sql, db_source FROM jimu_report_db WHERE jimu_report_id = ? ORDER BY create_time ASC, id ASC LIMIT 1",
                id);
        if (dbRows.isEmpty()) {
            throw new IllegalArgumentException("该报表没有数据集");
        }
        String sql = str(dbRows.get(0).get("db_dyn_sql")).trim();
        validateReadOnlySql(sql);
        int maxRows = limit == null || limit <= 0 ? 10 : Math.min(limit, PREVIEW_MAX_ROWS);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("reportId", id);
        result.put("dbCode", str(dbRows.get(0).get("db_code")));
        result.put("sql", sql);
        result.put("limit", maxRows);
        List<String> columns = new ArrayList<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        Connection conn = null;
        try {
            conn = openDatasetConnection(str(dbRows.get(0).get("db_source")));
            boolean oldReadOnly = conn.isReadOnly();
            conn.setReadOnly(true);
            tuneMysqlSession(conn);
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setMaxRows(maxRows);
                ps.setQueryTimeout(PREVIEW_QUERY_TIMEOUT_SECONDS);
                try (ResultSet rs = ps.executeQuery()) {
                    ResultSetMetaData meta = rs.getMetaData();
                    int count = meta.getColumnCount();
                    for (int i = 1; i <= count; i++) {
                        columns.add(meta.getColumnLabel(i));
                    }
                    while (rs.next() && rows.size() < maxRows) {
                        Map<String, Object> row = new LinkedHashMap<>();
                        for (int i = 1; i <= count; i++) {
                            Object val = rs.getObject(i);
                            if (val instanceof Timestamp) {
                                val = val.toString();
                            }
                            row.put(columns.get(i - 1), val == null ? null : abbreviate(val.toString(), 120));
                        }
                        rows.add(row);
                    }
                }
            } catch (Exception e) {
                throw new IllegalArgumentException("数据集查询失败：" + abbreviate(StrUtil.blankToDefault(e.getMessage(), e.getClass().getSimpleName()), 200));
            } finally {
                try {
                    conn.setReadOnly(oldReadOnly);
                } catch (Exception ignored) {
                }
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("数据库连接失败：" + e.getMessage());
        } finally {
            if (conn != null) {
                try {
                    conn.close();
                } catch (Exception ignored) {
                }
            }
        }
        result.put("columns", columns);
        result.put("rows", rows);
        result.put("rowCount", rows.size());
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteReport(String id) {
        Map<String, Object> report = queryReport(id);
        if (report == null) {
            throw new IllegalArgumentException("积木报表不存在：" + id);
        }
        List<Map<String, Object>> dbRows = jdbcTemplate.queryForList(
                "SELECT id FROM jimu_report_db WHERE jimu_report_id = ?", id);
        for (Map<String, Object> db : dbRows) {
            jdbcTemplate.update("DELETE FROM jimu_report_db_field WHERE jimu_report_db_id = ?", str(db.get("id")));
        }
        jdbcTemplate.update("DELETE FROM jimu_report_db WHERE jimu_report_id = ?", id);
        jdbcTemplate.update("DELETE FROM jimu_report_share WHERE report_id = ?", id);
        jdbcTemplate.update("DELETE FROM jimu_report WHERE id = ?", id);
    }

    // ==================== 数据源同步 ====================

    /**
     * 宽表引用的建模数据源（ai1_ontology_datasource）同步为积木报表数据源（jimu_report_data_source）
     * 返回积木数据源编号；默认主库（datasourceId 为空或 0）返回空串，表示使用积木默认数据源
     */
    private String ensureJimuDataSource(Long datasourceId, Long userId) {
        if (datasourceId == null || datasourceId <= 0) {
            return "";
        }
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM ai1_ontology_datasource WHERE id = ? AND deleted = 0", datasourceId);
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("宽表引用的建模数据源不存在：" + datasourceId);
        }
        Map<String, Object> ds = rows.get(0);
        String id = IdUtil.getSnowflakeNextIdStr();
        String code = "mdl_ds_" + datasourceId;
        String name = truncate(StrUtil.blankToDefault(str(ds.get("name")), "建模数据源") + "（建模）", 100);
        String dbType = jimuDbType(str(ds.get("db_type")));
        String driver = StrUtil.blankToDefault(str(ds.get("driver_class")), defaultDriver(dbType));
        String dbUrl = mysqlSessionUrl(str(ds.get("jdbc_url")));
        String dbUsername = str(ds.get("username"));
        String dbPassword = decryptDatasourcePassword(str(ds.get("password")));
        String operator = userId == null ? null : String.valueOf(userId);
        List<Map<String, Object>> exist = jdbcTemplate.queryForList(
                "SELECT id FROM jimu_report_data_source WHERE code = ?", code);
        if (!exist.isEmpty()) {
            // 已同步过：刷新连接配置（尤其是带会话调优参数的 JDBC URL），保证已有报表也能受益
            String existId = str(exist.get(0).get("id"));
            jdbcTemplate.update("UPDATE jimu_report_data_source SET name = ?, db_type = ?, db_driver = ?, db_url = ?, "
                            + "db_username = ?, db_password = ?, update_by = ?, update_time = ? WHERE id = ?",
                    name, dbType, driver, dbUrl, dbUsername, dbPassword, operator, new Date(), existId);
            return existId;
        }
        Date now = new Date();
        Long tenantId = TenantContextHolder.getTenantId();
        jdbcTemplate.update("INSERT INTO jimu_report_data_source (id, name, report_id, code, remark, db_type, db_driver, "
                        + "db_url, db_username, db_password, create_by, create_time, update_by, update_time, connect_times, tenant_id, type) "
                        + "VALUES (?, ?, '', ?, '由建模数据源自动同步（宽表构建报表）', ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, 'report')",
                id, name, code, dbType, driver, dbUrl, dbUsername, dbPassword, operator, now, operator, now,
                tenantId == null ? null : String.valueOf(tenantId));
        log.info("[ensureJimuDataSource][建模数据源({}) 已同步为积木数据源 id={} code={}]", datasourceId, id, code);
        return id;
    }

    /**
     * MySQL / MariaDB JDBC URL 追加会话级调优参数（tmp_table_size 等），已有 sessionVariables 时原样返回。
     * 积木报表通过 jimu_report_data_source.db_url 建立连接池，这些会话参数随连接生效，避免复杂宽表查询临时表落盘。
     */
    static String mysqlSessionUrl(String jdbcUrl) {
        if (StrUtil.isBlank(jdbcUrl)) {
            return jdbcUrl;
        }
        String lower = jdbcUrl.toLowerCase();
        if (!(lower.startsWith("jdbc:mysql:") || lower.startsWith("jdbc:mariadb:"))) {
            return jdbcUrl;
        }
        if (lower.contains("sessionvariables=")) {
            return jdbcUrl;
        }
        String sep = jdbcUrl.endsWith("&") || jdbcUrl.endsWith("?") ? ""
                : (jdbcUrl.contains("?") ? "&" : "?");
        return jdbcUrl + sep + MYSQL_SESSION_VARIABLES;
    }

    /** 会话级调优（仅 MySQL / MariaDB 生效，失败时忽略） */
    private static void tuneMysqlSession(Connection conn) {
        try {
            try (java.sql.Statement stmt = conn.createStatement()) {
                for (String sql : MYSQL_SESSION_TUNING_SQL) {
                    stmt.execute(sql);
                }
            }
        } catch (Exception ignored) {
            // 非 MySQL 或驱动不支持时忽略
        }
    }

    /** 建模数据库类型 → 积木报表数据源类型 */
    private static String jimuDbType(String modelingType) {
        switch (StrUtil.blankToDefault(modelingType, "mysql").toLowerCase()) {
            case "sqlserver":
                return "SQLSERVER";
            case "oracle":
                return "ORACLE";
            case "postgresql":
                return "POSTGRE";
            case "dm":
                return "DM";
            case "mysql":
            default:
                return "MYSQL5.7";
        }
    }

    private static String defaultDriver(String jimuDbType) {
        switch (jimuDbType) {
            case "SQLSERVER":
                return "com.microsoft.sqlserver.jdbc.SQLServerDriver";
            case "ORACLE":
                return "oracle.jdbc.OracleDriver";
            case "POSTGRE":
                return "org.postgresql.Driver";
            case "DM":
                return "dm.jdbc.driver.DmDriver";
            case "MYSQL5.7":
            default:
                return "com.mysql.cj.jdbc.Driver";
        }
    }

    /** 按数据集的 db_source 打开连接：为空走默认数据源，否则按积木数据源配置建立连接 */
    private Connection openDatasetConnection(String dbSource) throws Exception {
        if (StrUtil.isBlank(dbSource)) {
            return dataSource.getConnection();
        }
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT db_driver, db_url, db_username, db_password FROM jimu_report_data_source WHERE id = ?", dbSource);
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("积木报表引用的数据源不存在：" + dbSource);
        }
        Map<String, Object> ds = rows.get(0);
        String driver = str(ds.get("db_driver"));
        if (StrUtil.isNotBlank(driver)) {
            Class.forName(driver);
        }
        DriverManager.setLoginTimeout(5);
        return DriverManager.getConnection(str(ds.get("db_url")), str(ds.get("db_username")), str(ds.get("db_password")));
    }

    /** 解密建模数据源密码（与建模模块一致，AES + mybatis-plus.encryptor.password） */
    private String decryptDatasourcePassword(String value) {
        if (StrUtil.isBlank(value) || StrUtil.isBlank(encryptKey)) {
            return StrUtil.nullToEmpty(value);
        }
        try {
            return SecureUtil.aes(encryptKey.getBytes()).decryptStr(value);
        } catch (Exception e) {
            log.warn("[decryptDatasourcePassword][数据源密码解密失败，按明文使用]");
            return value;
        }
    }

    // ==================== 内部辅助 ====================

    private Map<String, Object> queryReport(String id) {
        if (StrUtil.isBlank(id)) {
            return null;
        }
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, code, name, note, type, create_time, update_time, tenant_id FROM jimu_report "
                        + "WHERE id = ? AND del_flag = 0", id);
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, Object> row = rows.get(0);
        // 租户隔离：当前租户与报表租户不一致时按不存在处理
        Long tenantId = TenantContextHolder.getTenantId();
        String rowTenant = str(row.get("tenant_id"));
        if (tenantId != null && StrUtil.isNotBlank(rowTenant) && !String.valueOf(tenantId).equals(rowTenant)) {
            return null;
        }
        return row;
    }

    /** 读取 SQL 结果元数据（不返回数据），用于按字段生成报表 */
    private List<Map<String, Object>> describeColumns(String sql) {
        validateReadOnlySql(sql);
        List<Map<String, Object>> columns = new ArrayList<>();
        String probeSql = "SELECT * FROM (" + stripTrailingSemicolon(sql) + ") jimu_ds_meta WHERE 1 = 0";
        try (Connection conn = dataSource.getConnection()) {
            boolean oldReadOnly = conn.isReadOnly();
            conn.setReadOnly(true);
            try (PreparedStatement ps = conn.prepareStatement(probeSql)) {
                ps.setQueryTimeout(30);
                try (ResultSet rs = ps.executeQuery()) {
                    ResultSetMetaData meta = rs.getMetaData();
                    for (int i = 1; i <= meta.getColumnCount(); i++) {
                        Map<String, Object> col = new LinkedHashMap<>();
                        col.put("name", meta.getColumnLabel(i));
                        col.put("type", meta.getColumnTypeName(i));
                        columns.add(col);
                    }
                }
            } finally {
                try {
                    conn.setReadOnly(oldReadOnly);
                } catch (Exception ignored) {
                }
            }
        } catch (Exception e) {
            throw new IllegalArgumentException("SQL 校验失败：" + abbreviate(StrUtil.blankToDefault(e.getMessage(), e.getClass().getSimpleName()), 200));
        }
        return columns;
    }

    /**
     * 将 SQL 中的 JDBC 占位符 ? 按参数顺序替换为 SQL 字面量（积木报表数据集不支持 ? 占位符绑定）
     * 跳过单引号 / 双引号 / 反引号内的 ? 以及注释
     */
    static String inlineParams(String sql, List<Object> params) {
        if (sql == null) {
            return null;
        }
        if (params == null || params.isEmpty()) {
            if (sql.indexOf('?') >= 0) {
                throw new IllegalArgumentException("SQL 含参数占位符但缺少参数值，无法生成数据集");
            }
            return sql;
        }
        StringBuilder sb = new StringBuilder(sql.length() + 32);
        int paramIndex = 0;
        boolean inSingle = false, inDouble = false, inBacktick = false;
        boolean inLineComment = false, inBlockComment = false;
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            char next = i + 1 < sql.length() ? sql.charAt(i + 1) : '\0';
            if (inLineComment) {
                sb.append(c);
                if (c == '\n') {
                    inLineComment = false;
                }
                continue;
            }
            if (inBlockComment) {
                sb.append(c);
                if (c == '*' && next == '/') {
                    sb.append(next);
                    i++;
                    inBlockComment = false;
                }
                continue;
            }
            if (!inSingle && !inDouble && !inBacktick) {
                if (c == '-' && next == '-') {
                    sb.append(c).append(next);
                    i++;
                    inLineComment = true;
                    continue;
                }
                if (c == '/' && next == '*') {
                    sb.append(c).append(next);
                    i++;
                    inBlockComment = true;
                    continue;
                }
                if (c == '?') {
                    if (paramIndex >= params.size()) {
                        throw new IllegalArgumentException("SQL 参数占位符数量多于参数值数量");
                    }
                    sb.append(sqlLiteral(params.get(paramIndex++)));
                    continue;
                }
            }
            // 字符串 / 标识符内的转义（反斜杠或双写引号）
            if ((inSingle || inDouble) && c == '\\' && next != '\0') {
                sb.append(c).append(next);
                i++;
                continue;
            }
            if (c == '\'' && !inDouble && !inBacktick) {
                inSingle = !inSingle;
            } else if (c == '"' && !inSingle && !inBacktick) {
                inDouble = !inDouble;
            } else if (c == '`' && !inSingle && !inDouble) {
                inBacktick = !inBacktick;
            }
            sb.append(c);
        }
        if (paramIndex != params.size()) {
            throw new IllegalArgumentException("SQL 参数占位符数量与参数值数量不一致");
        }
        return sb.toString();
    }

    /** 参数值 → SQL 字面量（只读查询使用） */
    static String sqlLiteral(Object value) {
        if (value == null) {
            return "NULL";
        }
        if (value instanceof Number) {
            return value.toString();
        }
        if (value instanceof Boolean) {
            return ((Boolean) value) ? "1" : "0";
        }
        if (value instanceof Date) {
            return "'" + new Timestamp(((Date) value).getTime()) + "'";
        }
        if (value instanceof java.time.temporal.TemporalAccessor) {
            return "'" + value.toString().replace("T", " ") + "'";
        }
        String text = String.valueOf(value);
        text = text.replace("\\", "\\\\").replace("'", "''");
        return "'" + text + "'";
    }

    private void validateReadOnlySql(String sql) {
        if (StrUtil.isBlank(sql)) {
            throw new IllegalArgumentException("SQL 不能为空");
        }
        String trimmed = sql.trim();
        String lower = trimmed.toLowerCase();
        if (!(lower.startsWith("select") || lower.startsWith("with") || lower.startsWith("("))) {
            throw new IllegalArgumentException("只允许只读查询 SQL（SELECT / WITH）");
        }
        String noTail = stripTrailingSemicolon(trimmed);
        if (noTail.contains(";")) {
            throw new IllegalArgumentException("SQL 只允许单条语句，不能包含多个语句");
        }
        // 关键字校验前先剔除字符串字面量，避免字段值/别名里的关键字误报
        if (UNSAFE_SQL.matcher(stripSqlLiterals(noTail)).find()) {
            throw new IllegalArgumentException("SQL 包含不允许的写操作关键字，只允许只读查询");
        }
    }

    /** 把字符串字面量内容替换为空串（保留引号位置结构），用于关键字校验 */
    private static String stripSqlLiterals(String sql) {
        StringBuilder sb = new StringBuilder(sql.length());
        boolean inSingle = false;
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (inSingle) {
                if (c == '\\' && i + 1 < sql.length()) {
                    i++;
                    continue;
                }
                if (c == '\'') {
                    if (i + 1 < sql.length() && sql.charAt(i + 1) == '\'') {
                        i++;
                        continue;
                    }
                    inSingle = false;
                    sb.append('\'');
                }
                continue;
            }
            if (c == '\'') {
                inSingle = true;
                sb.append('\'');
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    private static String stripTrailingSemicolon(String sql) {
        String s = sql.trim();
        while (s.endsWith(";")) {
            s = s.substring(0, s.length() - 1).trim();
        }
        return s;
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max);
    }

    private static String abbreviate(String text, int max) {
        if (text == null) {
            return null;
        }
        String s = text.replaceAll("\\s+", " ").trim();
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    private static String timeStr(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Date) {
            return new Timestamp(((Date) value).getTime()).toString();
        }
        return String.valueOf(value);
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static Long longVal(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        try {
            return Long.parseLong(String.valueOf(value).trim());
        } catch (Exception e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> asMapList(Object value) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    result.add((Map<String, Object>) map);
                }
            }
        }
        return result;
    }

    private static List<Object> asList(Object value) {
        List<Object> result = new ArrayList<>();
        if (value instanceof List<?> list) {
            result.addAll(list);
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> asStringMap(Object value) {
        Map<String, String> result = new LinkedHashMap<>();
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    result.put(String.valueOf(entry.getKey()), String.valueOf(entry.getValue()));
                }
            }
        }
        return result;
    }

}
