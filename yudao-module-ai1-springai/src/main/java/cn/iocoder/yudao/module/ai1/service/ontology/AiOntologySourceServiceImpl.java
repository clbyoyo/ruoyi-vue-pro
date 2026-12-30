package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyObjectDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyObjectTypeDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyPropertyDO;
import cn.iocoder.yudao.module.ai1.dal.mysql.ontology.AiOntologyObjectMapper;
import cn.iocoder.yudao.module.ai1.dal.mysql.ontology.AiOntologyPropertyMapper;
import cn.iocoder.yudao.module.ai1.enums.ontology.AiOntologyDataTypeEnum;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import javax.annotation.Resource;
import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * AI 本体-源表取值 Service 实现
 *
 * 安全前提：表名、字段名全部来自 information_schema 校验，只允许 [A-Za-z0-9_] ，
 * 拼进 SQL 前一律反引号包裹，避免任何拼接注入。
 *
 * @author yudao
 */
@Slf4j
@Service
@Validated
public class AiOntologySourceServiceImpl implements AiOntologySourceService {

    /**
     * 合法标识符：表名 / 字段名
     */
    /** 来源表/字段名：Unicode 字母数字（含中文）、下划线，允许数字开头 */
    private static final Pattern SAFE_IDENTIFIER = Pattern.compile("^[\\p{L}\\p{N}_]{1,128}$");

    /**
     * 下拉最多返回多少个候选值
     */
    private static final int OPTION_LIMIT = 60;

    /**
     * 抽样时最多拉取多少行原始数据
     */
    private static final int SAMPLE_SCAN_LIMIT = 300;

    /**
     * 支持从源表取值的属性类型：文本与数值。日期、布尔、枚举、引用都有专门的控件或数据来源
     */
    private static final Set<String> OPTION_DATA_TYPES = Set.of(
            AiOntologyDataTypeEnum.TEXT.getType(), AiOntologyDataTypeEnum.NUMBER.getType());

    /**
     * 单次请求最多取几个属性的值，避免属性很多的类型把页面拖慢
     */
    private static final int OPTION_PROPERTY_LIMIT = 15;

    /**
     * 大表阈值：超过这个行数、且字段没有索引时不做 distinct 取值，避免每次都全表扫
     */
    private static final int BIG_TABLE_ROWS = 200_000;

    /**
     * 收集已有实例值时最多扫多少条实例
     */
    private static final int INSTANCE_SCAN_LIMIT = 1000;

    @Resource
    private DataSource dataSource;

    @Resource
    private AiOntologySchemaService schemaService;

    @Resource
    private AiOntologyPropertyMapper propertyMapper;

    @Resource
    private AiOntologyObjectMapper objectMapper;

    @Resource
    private AiOntologyDatasourceService datasourceService;

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private JdbcTemplate jdbcTemplate;

    @Override
    public Map<String, List<String>> getPropertyOptions(Long objectTypeId, List<String> propertyCodes) {
        AiOntologyObjectTypeDO type = schemaService.validateObjectTypeExists(objectTypeId);
        List<AiOntologyPropertyDO> props = propertyMapper.selectListByObjectTypeId(objectTypeId);
        return collectValues(type, props, propertyCodes, OPTION_LIMIT);
    }

    @Override
    public Map<String, List<String>> getSampleValues(AiOntologyObjectTypeDO type, List<AiOntologyPropertyDO> props,
                                                     int perColumn) {
        return collectValues(type, props, null, Math.max(1, Math.min(perColumn, OPTION_LIMIT)));
    }

    @Override
    public List<Map<String, Object>> sampleRows(AiOntologyObjectTypeDO type, List<AiOntologyPropertyDO> props,
                                                int count) {
        if (type == null || props == null || props.isEmpty() || count <= 0) {
            return Collections.emptyList();
        }
        // 解析源表：先主库，再按已配置的外部数据源（数据管理）逐个查找
        ResolvedTable ref = resolveSource(type);
        if (ref == null) {
            return Collections.emptyList();
        }
        // 只取有源字段的属性，按查询列顺序记录对应属性定义
        List<String> columns = new ArrayList<>();
        List<AiOntologyPropertyDO> mappedProps = new ArrayList<>();
        for (AiOntologyPropertyDO prop : props) {
            String column = safeColumn(prop.getSourceColumn());
            if (column != null && !columns.contains(column)) {
                columns.add(column);
                mappedProps.add(prop);
            }
        }
        if (columns.isEmpty()) {
            return Collections.emptyList();
        }
        String columnSql = columns.stream().map(c -> quoteIdentifier(ref.dbType, c))
                .collect(Collectors.joining(","));
        String sql = withLimit("SELECT " + columnSql + " FROM " + quoteIdentifier(ref.dbType, ref.table),
                ref.dbType, SAMPLE_SCAN_LIMIT);
        List<Map<String, Object>> rows = new ArrayList<>();
        try (Connection conn = ref.main ? dataSource.getConnection() : datasourceService.connection(ref.dsId);
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            ResultSetMetaData md = rs.getMetaData();
            int colCount = Math.min(md.getColumnCount(), mappedProps.size());
            while (rs.next()) {
                Map<String, Object> properties = new LinkedHashMap<>();
                for (int i = 0; i < colCount; i++) {
                    Object value = convertValue(mappedProps.get(i), rs.getObject(i + 1));
                    if (value != null) {
                        properties.put(mappedProps.get(i).getCode(), value);
                    }
                }
                if (!properties.isEmpty()) {
                    rows.add(properties);
                }
            }
        } catch (Exception ex) {
            log.warn("[sampleRows][表 {}（数据源 {}）读取失败，跳过]", ref.table, ref.main ? "主库" : ref.dsId, ex);
            return Collections.emptyList();
        }
        if (rows.isEmpty()) {
            return Collections.emptyList();
        }
        // 表中有数据：随机抽取 count 条真实记录（避免总是只取前面几行）
        List<Map<String, Object>> shuffled = new ArrayList<>(rows);
        Collections.shuffle(shuffled);
        return shuffled.size() > count ? new ArrayList<>(shuffled.subList(0, count)) : shuffled;
    }

    /**
     * 解析对象类型的来源表所在库：主库优先，其次遍历启用状态的外部数据源（数据管理配置）
     */
    private ResolvedTable resolveSource(AiOntologyObjectTypeDO type) {
        String table = StrUtil.trim(type.getSourceTable());
        if (StrUtil.isBlank(table) || !SAFE_IDENTIFIER.matcher(table).matches()) {
            return null;
        }
        if (resolveTable(type) != null) {
            return new ResolvedTable(table, null, "mysql", true);
        }
        List<Map<String, Object>> configs;
        try {
            configs = datasourceService.list();
        } catch (RuntimeException ex) {
            log.warn("[resolveSource][读取数据源配置失败] table={}", table, ex);
            return null;
        }
        if (CollUtil.isEmpty(configs)) {
            return null;
        }
        for (Map<String, Object> cfg : configs) {
            Object status = cfg.get("status");
            if (status != null && "1".equals(String.valueOf(status))) {
                continue;
            }
            Object idObj = cfg.get("id");
            if (!(idObj instanceof Number)) {
                continue;
            }
            long dsId = ((Number) idObj).longValue();
            String dbType = StrUtil.blankToDefault(
                    Objects.toString(cfg.get("dbType"), Objects.toString(cfg.get("db_type"), "mysql")), "mysql")
                    .toLowerCase();
            try (Connection conn = datasourceService.connection(dsId)) {
                if (tableExists(conn, table)) {
                    return new ResolvedTable(table, dsId, dbType, false);
                }
            } catch (Exception ignored) {
                // 单个数据源连接失败不影响继续尝试其它配置
            }
        }
        return null;
    }

    private boolean tableExists(Connection conn, String table) throws Exception {
        String catalog = null;
        try {
            catalog = conn.getCatalog();
        } catch (Exception ignored) {
            // 部分驱动不支持 catalog
        }
        try (ResultSet rs = conn.getMetaData().getTables(catalog, null, table, null)) {
            while (rs.next()) {
                if (table.equalsIgnoreCase(rs.getString("TABLE_NAME"))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String quoteIdentifier(String dbType, String identifier) {
        if ("sqlserver".equals(dbType)) {
            return "[" + identifier + "]";
        }
        if ("oracle".equals(dbType) || "postgresql".equals(dbType) || "dm".equals(dbType) || "dameng".equals(dbType)) {
            return "\"" + identifier + "\"";
        }
        return "`" + identifier + "`";
    }

    private static String withLimit(String sql, String dbType, int limit) {
        if ("sqlserver".equals(dbType)) {
            return sql.startsWith("SELECT ") ? "SELECT TOP " + limit + " " + sql.substring(7) : sql;
        }
        if ("oracle".equals(dbType)) {
            return sql + " FETCH FIRST " + limit + " ROWS ONLY";
        }
        return sql + " LIMIT " + limit;
    }

    /**
     * 将数据库原始值按属性类型转换为实例属性值，保证布尔/数字类型与页面控件匹配
     */
    private static Object convertValue(AiOntologyPropertyDO prop, Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof java.sql.Timestamp ts) {
            return ts.toLocalDateTime().format(DATE_TIME);
        }
        if (value instanceof java.sql.Date d) {
            return d.toLocalDate().toString();
        }
        if (value instanceof java.sql.Time t) {
            return t.toLocalTime().toString();
        }
        if (value instanceof LocalDateTime ldt) {
            return ldt.format(DATE_TIME);
        }
        if (value instanceof LocalDate ld) {
            return ld.toString();
        }
        if (value instanceof OffsetDateTime odt) {
            return odt.toLocalDateTime().format(DATE_TIME);
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return null;
        }
        String dataType = prop.getDataType();
        if (AiOntologyDataTypeEnum.BOOL.getType().equals(dataType)) {
            String lower = text.toLowerCase();
            if (Set.of("1", "true", "yes", "y", "是").contains(lower)) {
                return Boolean.TRUE;
            }
            if (Set.of("0", "false", "no", "n", "否").contains(lower)) {
                return Boolean.FALSE;
            }
            return null;
        }
        if (AiOntologyDataTypeEnum.NUMBER.getType().equals(dataType)) {
            if (value instanceof Number) {
                return value;
            }
            String cleaned = text.replace(",", "").replace("，", "");
            try {
                return new BigDecimal(cleaned);
            } catch (NumberFormatException ex) {
                return text;
            }
        }
        if (AiOntologyDataTypeEnum.DATE.getType().equals(dataType)) {
            return text.length() >= 10 ? text.substring(0, 10) : text;
        }
        if (AiOntologyDataTypeEnum.DATETIME.getType().equals(dataType)) {
            String normalized = text.replace('T', ' ');
            return normalized.length() > 19 ? normalized.substring(0, 19) : normalized;
        }
        return text;
    }

    private static final class ResolvedTable {
        private final String table;
        private final Long dsId;
        private final String dbType;
        private final boolean main;

        private ResolvedTable(String table, Long dsId, String dbType, boolean main) {
            this.table = table;
            this.dsId = dsId;
            this.dbType = dbType;
            this.main = main;
        }
    }

    // ==================== 内部方法 ====================

    /**
     * 按属性逐个取 distinct 值。表不存在、字段不存在、类型不支持时静默跳过，不报错影响页面。
     *
     * 取值来源有两层：
     * 1）有来源表/来源字段（反向建模）→ 直接取库里真实值，这是最准的；
     * 2）手工建的对象类型没有来源表 → 退化为收集已有实例里用过的值，
     *    保证「下拉里总能选到之前填过的值」，不至于因为来源缺失就完全没有下拉。
     */
    private Map<String, List<String>> collectValues(AiOntologyObjectTypeDO type, List<AiOntologyPropertyDO> props,
                                                    List<String> propertyCodes, int limit) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        String table = resolveTable(type);
        boolean bigTable = table != null && isBigTable(table);
        List<AiOntologyObjectDO> instances = null;
        for (AiOntologyPropertyDO prop : props) {
            if (result.size() >= OPTION_PROPERTY_LIMIT) {
                break;
            }
            if (propertyCodes != null && !propertyCodes.isEmpty()
                    && !propertyCodes.contains(prop.getCode())) {
                continue;
            }
            if (!OPTION_DATA_TYPES.contains(prop.getDataType())) {
                continue;
            }
            List<String> values = Collections.emptyList();
            String column = safeColumn(prop.getSourceColumn());
            // 大表 + 无索引：distinct 会全表扫，宁可退回实例值也不拖慢页面
            boolean tableUsable = table != null && column != null && columnExists(table, column)
                    && !(bigTable && !isIndexed(table, column));
            if (tableUsable) {
                values = distinctValues(table, column, limit);
            }
            if (values.isEmpty()) {
                if (instances == null) {
                    instances = objectMapper.selectListByObjectTypeId(type.getId());
                }
                values = instanceValues(instances, prop.getCode(), limit);
            }
            if (!values.isEmpty()) {
                result.put(prop.getCode(), values);
            }
        }
        return result;
    }

    /**
     * 从已有实例里收集某个属性用过的值，按出现次数排序
     */
    private List<String> instanceValues(List<AiOntologyObjectDO> instances, String propertyCode, int limit) {
        if (CollUtil.isEmpty(instances)) {
            return Collections.emptyList();
        }
        Map<String, Integer> counter = new LinkedHashMap<>();
        int scanned = 0;
        for (AiOntologyObjectDO instance : instances) {
            if (++scanned > INSTANCE_SCAN_LIMIT) {
                break;
            }
            Map<String, Object> properties = instance.getProperties();
            if (properties == null) {
                continue;
            }
            Object value = properties.get(propertyCode);
            if (value == null || StrUtil.isBlank(String.valueOf(value))) {
                continue;
            }
            String text = StrUtil.maxLength(StrUtil.trim(String.valueOf(value)), 200);
            counter.merge(text, 1, Integer::sum);
        }
        return counter.entrySet().stream()
                .sorted((a, b) -> b.getValue() - a.getValue())
                .limit(limit)
                .map(Map.Entry::getKey)
                .collect(Collectors.toList());
    }

    private boolean isBigTable(String table) {
        try {
            Long rows = jdbcTemplate().queryForObject(
                    "SELECT TABLE_ROWS FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE()"
                            + " AND TABLE_NAME = ?", Long.class, table);
            return rows != null && rows > BIG_TABLE_ROWS;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private boolean isIndexed(String table, String column) {
        Integer count = jdbcTemplate().queryForObject(
                "SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE()"
                        + " AND TABLE_NAME = ? AND COLUMN_NAME = ?", Integer.class, table, column);
        return count != null && count > 0;
    }

    /**
     * 按出现频次排序取值：高频值（如状态、类型）排前面，选择时更顺手
     */
    private List<String> distinctValues(String table, String column, int limit) {
        String quoted = "`" + column + "`";
        String sql = "SELECT " + quoted + " AS v FROM `" + table + "` WHERE " + quoted + " IS NOT NULL"
                + " AND " + quoted + " <> '' GROUP BY " + quoted + " ORDER BY COUNT(*) DESC LIMIT " + limit;
        try {
            List<String> values = jdbcTemplate().queryForList(sql, String.class);
            return values.stream().filter(StrUtil::isNotBlank)
                    .map(v -> StrUtil.maxLength(StrUtil.trim(v), 200))
                    .collect(Collectors.toList());
        } catch (RuntimeException ex) {
            log.warn("[distinctValues][表 {}.{} 取值失败，已跳过]", table, column, ex);
            return Collections.emptyList();
        }
    }

    private boolean columnExists(String table, String column) {
        Integer count = jdbcTemplate().queryForObject(
                "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()"
                        + " AND TABLE_NAME = ? AND COLUMN_NAME = ?", Integer.class, table, column);
        return count != null && count > 0;
    }

    /**
     * 解析对象类型的来源表：必须存在、且名字合法
     */
    private String resolveTable(AiOntologyObjectTypeDO type) {
        String table = StrUtil.trim(type.getSourceTable());
        if (StrUtil.isBlank(table) || !SAFE_IDENTIFIER.matcher(table).matches()) {
            return null;
        }
        Integer count = jdbcTemplate().queryForObject(
                "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?",
                Integer.class, table);
        return count != null && count > 0 ? table : null;
    }

    private String safeColumn(String sourceColumn) {
        String column = StrUtil.trim(sourceColumn);
        return StrUtil.isNotBlank(column) && SAFE_IDENTIFIER.matcher(column).matches() ? column : null;
    }

    private JdbcTemplate jdbcTemplate() {
        if (jdbcTemplate == null) {
            jdbcTemplate = new JdbcTemplate(dataSource);
        }
        return jdbcTemplate;
    }

}
