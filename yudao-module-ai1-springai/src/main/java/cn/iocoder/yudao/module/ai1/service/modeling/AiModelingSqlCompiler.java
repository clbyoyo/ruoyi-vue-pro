package cn.iocoder.yudao.module.ai1.service.modeling;

import cn.hutool.json.JSONUtil;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 可视化建模 IR 编译器：把画布 nodes/edges 编译为方言 SQL，同时产出字段血缘。
 *
 * <p>IR 约定（与前端 DragModeler 风格画布一致）：</p>
 * <ul>
 *   <li>源节点：table / excel / rest / model，无输入，1 个输出；</li>
 *   <li>单目算子：filter / project / aggregate / sort / distinct / arithmetic / date / limit / sql，1 路输入；</li>
 *   <li>双目算子：join / union / intersect / except，2 路输入；JOIN 左右表按上游节点 x 坐标判定（靠左为左表）；</li>
 *   <li>输出节点：没有出边的末端节点，多个末端时取节点顺序中最后一个。</li>
 * </ul>
 *
 * @author yudao
 */
@Component
public class AiModelingSqlCompiler {

    public static final Set<String> SOURCE_TYPES = Set.of("table", "excel", "rest", "model");
    public static final Set<String> BINARY_TYPES = Set.of("join", "union", "intersect", "except");
    public static final Set<String> OPERATOR_TYPES = Set.of("filter", "project", "aggregate", "sort", "distinct",
            "arithmetic", "date", "limit", "sql");

    public static final Map<String, String> TYPE_LABELS = new LinkedHashMap<>();

    static {
        TYPE_LABELS.put("table", "数据表");
        TYPE_LABELS.put("excel", "Excel 注册表");
        TYPE_LABELS.put("rest", "RESTful 接口");
        TYPE_LABELS.put("model", "已发布模型");
        TYPE_LABELS.put("join", "关联");
        TYPE_LABELS.put("filter", "过滤");
        TYPE_LABELS.put("project", "输出");
        TYPE_LABELS.put("aggregate", "聚合");
        TYPE_LABELS.put("sort", "排序");
        TYPE_LABELS.put("distinct", "去重");
        TYPE_LABELS.put("intersect", "交集");
        TYPE_LABELS.put("except", "差集");
        TYPE_LABELS.put("union", "合并");
        TYPE_LABELS.put("arithmetic", "算术");
        TYPE_LABELS.put("date", "日期");
        TYPE_LABELS.put("limit", "限制");
        TYPE_LABELS.put("sql", "SQL");
    }

    /** 算术表达式函数白名单（19 个；白名单外一律拒绝） */
    public static final Set<String> ARITH_FUNCTIONS = Set.of("SUM", "COUNT", "AVG", "MAX", "MIN", "COALESCE", "ROUND",
            "CONCAT", "SUBSTRING", "UPPER", "LOWER", "TRIM", "LENGTH", "NOW", "YEAR", "MONTH", "DAY", "DATEDIFF", "IFNULL");
    /** 日期节点支持的函数（14 种） */
    public static final Set<String> DATE_FUNCTIONS = Set.of("YEAR", "MONTH", "DAY", "HOUR", "MINUTE", "SECOND", "DATE",
            "DATE_FORMAT", "QUARTER", "WEEK", "DAYOFWEEK", "DATE_ADD", "DATE_SUB", "DATEDIFF");

    private static final Set<String> ALLOWED_SQL_WORDS = Set.of("AND", "OR", "NOT", "NULL", "CASE", "WHEN", "THEN", "ELSE",
            "END", "TRUE", "FALSE", "IS", "IN", "LIKE", "BETWEEN", "DISTINCT", "AS");

    private static final Pattern ARITH_TOKEN = Pattern.compile("(?<str>'(?:[^']|'')*')|(?<id>[A-Za-z_\\u4e00-\\u9fa5][A-Za-z0-9_$\\u4e00-\\u9fa5]*)");
    private static final Set<String> SQL_WORDS = Set.of("AND", "OR", "NOT", "NULL", "CASE", "WHEN", "THEN", "ELSE", "END",
            "TRUE", "FALSE", "IS", "IN", "LIKE", "BETWEEN", "DISTINCT", "AS", "ROUND", "ABS", "COALESCE", "IFNULL",
            "NULLIF", "GREATEST", "LEAST", "CONCAT", "LOWER", "UPPER", "TRIM", "SUBSTRING", "LENGTH", "FLOOR", "CEIL",
            "MOD", "POWER", "IF", "CAST", "DATE", "YEAR", "MONTH", "DAY");

    // ==================== 数据结构 ====================

    public static class Col {
        public String name;
        public String type;
        public List<String> sources = new ArrayList<>();

        public Col(String name, String type, List<String> sources) {
            this.name = name;
            this.type = type;
            this.sources = sources == null ? new ArrayList<>() : new ArrayList<>(sources);
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", name);
            m.put("type", type == null ? "" : type);
            m.put("sources", sources);
            return m;
        }
    }

    public static class NodeOut {
        public String sql;
        public List<Col> cols;
        /** 本节点 SQL 中 ? 占位符对应的绑定参数（按 SQL 内出现顺序）；节点被多处内联时按出现次数重复携带 */
        public List<Object> params = new ArrayList<>();

        public NodeOut(String sql, List<Col> cols) {
            this.sql = sql;
            this.cols = cols == null ? new ArrayList<>() : cols;
        }
    }

    public static class CompileOutcome {
        public boolean ok;
        public String sql;
        /** SQL 中 ? 占位符对应的绑定参数（按出现顺序） */
        public List<Object> params = new ArrayList<>();
        public String outputNodeId;
        public String dialect;
        public List<String> errors = new ArrayList<>();
        public List<Col> columns = new ArrayList<>();
        /** 血缘：{outputNodeId, tables:[], outputColumns:[], nodes:[]} */
        public Map<String, Object> lineage = new LinkedHashMap<>();
        /** nodeId -> lineage record */
        public Map<String, Object> lineageNodes = new LinkedHashMap<>();
        /** 输出组件（project）开启「生成实体表」后解析出的实体表：nodeId / componentName / tableName */
        public List<Map<String, Object>> entityTables = new ArrayList<>();
        /** 本次编译实际注入的行级权限过滤条件：[{tableName, datasourceId, logic, rules}] */
        public List<Map<String, Object>> rowFilters = new ArrayList<>();
    }

    public static class CompileException extends RuntimeException {
        public CompileException(String message) {
            super(message);
        }
    }

    // ==================== JSON 小工具 ====================

    @SuppressWarnings("unchecked")
    public static Map<String, Object> asMap(Object o) {
        if (o instanceof Map) {
            return (Map<String, Object>) o;
        }
        if (o instanceof String && JSONUtil.isTypeJSONObject((String) o)) {
            return JSONUtil.parseObj(o);
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> asMapList(Object o) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (o instanceof Collection) {
            for (Object item : (Collection<Object>) o) {
                Map<String, Object> m = asMap(item);
                if (m != null) {
                    out.add(m);
                }
            }
        }
        return out;
    }

    public static List<String> asStringList(Object o) {
        List<String> out = new ArrayList<>();
        if (o instanceof Collection) {
            for (Object item : (Collection<?>) o) {
                if (item instanceof Map) {
                    Map<String, Object> m = asMap(item);
                    String f = str(m.get("field") != null ? m.get("field") : m.get("name"));
                    if (!f.isEmpty()) {
                        out.add(f);
                    }
                } else if (item != null && !str(item).isEmpty()) {
                    out.add(str(item));
                }
            }
        }
        return out;
    }

    /** SQL 节点声明的输出列：支持字符串数组或 [{name,type}] */
    public static List<Map<String, Object>> sqlOutputColumns(Map<String, Object> data) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (data == null) {
            return out;
        }
        Object raw = data.get("outputColumns");
        if (!(raw instanceof Collection)) {
            return out;
        }
        for (Object item : (Collection<?>) raw) {
            String name = "";
            String type = "";
            if (item instanceof Map) {
                Map<String, Object> m = asMap(item);
                name = str(m.get("name"));
                if (!str(m.get("type")).isEmpty()) {
                    type = str(m.get("type"));
                }
            } else if (item != null) {
                name = str(item);
            }
            if (!name.isEmpty()) {
                Map<String, Object> c = new LinkedHashMap<>();
                c.put("name", name);
                c.put("type", type);
                out.add(c);
            }
        }
        return out;
    }

    public static List<Map<String, Object>> nodesOf(Map<String, Object> graph) {
        return graph == null ? new ArrayList<>() : asMapList(graph.get("nodes"));
    }

    public static List<Map<String, Object>> edgesOf(Map<String, Object> graph) {
        return graph == null ? new ArrayList<>() : asMapList(graph.get("edges"));
    }

    public static String str(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }

    public static Long longVal(Object o) {
        if (o instanceof Number) {
            return ((Number) o).longValue();
        }
        String s = str(o);
        if (s.isEmpty()) {
            return null;
        }
        try {
            return (long) Double.parseDouble(s);
        } catch (Exception e) {
            return null;
        }
    }

    public static Integer intVal(Object o, Integer def) {
        Long l = longVal(o);
        if (l == null) {
            return def;
        }
        return l.intValue();
    }

    public static boolean boolVal(Object o, boolean def) {
        if (o == null) {
            return def;
        }
        if (o instanceof Boolean) {
            return (Boolean) o;
        }
        String s = str(o);
        if (s.isEmpty()) {
            return def;
        }
        return "true".equalsIgnoreCase(s) || "1".equals(s) || "yes".equalsIgnoreCase(s);
    }

    /** 去掉实体字段里的函数包裹（如 COUNT/SUM）后取字段名 */
    public static String nodeLabel(Map<String, Object> node) {
        Map<String, Object> data = asMap(node.get("data"));
        String label = data == null ? "" : str(data.get("label"));
        if (!label.isEmpty()) {
            return label;
        }
        return TYPE_LABELS.getOrDefault(str(node.get("type")), str(node.get("type")));
    }

    /**
     * 解析输出组件（project）的实体表配置：
     * data.entityTable=true 时输出实体表；data.entityTableName 未指定时以当前组件名称（data.label）作为表名。
     */
    public static List<Map<String, Object>> resolveEntityTables(Map<String, Object> graph) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> n : nodesOf(graph)) {
            if (!"project".equals(str(n.get("type")))) {
                continue;
            }
            Map<String, Object> data = asMap(n.get("data"));
            if (data == null || !boolVal(data.get("entityTable"), false)) {
                continue;
            }
            String componentName = str(data.get("label"));
            if (componentName.isEmpty()) {
                componentName = TYPE_LABELS.getOrDefault("project", "输出");
            }
            String specified = str(data.get("entityTableName"));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("nodeId", str(n.get("id")));
            m.put("componentName", componentName);
            m.put("tableName", specified.isEmpty() ? componentName : specified);
            m.put("tableNameSpecified", !specified.isEmpty());
            m.put("entityTable", true);
            out.add(m);
        }
        return out;
    }

    public static boolean isNumericType(String type) {
        if (type == null) {
            return false;
        }
        String t = type.toLowerCase(Locale.ROOT);
        return t.contains("int") || t.contains("dec") || t.contains("num") || t.contains("double") || t.contains("float")
                || t.contains("real") || t.contains("serial");
    }

    // ==================== 编译入口 ====================

    public CompileOutcome compile(Map<String, Object> graph, String dialect,
                                  Function<Long, Map<String, Object>> sourceLoader,
                                  Function<Long, Map<String, Object>> modelLoader) {
        return compile(graph, dialect, sourceLoader, modelLoader, null);
    }

    /**
     * 编译入口（支持表级行级权限过滤）。
     *
     * @param tableRowFilterLoader 按 "数据源id:表名" 返回当前用户在该表上的行级规则列表；
     *                             每条规则 {logic: AND/OR, conditions:[{field, op, value}]}；
     *                             多条规则之间取 OR（多角色并集）；返回空表示不作行级限制；
     *                             传 null 表示忽略行级权限（用于发布快照等全局产物）
     */
    public CompileOutcome compile(Map<String, Object> graph, String dialect,
                                  Function<Long, Map<String, Object>> sourceLoader,
                                  Function<Long, Map<String, Object>> modelLoader,
                                  Function<String, List<Map<String, Object>>> tableRowFilterLoader) {
        CompileOutcome out = new CompileOutcome();
        out.dialect = normalizeDialect(dialect);
        List<Map<String, Object>> nodes = nodesOf(graph);
        List<Map<String, Object>> edges = edgesOf(graph);
        if (nodes.isEmpty()) {
            out.ok = false;
            out.errors.add("IR_EMPTY_GRAPH|画布为空，请先添加数据表或模型");
            return out;
        }
        LinkedHashMap<String, Map<String, Object>> nodeMap = new LinkedHashMap<>();
        for (Map<String, Object> n : nodes) {
            String id = str(n.get("id"));
            if (id.isEmpty()) {
                out.errors.add("IR_NODE_ID_EMPTY|存在缺少 id 的节点");
                continue;
            }
            if (nodeMap.put(id, n) != null) {
                out.errors.add("IR_DUPLICATE_NODE_ID|节点 id 重复：" + id);
            }
        }
        if (!out.errors.isEmpty()) {
            out.ok = false;
            return out;
        }
        for (Map<String, Object> e : edges) {
            String s = str(e.get("source"));
            String t = str(e.get("target"));
            if (!nodeMap.containsKey(s)) {
                out.errors.add("IR_UNKNOWN_NODE_REF|连线引用了不存在的节点：" + s);
            }
            if (!nodeMap.containsKey(t)) {
                out.errors.add("IR_UNKNOWN_NODE_REF|连线引用了不存在的节点：" + t);
            }
        }
        if (!out.errors.isEmpty()) {
            out.ok = false;
            return out;
        }
        List<String> cycle = findCycle(nodeMap, edges);
        if (!cycle.isEmpty()) {
            out.ok = false;
            out.errors.add("IR_CYCLE|画布存在循环依赖：" + String.join(" → ", cycle));
            return out;
        }
        try {
            Ctx ctx = new Ctx(out.dialect, nodeMap, edges, sourceLoader, modelLoader, out, "",
                    false, tableRowFilterLoader);
            String outputId = findOutputNode(nodeMap, edges);
            NodeOut res = ctx.compileNode(outputId);
            out.sql = res.sql;
            out.outputNodeId = outputId;
            out.columns = res.cols;
            out.params = new ArrayList<>(res.params);
            out.ok = true;
            buildLineage(out, nodeMap, edges, outputId, res.cols);
            out.entityTables = resolveEntityTables(graph);
        } catch (CompileException ex) {
            out.ok = false;
            out.errors.add(ex.getMessage());
        }
        return out;
    }

    public static String normalizeDialect(String dialect) {
        String d = str(dialect).toLowerCase(Locale.ROOT);
        if (d.equals("postgres") || d.equals("postgresql") || d.equals("pg")) {
            return "postgresql";
        }
        if (d.equals("duckdb")) {
            return "duckdb";
        }
        if (d.equals("oracle") || d.equals("ora")) {
            return "oracle";
        }
        if (d.equals("dm") || d.equals("dameng") || d.equals("达梦")) {
            return "dm";
        }
        return "mysql";
    }

    /** 返回表达式中第一个不在白名单内的函数名；无则返回 null */
    public static String findDisallowedFunction(String expr) {
        if (expr == null || expr.isEmpty()) {
            return null;
        }
        Matcher m = Pattern.compile("([A-Za-z_][A-Za-z0-9_]*)\\s*\\(").matcher(expr);
        while (m.find()) {
            String fn = m.group(1).toUpperCase(Locale.ROOT);
            if (!ARITH_FUNCTIONS.contains(fn)) {
                return fn;
            }
        }
        return null;
    }

    public static String findOutputNode(Map<String, Map<String, Object>> nodeMap, List<Map<String, Object>> edges) {
        Set<String> hasOut = new HashSet<>();
        for (Map<String, Object> e : edges) {
            hasOut.add(str(e.get("source")));
        }
        String output = null;
        for (Map<String, Object> n : nodeMap.values()) {
            String id = str(n.get("id"));
            if (!hasOut.contains(id)) {
                output = id;
            }
        }
        if (output == null) {
            throw new CompileException("画布存在循环依赖，找不到输出节点");
        }
        return output;
    }

    private static List<String> findCycle(Map<String, Map<String, Object>> nodeMap, List<Map<String, Object>> edges) {
        Map<String, List<String>> next = new HashMap<>();
        for (Map<String, Object> e : edges) {
            next.computeIfAbsent(str(e.get("source")), k -> new ArrayList<>()).add(str(e.get("target")));
        }
        Map<String, Integer> color = new HashMap<>();
        List<String> stack = new ArrayList<>();
        List<String> found = new ArrayList<>();
        for (String id : nodeMap.keySet()) {
            if (dfsCycle(id, next, color, stack, found)) {
                return found;
            }
        }
        return Collections.emptyList();
    }

    private static boolean dfsCycle(String id, Map<String, List<String>> next, Map<String, Integer> color,
                                    List<String> stack, List<String> found) {
        Integer c = color.get(id);
        if (c != null && c == 1) {
            int idx = stack.indexOf(id);
            found.addAll(stack.subList(idx, stack.size()));
            found.add(id);
            return true;
        }
        if (c != null && c == 2) {
            return false;
        }
        color.put(id, 1);
        stack.add(id);
        for (String t : next.getOrDefault(id, Collections.emptyList())) {
            if (dfsCycle(t, next, color, stack, found)) {
                return true;
            }
        }
        stack.remove(stack.size() - 1);
        color.put(id, 2);
        return false;
    }

    private void buildLineage(CompileOutcome out, Map<String, Map<String, Object>> nodeMap,
                              List<Map<String, Object>> edges, String outputId, List<Col> outputCols) {
        List<Map<String, Object>> tables = new ArrayList<>();
        List<Map<String, Object>> nodes = new ArrayList<>();
        // 节点输入（source -> target）与有向边，供前端按加工链路绘制图形化血缘
        Map<String, List<String>> inputsByNode = new HashMap<>();
        List<Map<String, Object>> lineageEdges = new ArrayList<>();
        if (edges != null) {
            for (Map<String, Object> e : edges) {
                String source = str(e.get("source"));
                String target = str(e.get("target"));
                if (source.isEmpty() || target.isEmpty()) {
                    continue;
                }
                inputsByNode.computeIfAbsent(target, k -> new ArrayList<>()).add(source);
                Map<String, Object> le = new LinkedHashMap<>();
                le.put("source", source);
                le.put("target", target);
                String handle = str(e.get("targetHandle"));
                if (!handle.isEmpty()) {
                    le.put("targetHandle", handle);
                }
                lineageEdges.add(le);
            }
        }
        for (Map<String, Object> n : nodeMap.values()) {
            String id = str(n.get("id"));
            String type = str(n.get("type"));
            Map<String, Object> rec = new LinkedHashMap<>();
            rec.put("id", id);
            rec.put("type", type);
            rec.put("label", nodeLabel(n));
            rec.put("inputs", inputsByNode.getOrDefault(id, Collections.emptyList()));
            Object lg = out.lineageNodes.get(id);
            if (lg != null) {
                rec.put("outputColumns", lg);
            }
            nodes.add(rec);
            if (SOURCE_TYPES.contains(type)) {
                Map<String, Object> data = asMap(n.get("data"));
                String tableName = data == null ? "" : str(data.getOrDefault("tableName", data.get("label")));
                rec.put("tableName", tableName);
                Map<String, Object> t = new LinkedHashMap<>();
                t.put("nodeId", id);
                t.put("kind", type);
                t.put("label", nodeLabel(n));
                t.put("tableName", tableName);
                t.put("datasourceId", data == null ? null : data.get("datasourceId"));
                tables.add(t);
            }
        }
        Map<String, Object> lineage = new LinkedHashMap<>();
        lineage.put("outputNodeId", outputId);
        lineage.put("tables", tables);
        lineage.put("nodes", nodes);
        lineage.put("edges", lineageEdges);
        List<Map<String, Object>> oc = new ArrayList<>();
        for (Col c : outputCols) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", c.name);
            m.put("type", c.type);
            m.put("sources", c.sources);
            oc.add(m);
        }
        lineage.put("outputColumns", oc);
        out.lineage = lineage;
    }

    // ==================== 校验 ====================

    public Map<String, Object> validate(Map<String, Object> graph) {
        List<Map<String, Object>> errors = new ArrayList<>();
        List<Map<String, Object>> warnings = new ArrayList<>();
        List<Map<String, Object>> nodes = nodesOf(graph);
        List<Map<String, Object>> edges = edgesOf(graph);
        if (nodes.isEmpty()) {
            addIssue(errors, "IR_EMPTY_GRAPH", "画布为空，请先从左侧拖入数据表或模型");
        }
        LinkedHashMap<String, Map<String, Object>> nodeMap = new LinkedHashMap<>();
        for (Map<String, Object> n : nodes) {
            String id = str(n.get("id"));
            if (id.isEmpty()) {
                addIssue(errors, "IR_NODE_ID_EMPTY", "存在缺少 id 的节点");
                continue;
            }
            if (nodeMap.put(id, n) != null) {
                addIssue(errors, "IR_DUPLICATE_NODE_ID", "节点 id 重复：" + id);
            }
        }
        for (Map<String, Object> e : edges) {
            String s = str(e.get("source"));
            String t = str(e.get("target"));
            if (!nodeMap.containsKey(s)) {
                addIssue(errors, "IR_UNKNOWN_NODE_REF", "节点引用不存在：" + s);
            }
            if (!nodeMap.containsKey(t)) {
                addIssue(errors, "IR_UNKNOWN_NODE_REF", "节点引用不存在：" + t);
            }
            if (s.equals(t)) {
                addIssue(errors, "IR_CYCLE", "节点不能连接到自己：" + s);
            }
        }
        if (!nodeMap.isEmpty()) {
            List<String> cycle = findCycle(nodeMap, edges);
            if (!cycle.isEmpty()) {
                addIssue(errors, "IR_CYCLE", "画布存在循环依赖：" + String.join(" → ", cycle));
            }
        }
        Map<String, Integer> inDegree = new HashMap<>();
        Map<String, Integer> outDegree = new HashMap<>();
        for (Map<String, Object> e : edges) {
            inDegree.merge(str(e.get("target")), 1, Integer::sum);
            outDegree.merge(str(e.get("source")), 1, Integer::sum);
        }
        for (Map<String, Object> n : nodeMap.values()) {
            String id = str(n.get("id"));
            String type = str(n.get("type"));
            Map<String, Object> data = asMap(n.get("data"));
            if (data == null) {
                data = Collections.emptyMap();
            }
            int in = inDegree.getOrDefault(id, 0);
            String label = nodeLabel(n) + "（" + id + "）";
            if (SOURCE_TYPES.contains(type)) {
                if (in > 0) {
                    addIssue(errors, "IR_SOURCE_HAS_INPUT", "数据源节点不能有输入连线：" + label);
                }
                if ("table".equals(type) && str(data.get("tableName")).isEmpty()) {
                    addIssue(errors, "IR_TABLE_EMPTY", "数据表节点缺少表名：" + label);
                }
                if ("model".equals(type) && longVal(data.get("modelId")) == null) {
                    addIssue(errors, "IR_MODEL_EMPTY", "模型节点缺少引用模型：" + label);
                }
                if (("excel".equals(type) || "rest".equals(type)) && longVal(data.get("sourceId")) == null) {
                    addIssue(errors, "IR_SOURCE_EMPTY", "注册数据源节点缺少 sourceId：" + label);
                }
                Object selectedObj = data.get("selectedFields");
                if (selectedObj instanceof List) {
                    List<?> selected = (List<?>) selectedObj;
                    if (selected.isEmpty()) {
                        addIssue(errors, "IR_SOURCE_NO_FIELD", "节点未选择任何字段：" + label);
                    } else {
                        List<Map<String, Object>> cols = asMapList(data.get("columns"));
                        if (!cols.isEmpty()) {
                            boolean matched = false;
                            for (Map<String, Object> c : cols) {
                                if (selected.contains(str(c.get("name")))) {
                                    matched = true;
                                    break;
                                }
                            }
                            if (!matched) {
                                addIssue(errors, "IR_SOURCE_NO_FIELD", "所选字段均不存在于节点字段列表：" + label);
                            }
                        }
                    }
                }
                continue;
            }
            if (!OPERATOR_TYPES.contains(type) && !BINARY_TYPES.contains(type)) {
                addIssue(errors, "IR_UNKNOWN_TYPE", "未知节点类型：" + type);
                continue;
            }
            if (BINARY_TYPES.contains(type)) {
                if (in < 2) {
                    addIssue(errors, "IR_JOIN_MISSING_INPUT", (BINARY_TYPES.contains(type) ? TYPE_LABELS.get(type) : type)
                            + " 节点需要两路输入，当前 " + in + " 路：" + label);
                } else if (in > 2) {
                    addIssue(errors, "IR_TOO_MANY_INPUTS", TYPE_LABELS.get(type) + " 节点最多两路输入：" + label);
                }
            } else {
                // SQL 节点允许零输入（直接写完整查询），其余单输入算子必须连一路输入
                if (in < 1 && !"sql".equals(type)) {
                    addIssue(errors, "IR_MISSING_INPUT", TYPE_LABELS.get(type) + " 节点缺少输入连线：" + label);
                } else if (in > 1) {
                    addIssue(errors, "IR_TOO_MANY_INPUTS", TYPE_LABELS.get(type) + " 节点仅支持一路输入：" + label);
                }
            }
            if ("join".equals(type)) {
                List<Map<String, Object>> conds = asMapList(data.get("conditions"));
                if (conds.isEmpty()) {
                    addIssue(errors, "IR_JOIN_NO_CONDITION", "关联节点至少需要一个连接条件：" + label);
                }
            }
            if ("filter".equals(type) && asMapList(data.get("conditions")).isEmpty()) {
                addIssue(errors, "IR_FILTER_EMPTY", "过滤节点至少需要一个条件：" + label);
            }
            if ("sort".equals(type) && asMapList(data.get("orders")).isEmpty()) {
                addIssue(errors, "IR_SORT_EMPTY", "排序节点至少需要一个排序字段：" + label);
            }
            if ("aggregate".equals(type)) {
                List<Map<String, Object>> measures = asMapList(data.get("measures"));
                if (measures.isEmpty()) {
                    addIssue(errors, "IR_AGG_NO_MEASURE", "聚合节点至少需要一个度量：" + label);
                }
                Set<String> aliases = new HashSet<>();
                for (Map<String, Object> m : measures) {
                    String alias = str(m.get("alias"));
                    if (alias.isEmpty()) {
                        addIssue(errors, "IR_AGG_EMPTY_ALIAS", "聚合度量别名不能为空：" + label);
                    } else if (!aliases.add(alias.toLowerCase(Locale.ROOT))) {
                        addIssue(errors, "IR_AGG_DUP_ALIAS", "聚合度量别名重复：" + alias + "（" + label + "）");
                    }
                }
                for (String gf : asStringList(data.get("groupBy"))) {
                    if (!gf.isEmpty() && !aliases.add(gf.toLowerCase(Locale.ROOT))) {
                        addIssue(errors, "IR_AGG_DUP_ALIAS", "分组字段与度量别名重复：" + gf + "（" + label + "）");
                    }
                }
            }
            if ("project".equals(type) && asMapList(data.get("fields")).isEmpty()) {
                addIssue(errors, "IR_PROJECT_EMPTY", "输出节点至少选择一个字段：" + label);
            }
            if ("sql".equals(type)) {
                String sql = str(data.get("sql"));
                if (sql.isEmpty()) {
                    addIssue(errors, "IR_SQL_EMPTY", "SQL 节点内容不能为空：" + label);
                } else if (in > 0 && !sql.contains("{{input}}")) {
                    addIssue(errors, "IR_SQL_NO_PLACEHOLDER", "SQL 节点有输入连线时需使用 {{input}} 占位：" + label);
                }
                if (sqlOutputColumns(data).isEmpty()) {
                    addIssue(errors, "IR_SQL_NO_OUTPUT_COLUMNS", "SQL 节点需自行声明输出列（outputColumns）：" + label);
                }
            }
            if ("limit".equals(type) && intVal(data.get("limit"), null) == null) {
                addIssue(errors, "IR_LIMIT_EMPTY", "限制节点需填写行数：" + label);
            }
            if ("arithmetic".equals(type)) {
                if (str(data.get("alias")).isEmpty() || str(data.get("expression")).isEmpty()) {
                    addIssue(errors, "IR_ARITH_EMPTY", "算术节点需填写新字段名与表达式：" + label);
                } else {
                    String bad = findDisallowedFunction(str(data.get("expression")));
                    if (bad != null) {
                        addIssue(errors, "IR_ARITH_FUNC", "算术表达式仅允许白名单函数（19 个），不允许：" + bad + "（" + label + "）");
                    }
                }
            }
            if ("date".equals(type)) {
                if (str(data.get("field")).isEmpty() || str(data.get("alias")).isEmpty()) {
                    addIssue(errors, "IR_DATE_EMPTY", "日期节点需填写日期字段与输出字段名：" + label);
                }
                String df = str(data.get("func")).toUpperCase(Locale.ROOT);
                if (!df.isEmpty() && !DATE_FUNCTIONS.contains(df)) {
                    addIssue(errors, "IR_DATE_FUNC", "不支持的日期函数：" + df + "（" + label + "）");
                }
            }
        }
        // 链路分析：孤立节点 / 多末端
        if (!nodeMap.isEmpty()) {
            List<String> sinks = new ArrayList<>();
            for (String id : nodeMap.keySet()) {
                if (outDegree.getOrDefault(id, 0) == 0) {
                    sinks.add(id);
                }
            }
            if (sinks.isEmpty() && errors.isEmpty()) {
                addIssue(errors, "IR_NO_OUTPUT", "画布中没有输出节点（所有节点都有出边，可能存在环）");
            } else if (sinks.size() > 1) {
                String last = sinks.get(sinks.size() - 1);
                addIssue(warnings, "IR_MULTIPLE_OUTPUT", "画布存在 " + sinks.size() + " 个末端节点，将取最后遍历到的节点作为输出：" + last);
            }
            if (!sinks.isEmpty()) {
                String output = sinks.get(sinks.size() - 1);
                Set<String> reachable = new HashSet<>();
                collectUpstream(output, edges, reachable);
                for (String id : nodeMap.keySet()) {
                    if (!reachable.contains(id)) {
                        addIssue(warnings, "IR_ORPHAN_NODE", "节点未连通到输出链路，运行时会忽略：" + nodeLabel(nodeMap.get(id)) + "（" + id + "）");
                    }
                }
            }
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("ok", errors.isEmpty());
        res.put("errors", errors);
        res.put("warnings", warnings);
        res.put("outputNodeId", nodeMap.isEmpty() ? null : findOutputSafe(nodeMap, edges));
        return res;
    }

    private static String findOutputSafe(Map<String, Map<String, Object>> nodeMap, List<Map<String, Object>> edges) {
        Set<String> hasOut = new HashSet<>();
        for (Map<String, Object> e : edges) {
            hasOut.add(str(e.get("source")));
        }
        String output = null;
        for (String id : nodeMap.keySet()) {
            if (!hasOut.contains(id)) {
                output = id;
            }
        }
        return output;
    }

    private static void collectUpstream(String id, List<Map<String, Object>> edges, Set<String> visited) {
        if (!visited.add(id)) {
            return;
        }
        for (Map<String, Object> e : edges) {
            if (id.equals(str(e.get("target")))) {
                collectUpstream(str(e.get("source")), edges, visited);
            }
        }
    }

    private static void addIssue(List<Map<String, Object>> list, String code, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("message", message);
        list.add(m);
    }

    // ==================== 编译上下文 ====================

    private class Ctx {
        final String dialect;
        final LinkedHashMap<String, Map<String, Object>> nodeMap;
        final List<Map<String, Object>> edges;
        final Function<Long, Map<String, Object>> sourceLoader;
        final Function<Long, Map<String, Object>> modelLoader;
        final Function<String, List<Map<String, Object>>> rowFilterLoader;
        final CompileOutcome outcome;
        final String prefix;
        final boolean silent;
        final Map<String, NodeOut> cache = new HashMap<>();
        final Set<String> visiting = new HashSet<>();
        final Set<Long> modelStack = new HashSet<>();
        int aliasSeq = 0;

        Ctx(String dialect, LinkedHashMap<String, Map<String, Object>> nodeMap, List<Map<String, Object>> edges,
            Function<Long, Map<String, Object>> sourceLoader, Function<Long, Map<String, Object>> modelLoader,
            CompileOutcome outcome, String prefix) {
            this(dialect, nodeMap, edges, sourceLoader, modelLoader, outcome, prefix, false, null);
        }

        Ctx(String dialect, LinkedHashMap<String, Map<String, Object>> nodeMap, List<Map<String, Object>> edges,
            Function<Long, Map<String, Object>> sourceLoader, Function<Long, Map<String, Object>> modelLoader,
            CompileOutcome outcome, String prefix, boolean silent) {
            this(dialect, nodeMap, edges, sourceLoader, modelLoader, outcome, prefix, silent, null);
        }

        Ctx(String dialect, LinkedHashMap<String, Map<String, Object>> nodeMap, List<Map<String, Object>> edges,
            Function<Long, Map<String, Object>> sourceLoader, Function<Long, Map<String, Object>> modelLoader,
            CompileOutcome outcome, String prefix, boolean silent,
            Function<String, List<Map<String, Object>>> rowFilterLoader) {
            this.dialect = dialect;
            this.nodeMap = nodeMap;
            this.edges = edges;
            this.sourceLoader = sourceLoader;
            this.modelLoader = modelLoader;
            this.outcome = outcome;
            this.prefix = prefix;
            this.silent = silent;
            this.rowFilterLoader = rowFilterLoader;
        }

        private String nextAlias() {
            return "d" + (aliasSeq++);
        }

        /** 包装节点输出并按 SQL 文本中内联顺序合并子节点绑定参数 */
        private static NodeOut withParams(NodeOut out, NodeOut... ins) {
            for (NodeOut in : ins) {
                if (in != null && in.params != null) {
                    out.params.addAll(in.params);
                }
            }
            return out;
        }

        NodeOut compileNode(String id) {
            NodeOut cached = cache.get(id);
            if (cached != null) {
                return cached;
            }
            if (!visiting.add(id)) {
                throw new CompileException("IR_CYCLE|画布存在循环依赖：" + id);
            }
            Map<String, Object> node = nodeMap.get(id);
            if (node == null) {
                throw new CompileException("IR_UNKNOWN_NODE_REF|节点引用不存在：" + id);
            }
            String type = str(node.get("type"));
            Map<String, Object> data = asMap(node.get("data"));
            if (data == null) {
                data = Collections.emptyMap();
            }
            String label = nodeLabel(node) + "（" + id + "）";
            NodeOut out;
            switch (type) {
                case "table":
                    out = compileTable(data, label);
                    break;
                case "excel":
                    out = compileRegisteredSource(data, label, true);
                    break;
                case "rest":
                    out = compileRegisteredSource(data, label, false);
                    break;
                case "model":
                    out = compileModelRef(data, label);
                    break;
                case "filter":
                    out = compileFilter(data, label, singleInput(node, data, label));
                    break;
                case "project":
                    out = compileProject(data, label, singleInput(node, data, label));
                    break;
                case "aggregate":
                    out = compileAggregate(data, label, singleInput(node, data, label));
                    break;
                case "sort":
                    out = compileSort(data, label, singleInput(node, data, label));
                    break;
                case "limit":
                    out = compileLimit(data, label, singleInput(node, data, label));
                    break;
                case "distinct":
                    out = compileDistinct(singleInput(node, data, label));
                    break;
                case "join":
                    out = compileJoin(data, label, twoInputs(node, label));
                    break;
                case "union":
                case "intersect":
                case "except":
                    out = compileSetOp(type, data, label, twoInputs(node, label));
                    break;
                case "arithmetic":
                    out = compileArithmetic(data, label, singleInput(node, data, label));
                    break;
                case "date":
                    out = compileDate(data, label, singleInput(node, data, label));
                    break;
                case "sql":
                    out = compileSql(data, label, inputs(node));
                    break;
                default:
                    throw new CompileException("IR_UNKNOWN_TYPE|未知节点类型：" + type + "（" + id + "）");
            }
            visiting.remove(id);
            cache.put(id, out);
            if (!silent) {
                List<Map<String, Object>> cols = new ArrayList<>();
                for (Col c : out.cols) {
                    cols.add(c.toMap());
                }
                outcome.lineageNodes.put(id, cols);
            }
            return out;
        }

        // ---------- 输入解析 ----------

        private List<Map<String, Object>> incoming(Map<String, Object> node) {
            String id = str(node.get("id"));
            List<Map<String, Object>> list = new ArrayList<>();
            for (Map<String, Object> e : edges) {
                if (id.equals(str(e.get("target")))) {
                    list.add(e);
                }
            }
            return list;
        }

        private double nodeX(Map<String, Object> node) {
            Map<String, Object> pos = asMap(node.get("position"));
            if (pos == null) {
                return 0;
            }
            Object x = pos.get("x");
            return x instanceof Number ? ((Number) x).doubleValue() : 0;
        }

        private NodeOut singleInput(Map<String, Object> node, Map<String, Object> data, String label) {
            List<Map<String, Object>> in = incoming(node);
            if (in.isEmpty()) {
                throw new CompileException("IR_MISSING_INPUT|" + TYPE_LABELS.get(str(node.get("type"))) + " 节点缺少输入连线（" + label + "）");
            }
            if (in.size() > 1) {
                throw new CompileException("IR_TOO_MANY_INPUTS|" + TYPE_LABELS.get(str(node.get("type"))) + " 节点仅支持一路输入（" + label + "）");
            }
            return compileNode(str(in.get(0).get("source")));
        }

        private List<NodeOut> inputs(Map<String, Object> node) {
            List<NodeOut> list = new ArrayList<>();
            for (Map<String, Object> e : incoming(node)) {
                list.add(compileNode(str(e.get("source"))));
            }
            return list;
        }

        /** 双目算子：按上游节点 x 坐标判定左右（靠左为左表，x 相同按连线先后） */
        private List<NodeOut> twoInputs(Map<String, Object> node, String label) {
            String type = str(node.get("type"));
            List<Map<String, Object>> in = incoming(node);
            if (in.size() < 2) {
                throw new CompileException("IR_JOIN_MISSING_INPUT|" + TYPE_LABELS.get(type) + " 节点需要两路输入（" + label + "）");
            }
            if (in.size() > 2) {
                throw new CompileException("IR_TOO_MANY_INPUTS|" + TYPE_LABELS.get(type) + " 节点最多两路输入（" + label + "）");
            }
            List<Map<String, Object>> sorted = new ArrayList<>(in);
            // 优先按连线显式端口（in1=左输入、in2=右输入）确定顺序，避免自动排版/手动移动节点改变 x 坐标后导致左右语义被交换；
            // 仅当两条连线未区分 in1/in2 时，才回退按源节点 x 坐标排序（靠左为左输入）。
            String h0 = str(sorted.get(0).get("targetHandle"));
            String h1 = str(sorted.get(1).get("targetHandle"));
            if ("in2".equals(h0) && "in1".equals(h1)) {
                sorted.set(0, in.get(1));
                sorted.set(1, in.get(0));
            } else if (!("in1".equals(h0) && "in2".equals(h1))) {
                sorted.sort(Comparator.comparingDouble(e -> nodeX(nodeMap.get(str(e.get("source"))))));
            }
            List<NodeOut> outs = new ArrayList<>();
            for (Map<String, Object> e : sorted) {
                outs.add(compileNode(str(e.get("source"))));
            }
            return outs;
        }

        // ---------- 源节点 ----------

        private NodeOut compileTable(Map<String, Object> data, String label) {
            String tableName = str(data.get("tableName"));
            if (tableName.isEmpty()) {
                throw new CompileException("IR_TABLE_EMPTY|数据表节点缺少表名（" + label + "）");
            }
            List<Col> allCols = colsFromData(data, tableName);
            if (allCols.isEmpty()) {
                throw new CompileException("IR_TABLE_NO_COLUMNS|数据表节点缺少字段信息，请重新拖入数据表（" + label + "）");
            }
            List<Col> cols = applyFieldSelection(allCols, data, label);
            String from = quoteTable(tableName);
            List<Object> rowParams = new ArrayList<>();
            // 行级权限：按当前登录用户角色在该表上配置的过滤条件，把数据表包装成带 WHERE 的子查询
            Long dsId = longVal(data.get("datasourceId"));
            List<Map<String, Object>> rules = rowFilterLoader == null ? null
                    : rowFilterLoader.apply(String.valueOf(dsId) + ":" + tableName);
            if (rules != null && !rules.isEmpty()) {
                String where = buildRowFilterWhere(rules, allCols, label, rowParams);
                if (!where.isEmpty()) {
                    from = "(SELECT * FROM " + from + " WHERE " + where + ") " + nextAlias();
                    Map<String, Object> applied = new LinkedHashMap<>();
                    applied.put("datasourceId", dsId);
                    applied.put("tableName", tableName);
                    applied.put("rules", rules);
                    outcome.rowFilters.add(applied);
                }
            }
            NodeOut out;
            if (!hasFieldSelection(data)) {
                out = new NodeOut("SELECT * FROM " + from, cols);
            } else {
                StringBuilder sb = new StringBuilder("SELECT ");
                for (int i = 0; i < cols.size(); i++) {
                    if (i > 0) {
                        sb.append(", ");
                    }
                    sb.append(q(cols.get(i).name));
                }
                sb.append(" FROM ").append(from);
                out = new NodeOut(sb.toString(), cols);
            }
            if (!rowParams.isEmpty()) {
                out.params.addAll(rowParams);
            }
            return out;
        }

        /** 行级规则拼装为 WHERE 片段：每条规则内部按 AND/OR 组合，多条规则（多角色）之间取 OR 并集 */
        private String buildRowFilterWhere(List<Map<String, Object>> rules, List<Col> allCols, String label,
                                           List<Object> params) {
            StringBuilder where = new StringBuilder();
            for (Map<String, Object> rule : rules) {
                if (rule == null) {
                    continue;
                }
                String logic = "OR".equalsIgnoreCase(str(rule.get("logic"))) ? " OR " : " AND ";
                StringBuilder one = new StringBuilder();
                for (Map<String, Object> c : asMapList(rule.get("conditions"))) {
                    String field = str(c.get("field"));
                    Col col = findCol(allCols, field);
                    if (col == null) {
                        throw new CompileException("IR_ROW_PERM_FIELD|行级权限配置的字段不存在：" + field + "（" + label + "）");
                    }
                    String op = normalizeFilterOp(str(c.get("op")));
                    String cond = filterCondition(q(col.name), op, c.get("value"), col.type,
                            label + "·行级权限", params);
                    if (one.length() > 0) {
                        one.append(logic);
                    }
                    one.append(cond);
                }
                if (one.length() == 0) {
                    continue;
                }
                if (where.length() > 0) {
                    where.append(" OR ");
                }
                where.append("(").append(one).append(")");
            }
            return where.toString();
        }

        /** Excel 注册表行级过滤：按规则逐行判断是否保留（规则之间 OR 并集，规则内部 AND/OR） */
        private boolean matchesRowRules(List<Map<String, Object>> rules, List<Col> allCols,
                                        Map<String, Object> row, String label) {
            boolean anyRule = false;
            for (Map<String, Object> rule : rules) {
                if (rule == null) {
                    continue;
                }
                List<Map<String, Object>> conds = asMapList(rule.get("conditions"));
                if (conds.isEmpty()) {
                    continue;
                }
                anyRule = true;
                boolean isOr = "OR".equalsIgnoreCase(str(rule.get("logic")));
                boolean hit = !isOr;
                for (Map<String, Object> c : conds) {
                    String field = str(c.get("field"));
                    Col col = findCol(allCols, field);
                    if (col == null) {
                        throw new CompileException("IR_ROW_PERM_FIELD|行级权限配置的字段不存在：" + field + "（" + label + "）");
                    }
                    boolean one = matchRowCond(row == null ? null : row.get(col.name), c.get("value"), str(c.get("op")));
                    if (isOr) {
                        if (one) {
                            hit = true;
                            break;
                        }
                    } else if (!one) {
                        hit = false;
                        break;
                    }
                }
                if (hit) {
                    return true;
                }
            }
            // 没有任何有效条件时视为不限行
            return !anyRule;
        }

        private boolean matchRowCond(Object rowVal, Object condVal, String opRaw) {
            String v = rowVal == null ? "" : String.valueOf(rowVal).trim();
            boolean isNull = rowVal == null || v.isEmpty();
            String op = normalizeFilterOp(opRaw);
            String target = condVal == null ? "" : String.valueOf(condVal).trim();
            switch (op) {
                case "IS_NULL":
                    return isNull;
                case "IS_NOT_NULL":
                    return !isNull;
                case "EQ":
                    return isNull ? target.isEmpty() : compareRowValue(v, target) == 0;
                case "NE":
                    return isNull ? !target.isEmpty() : compareRowValue(v, target) != 0;
                case "GT":
                    return !isNull && compareRowValue(v, target) > 0;
                case "GTE":
                    return !isNull && compareRowValue(v, target) >= 0;
                case "LT":
                    return !isNull && compareRowValue(v, target) < 0;
                case "LTE":
                    return !isNull && compareRowValue(v, target) <= 0;
                case "LIKE":
                    return !isNull && likeMatch(v, target);
                case "NOT_LIKE":
                    return !isNull && !likeMatch(v, target);
                case "IN":
                case "NOT_IN": {
                    boolean found = false;
                    if (!isNull) {
                        for (String part : target.split(",")) {
                            String one = part.trim();
                            if (one.length() >= 2 && one.startsWith("'") && one.endsWith("'")) {
                                one = one.substring(1, one.length() - 1);
                            }
                            if (!one.isEmpty() && compareRowValue(v, one) == 0) {
                                found = true;
                                break;
                            }
                        }
                    }
                    return "IN".equals(op) ? found : (!isNull && !found);
                }
                case "BETWEEN": {
                    if (isNull) {
                        return false;
                    }
                    String[] parts = target.split(",|\\s+AND\\s+", 2);
                    if (parts.length < 2) {
                        return false;
                    }
                    return compareRowValue(v, parts[0].trim()) >= 0 && compareRowValue(v, parts[1].trim()) <= 0;
                }
                default:
                    return false;
            }
        }

        /** 行值与配置值比较：双方均可解析为数字时按数值比较，否则按忽略大小写的字符串比较 */
        private int compareRowValue(String rowValStr, String target) {
            java.math.BigDecimal a = toDecimal(rowValStr);
            java.math.BigDecimal b = toDecimal(target);
            if (a != null && b != null) {
                return a.compareTo(b);
            }
            return rowValStr.compareToIgnoreCase(target);
        }

        private java.math.BigDecimal toDecimal(String s) {
            if (s == null || s.isEmpty()) {
                return null;
            }
            try {
                return new java.math.BigDecimal(s.trim());
            } catch (Exception e) {
                return null;
            }
        }

        private boolean likeMatch(String s, String pattern) {
            StringBuilder regex = new StringBuilder("(?is)^");
            for (int i = 0; i < pattern.length(); i++) {
                char ch = pattern.charAt(i);
                if (ch == '%') {
                    regex.append(".*");
                } else if (ch == '_') {
                    regex.append('.');
                } else if (ch == '\\' && i + 1 < pattern.length()) {
                    i++;
                    regex.append(java.util.regex.Pattern.quote(String.valueOf(pattern.charAt(i))));
                } else {
                    regex.append(java.util.regex.Pattern.quote(String.valueOf(ch)));
                }
            }
            regex.append("$");
            return java.util.regex.Pattern.compile(regex.toString()).matcher(s).matches();
        }

        /** 源节点是否显式配置了字段勾选（未配置视为默认全选） */
        private boolean hasFieldSelection(Map<String, Object> data) {
            return data != null && data.get("selectedFields") instanceof List;
        }

        /** 按源节点勾选字段过滤输出列（保持原字段顺序）；全部取消时编译报错 */
        private List<Col> applyFieldSelection(List<Col> cols, Map<String, Object> data, String label) {
            if (!hasFieldSelection(data)) {
                return cols;
            }
            Set<String> selected = new HashSet<>();
            for (Object o : (List<?>) data.get("selectedFields")) {
                if (o != null) {
                    selected.add(String.valueOf(o));
                }
            }
            List<Col> filtered = new ArrayList<>();
            for (Col c : cols) {
                if (selected.contains(c.name)) {
                    filtered.add(c);
                }
            }
            if (filtered.isEmpty()) {
                throw new CompileException("IR_SOURCE_NO_FIELD|节点未选择任何字段（" + label + "）");
            }
            return filtered;
        }

        private List<Col> colsFromData(Map<String, Object> data, String tableName) {
            List<Col> cols = new ArrayList<>();
            for (Map<String, Object> c : asMapList(data.get("columns"))) {
                String name = str(c.get("name"));
                if (name.isEmpty()) {
                    continue;
                }
                String src = tableName == null || tableName.isEmpty() ? name : tableName + "." + name;
                cols.add(new Col(name, str(c.get("type") != null ? c.get("type") : c.get("typeName")), Collections.singletonList(src)));
            }
            return cols;
        }

        private NodeOut compileRegisteredSource(Map<String, Object> data, String label, boolean applyRowPerm) {
            Long sourceId = longVal(data.get("sourceId"));
            if (sourceId == null) {
                throw new CompileException("IR_SOURCE_EMPTY|注册数据源节点缺少 sourceId（" + label + "）");
            }
            Map<String, Object> src = sourceLoader == null ? null : sourceLoader.apply(sourceId);
            if (src == null) {
                throw new CompileException("IR_SOURCE_NOT_FOUND|注册数据源不存在（id=" + sourceId + "，" + label + "）");
            }
            String tableName = str(src.get("name"));
            if (tableName.isEmpty()) {
                tableName = str(data.get("tableName"));
            }
            List<Map<String, Object>> colMaps = asMapList(src.get("columns"));
            if (colMaps.isEmpty()) {
                colMaps = asMapList(data.get("columns"));
            }
            List<Col> allCols = new ArrayList<>();
            for (Map<String, Object> c : colMaps) {
                String name = str(c.get("name"));
                if (name.isEmpty()) {
                    continue;
                }
                String ct = str(c.get("type") != null ? c.get("type") : c.get("typeName"));
                allCols.add(new Col(name, ct, Collections.singletonList(tableName + "." + name)));
            }
            if (allCols.isEmpty()) {
                throw new CompileException("IR_SOURCE_NO_COLUMNS|注册数据源没有字段信息（" + label + "）");
            }
            List<Col> cols = applyFieldSelection(allCols, data, label);
            List<Map<String, Object>> rows = asMapList(src.get("data"));
            // 行级权限：Excel 注册表按当前登录用户角色配置的条件过滤行（使用全部源字段判定，再对命中行应用字段勾选）
            if (applyRowPerm && rowFilterLoader != null) {
                List<Map<String, Object>> rules = rowFilterLoader.apply("excel:" + sourceId);
                if (rules != null && !rules.isEmpty()) {
                    List<Map<String, Object>> kept = new ArrayList<>();
                    for (Map<String, Object> row : rows) {
                        if (matchesRowRules(rules, allCols, row, label)) {
                            kept.add(row);
                        }
                    }
                    rows = kept;
                    Map<String, Object> applied = new LinkedHashMap<>();
                    applied.put("resourceType", "excel");
                    applied.put("sourceId", sourceId);
                    applied.put("tableName", tableName);
                    applied.put("rules", rules);
                    outcome.rowFilters.add(applied);
                }
            }
            int maxRows = Math.min(rows.size(), 200);
            StringBuilder sb = new StringBuilder();
            if (maxRows == 0) {
                sb.append("SELECT ");
                for (int i = 0; i < cols.size(); i++) {
                    if (i > 0) {
                        sb.append(", ");
                    }
                    sb.append("NULL AS ").append(q(cols.get(i).name));
                }
                sb.append(" FROM (SELECT 1) ").append(q("__empty")).append(" WHERE 1 = 0");
            } else {
                for (int r = 0; r < maxRows; r++) {
                    if (r > 0) {
                        sb.append(" UNION ALL ");
                    }
                    Map<String, Object> row = rows.get(r);
                    sb.append("SELECT ");
                    for (int i = 0; i < cols.size(); i++) {
                        if (i > 0) {
                            sb.append(", ");
                        }
                        Col c = cols.get(i);
                        sb.append(literal(row == null ? null : row.get(c.name), c.type)).append(" AS ").append(q(c.name));
                    }
                }
            }
            return new NodeOut(sb.toString(), cols);
        }

        private NodeOut compileModelRef(Map<String, Object> data, String label) {
            Long modelId = longVal(data.get("modelId"));
            if (modelId == null) {
                throw new CompileException("IR_MODEL_EMPTY|模型节点缺少 modelId（" + label + "）");
            }
            Map<String, Object> m = modelLoader == null ? null : modelLoader.apply(modelId);
            if (m == null) {
                throw new CompileException("IR_MODEL_NOT_FOUND|引用的模型不存在（id=" + modelId + "，" + label + "）");
            }
            Map<String, Object> pg = asMap(m.get("publishedGraph"));
            if (pg == null || nodesOf(pg).isEmpty()) {
                throw new CompileException("IR_MODEL_NOT_PUBLISHED|引用的模型尚未发布：" + str(m.get("name")) + "（" + label + "）");
            }
            if (modelStack.contains(modelId)) {
                throw new CompileException("IR_MODEL_CYCLE|模型循环引用：" + str(m.get("name")) + "（" + label + "）");
            }
            modelStack.add(modelId);
            try {
                LinkedHashMap<String, Map<String, Object>> subNodes = new LinkedHashMap<>();
                for (Map<String, Object> n : nodesOf(pg)) {
                    subNodes.put(str(n.get("id")), n);
                }
                List<Map<String, Object>> subEdges = edgesOf(pg);
                String subOutput = findOutputNode(subNodes, subEdges);
                Ctx sub = new Ctx(this.dialect, subNodes, subEdges, sourceLoader, modelLoader, outcome, "",
                        true, rowFilterLoader);
                sub.modelStack.addAll(this.modelStack);
                NodeOut inner = sub.compileNode(subOutput);
                String innerSql = inner.sql;
                List<Object> innerParams = new ArrayList<>();
                if (inner.params != null) {
                    innerParams.addAll(inner.params);
                }
                // 行级权限：已发布模型按输出字段追加过滤条件，把模型输出包装成带 WHERE 的子查询
                if (rowFilterLoader != null) {
                    List<Map<String, Object>> rules = rowFilterLoader.apply("model:" + modelId);
                    if (rules != null && !rules.isEmpty()) {
                        List<Object> rowParams = new ArrayList<>();
                        String where = buildRowFilterWhere(rules, inner.cols, label, rowParams);
                        if (!where.isEmpty()) {
                            innerSql = "SELECT * FROM (" + innerSql + ") " + nextAlias() + " WHERE " + where;
                            innerParams.addAll(rowParams);
                            Map<String, Object> applied = new LinkedHashMap<>();
                            applied.put("resourceType", "model");
                            applied.put("modelId", modelId);
                            applied.put("modelName", str(m.get("name")));
                            applied.put("rules", rules);
                            outcome.rowFilters.add(applied);
                        }
                    }
                }
                NodeOut out;
                if (!hasFieldSelection(data)) {
                    out = new NodeOut(innerSql, inner.cols);
                } else {
                    List<Col> cols = applyFieldSelection(inner.cols, data, label);
                    StringBuilder sb = new StringBuilder("SELECT ");
                    for (int i = 0; i < cols.size(); i++) {
                        if (i > 0) {
                            sb.append(", ");
                        }
                        sb.append(q(cols.get(i).name));
                    }
                    sb.append(" FROM (").append(innerSql).append(") t");
                    out = new NodeOut(sb.toString(), cols);
                }
                out.params.addAll(innerParams);
                return out;
            } finally {
                modelStack.remove(modelId);
            }
        }

        // ---------- 算子 ----------

        private NodeOut compileFilter(Map<String, Object> data, String label, NodeOut in) {
            List<Map<String, Object>> conds = asMapList(data.get("conditions"));
            if (conds.isEmpty()) {
                throw new CompileException("IR_FILTER_EMPTY|过滤节点至少需要一个条件（" + label + "）");
            }
            String logic = "OR".equalsIgnoreCase(str(data.get("logic"))) ? " OR " : " AND ";
            String alias = "t";
            StringBuilder where = new StringBuilder();
            List<Object> ownParams = new ArrayList<>();
            for (int i = 0; i < conds.size(); i++) {
                Map<String, Object> c = conds.get(i);
                String field = str(c.get("field"));
                Col col = findCol(in.cols, field);
                if (col == null) {
                    throw new CompileException("IR_UNKNOWN_FIELD|过滤节点字段不存在：" + field + "（" + label + "）");
                }
                String op = normalizeFilterOp(str(c.get("op")));
                String sql = filterCondition(alias + "." + q(col.name), op, c.get("value"), col.type, label, ownParams);
                if (i > 0) {
                    where.append(logic);
                }
                where.append(sql);
            }
            String sql = "SELECT * FROM (" + in.sql + ") " + alias + " WHERE " + where;
            NodeOut out = new NodeOut(sql, copyCols(in.cols));
            out.params.addAll(in.params);
            out.params.addAll(ownParams);
            return out;
        }

        private String normalizeFilterOp(String op) {
            String o = op.trim().toUpperCase(Locale.ROOT);
            switch (o) {
                case "=":
                case "==":
                case "EQ":
                    return "EQ";
                case "!=":
                case "<>":
                case "NE":
                    return "NE";
                case ">":
                case "GT":
                    return "GT";
                case ">=":
                case "GTE":
                    return "GTE";
                case "<":
                case "LT":
                    return "LT";
                case "<=":
                case "LTE":
                    return "LTE";
                case "LIKE":
                    return "LIKE";
                case "NOT LIKE":
                case "NOT_LIKE":
                    return "NOT_LIKE";
                case "IN":
                    return "IN";
                case "NOT IN":
                case "NOT_IN":
                    return "NOT_IN";
                case "IS NULL":
                case "IS_NULL":
                    return "IS_NULL";
                case "IS NOT NULL":
                case "IS_NOT_NULL":
                    return "IS_NOT_NULL";
                case "BETWEEN":
                    return "BETWEEN";
                default:
                    return o.isEmpty() ? "EQ" : o;
            }
        }

        private String filterCondition(String colSql, String op, Object value, String colType, String label, List<Object> target) {
            switch (op) {
                case "IS_NULL":
                    return colSql + " IS NULL";
                case "IS_NOT_NULL":
                    return colSql + " IS NOT NULL";
                case "IN":
                case "NOT_IN": {
                    String raw = str(value);
                    if (raw.isEmpty()) {
                        throw new CompileException("IR_FILTER_EMPTY|过滤条件 IN 缺少取值（" + label + "）");
                    }
                    List<String> marks = new ArrayList<>();
                    for (String part : raw.split(",")) {
                        String v = part.trim();
                        if (v.startsWith("'") && v.endsWith("'") && v.length() >= 2) {
                            v = v.substring(1, v.length() - 1);
                        }
                        if (!v.isEmpty()) {
                            marks.add(bind(v, colType, target));
                        }
                    }
                    if (marks.isEmpty()) {
                        throw new CompileException("IR_FILTER_EMPTY|过滤条件 IN 缺少取值（" + label + "）");
                    }
                    return colSql + (op.equals("IN") ? " IN (" : " NOT IN (") + String.join(", ", marks) + ")";
                }
                case "BETWEEN": {
                    String raw = str(value);
                    String[] parts = raw.split(",|\\s+AND\\s+", 2);
                    if (parts.length < 2) {
                        throw new CompileException("IR_FILTER_EMPTY|BETWEEN 需填写「起始值,结束值」（" + label + "）");
                    }
                    return colSql + " BETWEEN " + bind(parts[0].trim(), colType, target) + " AND " + bind(parts[1].trim(), colType, target);
                }
                case "LIKE":
                case "NOT_LIKE": {
                    String raw = str(value);
                    if (raw.isEmpty()) {
                        throw new CompileException("IR_FILTER_EMPTY|过滤条件 LIKE 缺少匹配值（" + label + "）");
                    }
                    return colSql + (op.equals("LIKE") ? " LIKE " : " NOT LIKE ") + bind(raw, "varchar", target);
                }
                default: {
                    String opSql;
                    switch (op) {
                        case "NE":
                            opSql = "<>";
                            break;
                        case "GT":
                            opSql = ">";
                            break;
                        case "GTE":
                            opSql = ">=";
                            break;
                        case "LT":
                            opSql = "<";
                            break;
                        case "LTE":
                            opSql = "<=";
                            break;
                        case "EQ":
                            opSql = "=";
                            break;
                        default:
                            opSql = op;
                    }
                    return colSql + " " + opSql + " " + bind(value, colType, target);
                }
            }
        }

        /** 绑定参数占位符：值绝不拼进 SQL 文本，返回 ? 并登记参数 */
        private String bind(Object value, String colType, List<Object> target) {
            String s = value == null ? "" : String.valueOf(value).trim();
            Object param;
            if (s.isEmpty() || "NULL".equalsIgnoreCase(s)) {
                param = null;
            } else if (isNumericType(colType)) {
                String t = s;
                if ("true".equalsIgnoreCase(t)) {
                    t = "1";
                } else if ("false".equalsIgnoreCase(t)) {
                    t = "0";
                }
                if (t.matches("-?\\d+")) {
                    try {
                        param = Long.parseLong(t);
                    } catch (Exception e) {
                        param = t;
                    }
                } else if (t.matches("-?\\d+\\.\\d+")) {
                    try {
                        param = new java.math.BigDecimal(t);
                    } catch (Exception e) {
                        param = t;
                    }
                } else {
                    param = t;
                }
            } else {
                param = s;
            }
            target.add(param);
            return "?";
        }

        private NodeOut compileProject(Map<String, Object> data, String label, NodeOut in) {
            List<Map<String, Object>> fields = asMapList(data.get("fields"));
            if (fields.isEmpty()) {
                throw new CompileException("IR_PROJECT_EMPTY|输出节点至少选择一个字段（" + label + "）");
            }
            String alias = "t";
            List<Col> cols = new ArrayList<>();
            List<String> select = new ArrayList<>();
            Set<String> used = new HashSet<>();
            for (Map<String, Object> f : fields) {
                String field = str(f.get("field"));
                Col col = findCol(in.cols, field);
                if (col == null) {
                    throw new CompileException("IR_UNKNOWN_FIELD|输出节点字段不存在：" + field + "（" + label + "）");
                }
                String outName = str(f.get("alias"));
                if (outName.isEmpty()) {
                    outName = col.name;
                }
                if (!used.add(outName.toLowerCase(Locale.ROOT))) {
                    throw new CompileException("IR_PROJECT_DUP_ALIAS|输出字段重复：" + outName + "（" + label + "）");
                }
                select.add(alias + "." + q(col.name) + " AS " + q(outName));
                cols.add(new Col(outName, col.type, col.sources));
            }
            String sql = "SELECT " + String.join(", ", select) + " FROM (" + in.sql + ") " + alias;
            return withParams(new NodeOut(sql, cols), in);
        }

        private NodeOut compileAggregate(Map<String, Object> data, String label, NodeOut in) {
            List<Map<String, Object>> measures = asMapList(data.get("measures"));
            if (measures.isEmpty()) {
                throw new CompileException("IR_AGG_NO_MEASURE|聚合节点至少需要一个度量（" + label + "）");
            }
            String alias = "t";
            List<Col> cols = new ArrayList<>();
            List<String> select = new ArrayList<>();
            List<String> groupBySql = new ArrayList<>();
            Set<String> used = new HashSet<>();
            for (String gf : asStringList(data.get("groupBy"))) {
                if (gf.isEmpty()) {
                    continue;
                }
                Col col = findCol(in.cols, gf);
                if (col == null) {
                    throw new CompileException("IR_UNKNOWN_FIELD|聚合分组字段不存在：" + gf + "（" + label + "）");
                }
                if (!used.add(col.name.toLowerCase(Locale.ROOT))) {
                    throw new CompileException("IR_AGG_DUP_ALIAS|聚合输出字段重复：" + col.name + "（" + label + "）");
                }
                select.add(alias + "." + q(col.name) + " AS " + q(col.name));
                groupBySql.add(alias + "." + q(col.name));
                cols.add(new Col(col.name, col.type, col.sources));
            }
            for (Map<String, Object> m : measures) {
                String func = str(m.get("func")).toUpperCase(Locale.ROOT);
                if (func.isEmpty()) {
                    func = "SUM";
                }
                String field = str(m.get("field"));
                String outAlias = str(m.get("alias"));
                if (outAlias.isEmpty()) {
                    throw new CompileException("IR_AGG_EMPTY_ALIAS|聚合度量别名不能为空（" + label + "）");
                }
                if (!used.add(outAlias.toLowerCase(Locale.ROOT))) {
                    throw new CompileException("IR_AGG_DUP_ALIAS|聚合输出字段重复：" + outAlias + "（" + label + "）");
                }
                String expr;
                List<String> sources = new ArrayList<>();
                if ("COUNT".equals(func) || "COUNT_DISTINCT".equals(func)) {
                    if (field.isEmpty() || "*".equals(field)) {
                        if ("COUNT_DISTINCT".equals(func)) {
                            throw new CompileException("IR_AGG_NO_FIELD|COUNT DISTINCT 需选择字段（" + label + "）");
                        }
                        expr = "COUNT(*)";
                        for (Col c : in.cols) {
                            sources.addAll(c.sources);
                        }
                    } else {
                        Col col = findCol(in.cols, field);
                        if (col == null) {
                            throw new CompileException("IR_UNKNOWN_FIELD|聚合度量字段不存在：" + field + "（" + label + "）");
                        }
                        expr = ("COUNT_DISTINCT".equals(func) ? "COUNT(DISTINCT " : "COUNT(") + alias + "." + q(col.name) + ")";
                        sources.addAll(col.sources);
                    }
                } else {
                    if (!Set.of("SUM", "AVG", "MAX", "MIN").contains(func)) {
                        throw new CompileException("IR_AGG_FUNC|不支持的聚合函数：" + func + "（" + label + "）");
                    }
                    Col col = findCol(in.cols, field);
                    if (col == null) {
                        throw new CompileException("IR_UNKNOWN_FIELD|聚合度量字段不存在：" + field + "（" + label + "）");
                    }
                    expr = func + "(" + alias + "." + q(col.name) + ")";
                    sources.addAll(col.sources);
                }
                select.add(expr + " AS " + q(outAlias));
                cols.add(new Col(outAlias, "decimal", sources));
            }
            StringBuilder sql = new StringBuilder("SELECT ").append(String.join(", ", select))
                    .append(" FROM (").append(in.sql).append(") ").append(alias);
            if (!groupBySql.isEmpty()) {
                sql.append(" GROUP BY ").append(String.join(", ", groupBySql));
            }
            return withParams(new NodeOut(sql.toString(), cols), in);
        }

        private NodeOut compileSort(Map<String, Object> data, String label, NodeOut in) {
            List<Map<String, Object>> orders = asMapList(data.get("orders"));
            if (orders.isEmpty()) {
                throw new CompileException("IR_SORT_EMPTY|排序节点至少需要一个排序字段（" + label + "）");
            }
            String alias = "t";
            List<String> parts = new ArrayList<>();
            for (Map<String, Object> o : orders) {
                String field = str(o.get("field"));
                Col col = findCol(in.cols, field);
                if (col == null) {
                    throw new CompileException("IR_UNKNOWN_FIELD|排序节点字段不存在：" + field + "（" + label + "）");
                }
                String dir = "DESC".equalsIgnoreCase(str(o.get("direction"))) ? "DESC" : "ASC";
                parts.add(alias + "." + q(col.name) + " " + dir);
            }
            String sql = "SELECT * FROM (" + in.sql + ") " + alias + " ORDER BY " + String.join(", ", parts);
            return withParams(new NodeOut(sql, copyCols(in.cols)), in);
        }

        private NodeOut compileLimit(Map<String, Object> data, String label, NodeOut in) {
            Integer limit = intVal(data.get("limit"), null);
            if (limit == null || limit <= 0) {
                throw new CompileException("IR_LIMIT_EMPTY|限制节点需填写正整数行数（" + label + "）");
            }
            Integer offset = intVal(data.get("offset"), 0);
            String sql;
            if ("oracle".equals(dialect) || "dm".equals(dialect)) {
                sql = "SELECT * FROM (" + in.sql + ") t"
                        + (offset != null && offset > 0 ? " OFFSET " + offset + " ROWS FETCH NEXT " + limit + " ROWS ONLY"
                        : " FETCH FIRST " + limit + " ROWS ONLY");
            } else {
                sql = "SELECT * FROM (" + in.sql + ") t LIMIT " + limit + (offset != null && offset > 0 ? " OFFSET " + offset : "");
            }
            return withParams(new NodeOut(sql, copyCols(in.cols)), in);
        }

        private NodeOut compileDistinct(NodeOut in) {
            return withParams(new NodeOut("SELECT DISTINCT * FROM (" + in.sql + ") t", copyCols(in.cols)), in);
        }

        private NodeOut compileJoin(Map<String, Object> data, String label, List<NodeOut> ins) {
            NodeOut left = ins.get(0);
            NodeOut right = ins.get(1);
            String joinType = str(data.get("joinType")).toUpperCase(Locale.ROOT);
            if (joinType.isEmpty()) {
                joinType = "INNER";
            }
            if (joinType.equals("LEFT OUTER")) {
                joinType = "LEFT";
            }
            if (joinType.equals("RIGHT OUTER")) {
                joinType = "RIGHT";
            }
            if (joinType.equals("FULL OUTER")) {
                joinType = "FULL";
            }
            if (!Set.of("INNER", "LEFT", "RIGHT", "FULL").contains(joinType)) {
                throw new CompileException("IR_JOIN_TYPE|不支持的关联类型：" + joinType + "（" + label + "）");
            }
            if ("FULL".equals(joinType) && "mysql".equals(dialect)) {
                throw new CompileException("IR_JOIN_TYPE|MySQL 不支持 FULL JOIN，请改用 LEFT/RIGHT 或切换方言（" + label + "）");
            }
            List<Map<String, Object>> conds = asMapList(data.get("conditions"));
            if (conds.isEmpty()) {
                throw new CompileException("IR_JOIN_NO_CONDITION|关联缺少连接条件（" + label + "）");
            }
            List<String> on = new ArrayList<>();
            for (Map<String, Object> c : conds) {
                String lf = str(c.get("leftField"));
                String rf = str(c.get("rightField"));
                Col lc = findCol(left.cols, lf);
                if (lc == null) {
                    throw new CompileException("IR_UNKNOWN_FIELD|关联左表字段不存在：" + lf + "（" + label + "）");
                }
                Col rc = findCol(right.cols, rf);
                if (rc == null) {
                    throw new CompileException("IR_UNKNOWN_FIELD|关联右表字段不存在：" + rf + "（" + label + "）");
                }
                String op = normalizeJoinOp(str(c.get("op")));
                on.add("l." + q(lc.name) + " " + op + " r." + q(rc.name));
            }
            List<Col> cols = new ArrayList<>();
            Set<String> used = new HashSet<>();
            List<String> select = new ArrayList<>();
            for (Col c : left.cols) {
                used.add(c.name.toLowerCase(Locale.ROOT));
                select.add("l." + q(c.name) + " AS " + q(c.name));
                cols.add(new Col(c.name, c.type, c.sources));
            }
            List<Map<String, Object>> rightColsOut = new ArrayList<>();
            for (Col c : right.cols) {
                String outName = c.name;
                int k = 1;
                while (!used.add(outName.toLowerCase(Locale.ROOT))) {
                    outName = c.name + "_r" + (k == 1 ? "" : k);
                    k++;
                }
                select.add("r." + q(c.name) + " AS " + q(outName));
                cols.add(new Col(outName, c.type, c.sources));
                Map<String, Object> rcOut = new LinkedHashMap<>();
                rcOut.put("name", outName);
                rightColsOut.add(rcOut);
            }
            String joinSql = "INNER".equals(joinType) ? "INNER JOIN"
                    : "FULL".equals(joinType) ? "FULL OUTER JOIN" : joinType + " JOIN";
            String sql = "SELECT " + String.join(", ", select) + " FROM (" + left.sql + ") l " + joinSql
                    + " (" + right.sql + ") r ON " + String.join(" AND ", on);
            return withParams(new NodeOut(sql, cols), left, right);
        }

        private String normalizeJoinOp(String op) {
            String o = op.trim().toUpperCase(Locale.ROOT);
            switch (o) {
                case "=":
                case "==":
                case "EQ":
                    return "=";
                case "!=":
                case "<>":
                case "NE":
                    return "<>";
                case ">":
                case "GT":
                    return ">";
                case ">=":
                case "GTE":
                    return ">=";
                case "<":
                case "LT":
                    return "<";
                case "<=":
                case "LTE":
                    return "<=";
                default:
                    return "=";
            }
        }

        private NodeOut compileSetOp(String type, Map<String, Object> data, String label, List<NodeOut> ins) {
            NodeOut left = ins.get(0);
            NodeOut right = ins.get(1);
            if (left.cols.size() != right.cols.size()) {
                throw new CompileException("IR_SETOP_COLUMN_MISMATCH|" + TYPE_LABELS.get(type) + " 两侧字段数量不一致（左 "
                        + left.cols.size() + "，右 " + right.cols.size() + "，节点 " + label + "）");
            }
            List<Col> cols = new ArrayList<>();
            for (int i = 0; i < left.cols.size(); i++) {
                Col lc = left.cols.get(i);
                List<String> src = new ArrayList<>(lc.sources);
                for (String s : right.cols.get(i).sources) {
                    if (!src.contains(s)) {
                        src.add(s);
                    }
                }
                cols.add(new Col(lc.name, lc.type, src));
            }
            String sql;
            if ("union".equals(type)) {
                boolean all = boolVal(data.get("unionAll"), false);
                sql = "(" + left.sql + ") UNION" + (all ? " ALL" : "") + " (" + right.sql + ")";
            } else if ("postgresql".equals(dialect) || "duckdb".equals(dialect) || "oracle".equals(dialect) || "dm".equals(dialect)) {
                String kw;
                if ("intersect".equals(type)) {
                    kw = "INTERSECT";
                } else {
                    kw = ("oracle".equals(dialect) || "dm".equals(dialect)) ? "MINUS" : "EXCEPT";
                }
                sql = "(" + left.sql + ") " + kw + " (" + right.sql + ")";
            } else {
                // MySQL 8.0.28 及以下不支持 INTERSECT/EXCEPT，用 EXISTS/NOT EXISTS 按列位置模拟
                StringBuilder cmp = new StringBuilder();
                for (int i = 0; i < left.cols.size(); i++) {
                    if (i > 0) {
                        cmp.append(" AND ");
                    }
                    cmp.append("l.").append(q(left.cols.get(i).name)).append(" <=> r.").append(q(right.cols.get(i).name));
                }
                sql = "SELECT DISTINCT l.* FROM (" + left.sql + ") l WHERE "
                        + ("intersect".equals(type) ? "EXISTS" : "NOT EXISTS")
                        + " (SELECT 1 FROM (" + right.sql + ") r WHERE " + cmp + ")";
            }
            return withParams(new NodeOut(sql, cols), ins.get(0), ins.get(1));
        }

        private NodeOut compileArithmetic(Map<String, Object> data, String label, NodeOut in) {
            String alias = str(data.get("alias"));
            String expr = str(data.get("expression"));
            if (alias.isEmpty() || expr.isEmpty()) {
                throw new CompileException("IR_ARITH_EMPTY|算术节点需填写新字段名与表达式（" + label + "）");
            }
            Map<String, Col> colMap = new HashMap<>();
            for (Col c : in.cols) {
                colMap.put(c.name.toLowerCase(Locale.ROOT), c);
            }
            Matcher m = ARITH_TOKEN.matcher(expr);
            StringBuffer sb = new StringBuffer();
            List<String> sources = new ArrayList<>();
            while (m.find()) {
                String strTok = m.group("str");
                if (strTok != null) {
                    m.appendReplacement(sb, Matcher.quoteReplacement(strTok));
                    continue;
                }
                String tok = m.group("id");
                String upper = tok.toUpperCase(Locale.ROOT);
                boolean followedByParen = isFollowedByParen(expr, m.end());
                if (followedByParen) {
                    if (!ARITH_FUNCTIONS.contains(upper)) {
                        throw new CompileException("IR_ARITH_FUNC|算术表达式仅允许白名单函数（19 个），不允许：" + tok + "（" + label + "）");
                    }
                    m.appendReplacement(sb, Matcher.quoteReplacement(upper));
                } else if (ALLOWED_SQL_WORDS.contains(upper)) {
                    m.appendReplacement(sb, Matcher.quoteReplacement(upper));
                } else {
                    Col c = colMap.get(tok.toLowerCase(Locale.ROOT));
                    if (c == null) {
                        throw new CompileException("IR_UNKNOWN_FIELD|算术表达式字段不存在：" + tok + "（" + label + "）");
                    }
                    for (String s : c.sources) {
                        if (!sources.contains(s)) {
                            sources.add(s);
                        }
                    }
                    m.appendReplacement(sb, Matcher.quoteReplacement("t." + q(c.name)));
                }
            }
            m.appendTail(sb);
            String sql = "SELECT t.*, (" + sb + ") AS " + q(alias) + " FROM (" + in.sql + ") t";
            List<Col> cols = copyCols(in.cols);
            cols.add(new Col(alias, "decimal", sources));
            return withParams(new NodeOut(sql, cols), in);
        }

        private boolean isFollowedByParen(String s, int from) {
            int i = from;
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
                i++;
            }
            return i < s.length() && s.charAt(i) == '(';
        }

        private NodeOut compileDate(Map<String, Object> data, String label, NodeOut in) {
            String field = str(data.get("field"));
            String func = str(data.get("func")).toUpperCase(Locale.ROOT);
            String outAlias = str(data.get("alias"));
            if (field.isEmpty() || outAlias.isEmpty()) {
                throw new CompileException("IR_DATE_EMPTY|日期节点需填写日期字段与输出字段名（" + label + "）");
            }
            Col col = findCol(in.cols, field);
            if (col == null) {
                throw new CompileException("IR_UNKNOWN_FIELD|日期节点字段不存在：" + field + "（" + label + "）");
            }
            String colSql = "t." + q(col.name);
            String expr;
            String outType = "int";
            boolean nativeDialect = "postgresql".equals(dialect) || "oracle".equals(dialect) || "dm".equals(dialect);
            switch (func) {
                case "YEAR":
                    expr = "YEAR(" + colSql + ")";
                    break;
                case "MONTH":
                    expr = "MONTH(" + colSql + ")";
                    break;
                case "DAY":
                    expr = "DAY(" + colSql + ")";
                    break;
                case "HOUR":
                    expr = "HOUR(" + colSql + ")";
                    break;
                case "MINUTE":
                    expr = nativeDialect ? "EXTRACT(MINUTE FROM " + colSql + ")" : "MINUTE(" + colSql + ")";
                    break;
                case "SECOND":
                    expr = nativeDialect ? "EXTRACT(SECOND FROM " + colSql + ")" : "SECOND(" + colSql + ")";
                    break;
                case "QUARTER":
                    expr = nativeDialect ? "TO_NUMBER(TO_CHAR(" + colSql + ", 'Q'))" : "QUARTER(" + colSql + ")";
                    break;
                case "WEEK":
                    expr = nativeDialect ? "TO_NUMBER(TO_CHAR(" + colSql + ", 'IW'))" : "WEEK(" + colSql + ")";
                    break;
                case "DAYOFWEEK":
                    expr = "DAYOFWEEK(" + colSql + ")";
                    break;
                case "DATE":
                    expr = "DATE(" + colSql + ")";
                    outType = "date";
                    break;
                case "DATE_FORMAT": {
                    String fmt = str(data.get("format"));
                    if (fmt.isEmpty()) {
                        fmt = "%Y-%m-%d";
                    }
                    expr = nativeDialect
                            ? "TO_CHAR(" + colSql + ", " + literal(toOracleFormat(fmt), "varchar") + ")"
                            : "DATE_FORMAT(" + colSql + ", " + literal(fmt, "varchar") + ")";
                    outType = "varchar";
                    break;
                }
                case "DATE_ADD":
                case "DATE_SUB": {
                    int days = intVal(data.get("days"), intVal(data.get("format"), 0));
                    int delta = "DATE_SUB".equals(func) ? -Math.abs(days) : Math.abs(days);
                    if ("mysql".equals(dialect)) {
                        expr = ("DATE_SUB".equals(func) ? "DATE_SUB(" : "DATE_ADD(") + colSql + ", INTERVAL " + Math.abs(days) + " DAY)";
                    } else if ("postgresql".equals(dialect) || "duckdb".equals(dialect)) {
                        expr = "(" + colSql + " + (" + delta + ") * INTERVAL '1 day')";
                    } else {
                        expr = "(" + colSql + " + (" + delta + "))";
                    }
                    outType = "date";
                    break;
                }
                case "DATEDIFF": {
                    String field2 = str(data.get("field2"));
                    Col col2 = findCol(in.cols, field2);
                    if (col2 == null) {
                        throw new CompileException("IR_DATE_EMPTY|DATEDIFF 需填写第二个日期字段 field2（" + label + "）");
                    }
                    String other = "t." + q(col2.name);
                    if ("mysql".equals(dialect)) {
                        expr = "DATEDIFF(" + colSql + ", " + other + ")";
                    } else {
                        expr = "(CAST(" + colSql + " AS DATE) - CAST(" + other + " AS DATE))";
                    }
                    break;
                }
                default:
                    throw new CompileException("IR_DATE_FUNC|不支持的日期函数：" + func + "（" + label + "）");
            }
            String sql = "SELECT t.*, " + expr + " AS " + q(outAlias) + " FROM (" + in.sql + ") t";
            List<Col> cols = copyCols(in.cols);
            cols.add(new Col(outAlias, outType, col.sources));
            return withParams(new NodeOut(sql, cols), in);
        }

        private NodeOut compileSql(Map<String, Object> data, String label, List<NodeOut> ins) {
            String raw = str(data.get("sql"));
            if (raw.isEmpty()) {
                throw new CompileException("IR_SQL_EMPTY|SQL 节点内容不能为空（" + label + "）");
            }
            while (raw.endsWith(";")) {
                raw = raw.substring(0, raw.length() - 1).trim();
            }
            if (raw.contains(";")) {
                throw new CompileException("IR_SQL_UNSAFE|SQL 节点只允许单条 SELECT 语句（" + label + "）");
            }
            String upper = raw.toUpperCase(Locale.ROOT);
            if (!upper.startsWith("SELECT") && !upper.startsWith("WITH")) {
                throw new CompileException("IR_SQL_UNSAFE|SQL 节点只允许 SELECT / WITH 查询（" + label + "）");
            }
            List<Map<String, Object>> declared = sqlOutputColumns(data);
            if (declared.isEmpty()) {
                throw new CompileException("IR_SQL_NO_OUTPUT_COLUMNS|SQL 节点需自行声明输出列（outputColumns）（" + label + "）");
            }
            NodeOut in = ins.isEmpty() ? null : ins.get(0);
            int inputOccurrences = 0;
            if (in != null) {
                if (!raw.contains("{{input}}")) {
                    throw new CompileException("IR_SQL_NO_PLACEHOLDER|SQL 节点有输入连线时需使用 {{input}} 占位（" + label + "）");
                }
                inputOccurrences = raw.split(java.util.regex.Pattern.quote("{{input}}"), -1).length - 1;
                raw = raw.replace("{{input}}", "(" + in.sql + ")");
            }
            List<Col> cols = new ArrayList<>();
            for (Map<String, Object> d : declared) {
                String name = str(d.get("name"));
                String type = str(d.get("type"));
                List<String> sources = new ArrayList<>();
                if (in != null) {
                    Col base = findCol(in.cols, name);
                    if (base != null) {
                        if (type.isEmpty()) {
                            type = base.type;
                        }
                        sources.addAll(base.sources);
                    }
                }
                if (type.isEmpty()) {
                    type = "varchar";
                }
                cols.add(new Col(name, type, sources));
            }
            NodeOut out = new NodeOut(raw, cols);
            for (int k = 0; k < inputOccurrences; k++) {
                out.params.addAll(in.params);
            }
            return out;
        }

        /** MySQL DATE_FORMAT 格式转 Oracle/达梦 TO_CHAR 格式 */
        private String toOracleFormat(String fmt) {
            return fmt.replace("%Y", "YYYY").replace("%y", "YY").replace("%m", "MM").replace("%d", "DD")
                    .replace("%H", "HH24").replace("%i", "MI").replace("%s", "SS").replace("%M", "MONTH");
        }

        // ---------- 公共 ----------

        private List<Col> copyCols(List<Col> cols) {
            List<Col> list = new ArrayList<>();
            for (Col c : cols) {
                list.add(new Col(c.name, c.type, c.sources));
            }
            return list;
        }

        private Col findCol(List<Col> cols, String name) {
            if (cols == null || name == null) {
                return null;
            }
            for (Col c : cols) {
                if (c.name.equals(name)) {
                    return c;
                }
            }
            for (Col c : cols) {
                if (c.name.equalsIgnoreCase(name)) {
                    return c;
                }
            }
            return null;
        }

        private String q(String ident) {
            if (ident == null) {
                return "";
            }
            if ("mysql".equals(dialect)) {
                return "`" + ident.replace("`", "``") + "`";
            }
            return "\"" + ident.replace("\"", "\"\"") + "\"";
        }

        private String quoteTable(String tableName) {
            String[] parts = tableName.split("\\.");
            List<String> qs = new ArrayList<>();
            for (String p : parts) {
                qs.add(q(p.trim()));
            }
            return String.join(".", qs);
        }

        private String literal(Object value, String colType) {
            String s = value == null ? "" : String.valueOf(value).trim();
            if (s.isEmpty() || "NULL".equalsIgnoreCase(s)) {
                return "NULL";
            }
            if (isNumericType(colType) && s.matches("-?\\d+(\\.\\d+)?")) {
                return s;
            }
            if ("true".equalsIgnoreCase(s) && isNumericType(colType)) {
                return "1";
            }
            if ("false".equalsIgnoreCase(s) && isNumericType(colType)) {
                return "0";
            }
            return "'" + s.replace("'", "''") + "'";
        }
    }
}
