package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.*;
import cn.iocoder.yudao.module.ai1.dal.mysql.ontology.*;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 本体场景数据映射接入 Service 实现（一期试点：财务监督场景 + qy_fin）
 *
 * @author yudao
 */
@Service
@Slf4j
public class AiOntologySceneMappingServiceImpl implements AiOntologySceneMappingService {

    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Pattern SAFE_IDENT = Pattern.compile("^[A-Za-z_][A-Za-z0-9_$]{0,63}$");

    @Resource
    private AiOntologyMappingMapper mappingMapper;
    @Resource
    private AiOntologyExtractLogMapper extractLogMapper;
    @Resource
    private AiOntologyObjectMapper objectMapper;
    @Resource
    private AiOntologyObjectTypeMapper objectTypeMapper;
    @Resource
    private AiOntologyPropertyMapper propertyMapper;
    @Resource
    private AiOntologyLinkMapper linkMapper;
    @Resource
    private AiOntologyLinkTypeMapper linkTypeMapper;
    @Resource
    private AiOntologyDatasourceService datasourceService;
    @Resource
    private AiOntologyScenePermissionService scenePermissionService;

    // ==================== 映射配置 CRUD ====================

    @Override
    public List<Map<String, Object>> list(Long ontologyId) {
        scenePermissionService.requireAccess(ontologyId);
        Map<Long, String> typeNames = new HashMap<>();
        for (AiOntologyObjectTypeDO t : objectTypeMapper.selectListByOntologyId(ontologyId)) {
            typeNames.put(t.getId(), t.getName() + "（" + t.getCode() + "）");
        }
        Map<Long, String> dsNames = datasourceNames();
        List<Map<String, Object>> out = new ArrayList<>();
        for (AiOntologyMappingDO m : mappingMapper.selectListByOntologyId(ontologyId)) {
            Map<String, Object> row = baseMap(m, typeNames, dsNames);
            row.put("fields", parseJsonObject(m.getFieldMapping()));
            row.put("relations", parseJsonArray(m.getRelationConfig()));
            out.add(row);
        }
        return out;
    }

    @Override
    public Map<String, Object> get(Long id) {
        AiOntologyMappingDO m = id == null ? null : mappingMapper.selectById(id);
        if (m == null) throw new IllegalArgumentException("映射配置不存在：" + id);
        scenePermissionService.requireAccess(m.getOntologyId());
        Map<String, Object> row = baseMap(m, typeNames(m.getOntologyId()), datasourceNames());
        row.put("fields", parseJsonObject(m.getFieldMapping()));
        row.put("relations", parseJsonArray(m.getRelationConfig()));
        return row;
    }

    @Override
    public Map<String, Object> save(Map<String, Object> req) {
        scenePermissionService.requireSuperAdmin();
        if (req == null) throw new IllegalArgumentException("请求参数不能为空");
        Long id = longVal(req.get("id"));
        AiOntologyMappingDO exist = id == null ? null : mappingMapper.selectById(id);
        Long ontologyId = longVal(req.get("ontologyId"));
        if (ontologyId == null && exist != null) ontologyId = exist.getOntologyId();
        if (ontologyId == null) throw new IllegalArgumentException("ontologyId 不能为空");
        Long objectTypeId = longVal(req.get("objectTypeId"));
        if (objectTypeId == null && exist != null) objectTypeId = exist.getObjectTypeId();
        if (objectTypeId == null) throw new IllegalArgumentException("请选择映射的对象类型");
        final Long finalOntologyId = ontologyId;
        final Long finalObjectTypeId = objectTypeId;
        AiOntologyObjectTypeDO type = objectTypeMapper.selectListByOntologyId(finalOntologyId).stream()
                .filter(t -> t.getId().equals(finalObjectTypeId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("对象类型不存在或不属于当前本体：" + finalObjectTypeId));
        String sourceType = "TABLE";
        Long datasourceId = longVal(req.get("datasourceId"));
        if (datasourceId == null && exist != null) datasourceId = exist.getDatasourceId();
        if (datasourceId == null) throw new IllegalArgumentException("请选择数据源");
        String sourceTable = firstNonEmpty(str(req.get("sourceTable")), exist == null ? "" : exist.getSourceTable());
        if (sourceTable.isEmpty()) throw new IllegalArgumentException("请填写来源表");
        safeIdent(sourceTable, "来源表");
        List<String> columns = columnNames(datasourceId, sourceTable);
        if (columns.isEmpty()) throw new IllegalArgumentException("来源表不存在或没有字段：" + sourceTable);
        String codeField = matchColumn(firstNonEmpty(str(req.get("codeField")), exist == null ? "" : exist.getCodeField()), columns);
        if (codeField.isEmpty()) codeField = defaultCodeField(columns);
        if (codeField.isEmpty()) throw new IllegalArgumentException("无法确定编码字段，请手工指定 codeField");
        String nameField = matchColumn(firstNonEmpty(str(req.get("nameField")), exist == null ? "" : exist.getNameField()), columns);
        if (nameField.isEmpty()) nameField = defaultNameField(columns, codeField);
        String syncMode = firstNonEmpty(str(req.get("syncMode")), exist == null ? "FULL" : exist.getSyncMode()).toUpperCase(Locale.ROOT);
        if (!"FULL".equals(syncMode) && !"INCREMENTAL".equals(syncMode)) syncMode = "FULL";
        String watermarkField = matchColumn(firstNonEmpty(str(req.get("watermarkField")), exist == null ? "" : exist.getWatermarkField()), columns);
        if ("INCREMENTAL".equals(syncMode) && watermarkField.isEmpty()) {
            throw new IllegalArgumentException("增量同步必须指定水位字段（watermarkField）");
        }
        if (!watermarkField.isEmpty() && matchColumn(watermarkField, columns).isEmpty()) {
            throw new IllegalArgumentException("水位字段不存在于来源表：" + watermarkField);
        }

        // 字段映射：显式传入优先，否则按对象类型属性与来源表列同名（忽略大小写）自动派生
        List<AiOntologyPropertyDO> props = propertyMapper.selectListByObjectTypeId(objectTypeId);
        Map<String, String> propToCol = new LinkedHashMap<>();
        Object rawFields = req.get("fieldMapping");
        if (rawFields != null) {
            JSONObject fm = parseJsonObject(rawFields);
            if (fm != null && fm.get("properties") instanceof Map) {
                Map<?, ?> pm = fm.get("properties") instanceof Map ? (Map<?, ?>) fm.get("properties") : fm;
                for (Map.Entry<?, ?> e : pm.entrySet()) {
                    String prop = String.valueOf(e.getKey()).trim();
                    String col = matchColumn(String.valueOf(e.getValue()).trim(), columns);
                    if (!prop.isEmpty() && !col.isEmpty()) propToCol.put(prop, col);
                }
            }
        }
        if (propToCol.isEmpty()) propToCol = autoPropertyMap(props, columns);
        JSONObject fieldMapping = new JSONObject();
        fieldMapping.set("code", codeField);
        fieldMapping.set("name", nameField);
        JSONObject propJson = new JSONObject();
        for (Map.Entry<String, String> e : propToCol.entrySet()) propJson.set(e.getKey(), e.getValue());
        fieldMapping.set("properties", propJson);

        // 关系映射：[{linkCode, column, targetProperty, targetTypeCode?}]
        Map<String, Long> linkCodes = new HashMap<>();
        for (AiOntologyLinkTypeDO lt : linkTypeMapper.selectListByOntologyId(ontologyId)) {
            linkCodes.put(lt.getCode(), lt.getId());
        }
        JSONArray relations = new JSONArray();
        Object rawRel = req.get("relationConfig");
        if (rawRel != null) {
            JSONArray arr = parseJsonArray(rawRel);
            for (Object o : arr) {
                JSONObject r = parseJsonObject(o);
                if (r == null) continue;
                String linkCode = str(r.get("linkCode")).trim();
                String column = matchColumn(str(r.get("column")).trim(), columns);
                String targetProperty = str(r.get("targetProperty")).trim();
                String targetTypeCode = str(r.get("targetTypeCode")).trim();
                if (linkCode.isEmpty() && column.isEmpty() && targetProperty.isEmpty()) continue;
                if (linkCode.isEmpty() || !linkCodes.containsKey(linkCode)) {
                    throw new IllegalArgumentException("关系类型不存在：" + linkCode);
                }
                if (column.isEmpty()) throw new IllegalArgumentException("关系映射的关联字段不存在：" + r.get("column"));
                if (targetProperty.isEmpty()) throw new IllegalArgumentException("关系映射的目标属性不能为空");
                JSONObject nr = new JSONObject();
                nr.set("linkCode", linkCode);
                nr.set("column", column);
                nr.set("targetProperty", targetProperty);
                if (!targetTypeCode.isEmpty()) nr.set("targetTypeCode", targetTypeCode);
                relations.add(nr);
            }
        }

        String enabledStr = str(req.get("enabled"));
        int enabled = enabledStr.isEmpty() ? (exist == null || exist.getEnabled() == null ? 1 : exist.getEnabled())
                : (isTrue(req.get("enabled")) ? 1 : 0);
        String name = firstNonEmpty(str(req.get("name")), exist == null ? "" : exist.getName());
        if (name.isEmpty()) name = type.getName() + "数据映射";

        JSONObject sourceConfig = new JSONObject();
        sourceConfig.set("datasourceId", datasourceId);
        sourceConfig.set("datasourceName", datasourceNames().getOrDefault(datasourceId, ""));
        sourceConfig.set("sourceTable", sourceTable);

        AiOntologyMappingDO m = new AiOntologyMappingDO();
        m.setId(id);
        m.setOntologyId(finalOntologyId);
        m.setObjectTypeId(objectTypeId);
        m.setName(name);
        m.setSourceType(sourceType);
        m.setSourceConfig(sourceConfig.toString());
        m.setFieldMapping(fieldMapping.toString());
        m.setSyncMode(syncMode);
        m.setDatasourceId(datasourceId);
        m.setSourceTable(sourceTable);
        m.setCodeField(codeField);
        m.setNameField(nameField);
        m.setWatermarkField(watermarkField);
        if (req.containsKey("watermarkValue")) {
            m.setWatermarkValue(limit(str(req.get("watermarkValue")).trim(), 60));
        } else if (exist != null && exist.getWatermarkValue() != null) {
            m.setWatermarkValue(exist.getWatermarkValue());
        } else {
            m.setWatermarkValue("");
        }
        boolean sourceChanged = exist != null && (!Objects.equals(exist.getSourceTable(), sourceTable)
                || !Objects.equals(exist.getSourceType(), sourceType));
        if (sourceChanged) {
            // 换表 / 换来源后原水位失效
            m.setWatermarkValue("");
        }
        m.setRelationConfig(relations.isEmpty() ? null : relations.toString());
        m.setEnabled(enabled);
        m.setLastStatus(exist == null || exist.getLastStatus() == null ? "" : exist.getLastStatus());
        m.setLastMessage(exist == null || exist.getLastMessage() == null ? "" : exist.getLastMessage());
        if (id == null) {
            mappingMapper.insert(m);
        } else {
            if (exist == null) throw new IllegalArgumentException("映射配置不存在：" + id);
            mappingMapper.updateById(m);
        }
        Map<String, Object> out = get(m.getId());
        out.put("saved", true);
        return out;
    }

    @Override
    public Boolean delete(Long id) {
        scenePermissionService.requireSuperAdmin();
        AiOntologyMappingDO m = id == null ? null : mappingMapper.selectById(id);
        if (m == null) throw new IllegalArgumentException("映射配置不存在：" + id);
        mappingMapper.deleteById(id);
        return true;
    }

    @Override
    public Map<String, Object> options(Long ontologyId) {
        scenePermissionService.requireAccess(ontologyId);
        List<Map<String, Object>> datasources = new ArrayList<>();
        try {
            for (Map<String, Object> d : datasourceService.list()) {
                Map<String, Object> x = new LinkedHashMap<>();
                x.put("id", d.get("id"));
                x.put("code", d.get("code"));
                x.put("name", d.get("name"));
                x.put("dbType", d.get("dbType"));
                x.put("dbName", d.get("dbName"));
                datasources.add(x);
            }
        } catch (Exception ignore) { }
        Set<Long> mappedTypes = mappingMapper.selectListByOntologyId(ontologyId).stream()
                .map(AiOntologyMappingDO::getObjectTypeId).collect(Collectors.toSet());
        List<Map<String, Object>> objectTypes = new ArrayList<>();
        for (AiOntologyObjectTypeDO t : objectTypeMapper.selectListByOntologyId(ontologyId)) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("id", t.getId());
            x.put("code", t.getCode());
            x.put("name", t.getName());
            x.put("sourceTable", t.getSourceTable());
            x.put("mapped", mappedTypes.contains(t.getId()));
            objectTypes.add(x);
        }
        List<Map<String, Object>> mappings = new ArrayList<>();
        for (AiOntologyMappingDO m : mappingMapper.selectListByOntologyId(ontologyId)) {
            mappings.add(mapOf("id", m.getId(), "name", m.getName(), "objectTypeId", m.getObjectTypeId(),
                    "sourceTable", m.getSourceTable(), "datasourceId", m.getDatasourceId(),
                    "enabled", m.getEnabled()));
        }
        return mapOf("datasources", datasources, "objectTypes", objectTypes, "mappings", mappings);
    }

    @Override
    public List<Map<String, Object>> tables(Long datasourceId) {
        scenePermissionService.requireSuperAdmin();
        if (datasourceId == null) throw new IllegalArgumentException("datasourceId 不能为空");
        return datasourceService.tables(datasourceId);
    }

    @Override
    public List<Map<String, Object>> columns(Long datasourceId, String table) {
        scenePermissionService.requireSuperAdmin();
        if (datasourceId == null) throw new IllegalArgumentException("datasourceId 不能为空");
        safeIdent(table, "表名");
        return datasourceService.columns(datasourceId, table);
    }

    // ==================== 测试 / 试跑 / 抽取 ====================

    @Override
    public Map<String, Object> test(Map<String, Object> req) {
        scenePermissionService.requireSuperAdmin();
        if (req == null) throw new IllegalArgumentException("请求参数不能为空");
        AiOntologyMappingDO stored = null;
        Long id = longVal(req.get("id"));
        if (id != null) stored = mappingMapper.selectById(id);
        Long dsId = longVal(req.get("datasourceId"));
        if (dsId == null && stored != null) dsId = stored.getDatasourceId();
        String table = firstNonEmpty(str(req.get("sourceTable")), stored == null ? "" : stored.getSourceTable());
        String codeField = firstNonEmpty(str(req.get("codeField")), stored == null ? "" : stored.getCodeField());
        if (dsId == null) throw new IllegalArgumentException("请选择数据源");
        if (table.isEmpty()) throw new IllegalArgumentException("请填写来源表");
        safeIdent(table, "来源表");
        try {
            List<String> columns = columnNames(dsId, table);
            if (!codeField.isEmpty()) codeField = matchColumn(codeField, columns);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("columns", columns);
            try (Connection c = datasourceService.connection(dsId)) {
                long total = countSql(c, "SELECT COUNT(*) FROM " + q(table));
                out.put("totalRows", total);
                if (!codeField.isEmpty()) {
                    long missing = countSql(c, "SELECT COUNT(*) FROM " + q(table) + " WHERE " + q(codeField)
                            + " IS NULL OR TRIM(CAST(" + q(codeField) + " AS CHAR)) = ''");
                    out.put("missingCode", missing);
                    out.put("missingCodeRate", total == 0 ? 0 : round1(missing * 100.0 / total));
                }
                List<Map<String, Object>> sample = new ArrayList<>();
                try (PreparedStatement ps = c.prepareStatement("SELECT * FROM " + q(table))) {
                    ps.setMaxRows(3);
                    try (ResultSet rs = ps.executeQuery()) {
                        List<String> cols = columnLabels(rs.getMetaData());
                        while (rs.next()) {
                            Map<String, Object> row = new LinkedHashMap<>();
                            for (int i = 0; i < cols.size(); i++) {
                                Object v = normalizeVal(rs.getObject(i + 1));
                                row.put(cols.get(i), v == null ? "" : String.valueOf(v));
                            }
                            sample.add(row);
                        }
                    }
                }
                out.put("sample", sample);
                out.put("ok", true);
                out.put("message", "连接成功，来源表共 " + total + " 行");
                return out;
            }
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalArgumentException("连接或读取来源表失败：" + rootMessage(ex));
        }
    }

    @Override
    public Map<String, Object> dryRun(Map<String, Object> req) {
        scenePermissionService.requireSuperAdmin();
        AiOntologyMappingDO m = requireMapping(req);
        return runExtraction(m, null, true);
    }

    @Override
    public Map<String, Object> extract(Map<String, Object> req) {
        scenePermissionService.requireSuperAdmin();
        AiOntologyMappingDO m = requireMapping(req);
        if (m.getEnabled() != null && m.getEnabled() == 0) {
            throw new IllegalArgumentException("映射已停用，请先启用后再抽取");
        }
        String mode = str(req.get("mode")).trim();
        if (mode.isEmpty()) mode = m.getSyncMode();
        return runExtraction(m, mode, false);
    }

    @Override
    public List<Map<String, Object>> logs(Long ontologyId, Long mappingId, Integer limit) {
        scenePermissionService.requireAccess(ontologyId);
        int n = limit == null ? 20 : Math.max(1, Math.min(limit, 100));
        return extractLogMapper.selectListByOntologyId(ontologyId, mappingId, n).stream().map(x -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", x.getId());
            row.put("ontologyId", x.getOntologyId());
            row.put("mappingId", x.getMappingId());
            row.put("datasourceId", x.getDatasourceId());
            row.put("mode", x.getMode());
            row.put("status", x.getStatus());
            row.put("totalRows", x.getTotalRows());
            row.put("inserted", x.getInserted());
            row.put("updated", x.getUpdated());
            row.put("skipped", x.getSkipped());
            row.put("failed", x.getFailed());
            row.put("durationMs", x.getDurationMs());
            row.put("message", x.getMessage());
            row.put("quality", parseJsonObject(x.getQuality()));
            row.put("createTime", x.getCreateTime() == null ? null : x.getCreateTime().format(DT));
            return row;
        }).collect(Collectors.toList());
    }

    @Override
    public Map<String, Object> init(Map<String, Object> req) {
        scenePermissionService.requireSuperAdmin();
        if (req == null) req = new HashMap<>();
        Long ontologyId = longVal(req.get("ontologyId"));
        if (ontologyId == null) throw new IllegalArgumentException("ontologyId 不能为空");
        List<Long> candidateDs = new ArrayList<>();
        Long onlyDs = longVal(req.get("datasourceId"));
        if (onlyDs != null) {
            candidateDs.add(onlyDs);
        } else {
            try {
                for (Map<String, Object> d : datasourceService.list()) {
                    Long did = longVal(d.get("id"));
                    if (did != null) candidateDs.add(did);
                }
            } catch (Exception ignore) { }
        }
        Set<Long> mappedTypeIds = mappingMapper.selectListByOntologyId(ontologyId).stream()
                .map(AiOntologyMappingDO::getObjectTypeId).collect(Collectors.toSet());
        Map<Long, String> dsNames = datasourceNames();
        int created = 0, skipped = 0, noTable = 0;
        List<Map<String, Object>> items = new ArrayList<>();
        for (AiOntologyObjectTypeDO type : objectTypeMapper.selectListByOntologyId(ontologyId)) {
            String table = type.getSourceTable() == null ? "" : type.getSourceTable().trim();
            if (table.isEmpty() || mappedTypeIds.contains(type.getId())) {
                skipped++;
                continue;
            }
            Long hitDs = null;
            List<String> cols = new ArrayList<>();
            for (Long dsId : candidateDs) {
                try {
                    cols = columnNames(dsId, table);
                    if (!cols.isEmpty()) {
                        hitDs = dsId;
                        break;
                    }
                } catch (Exception ignore) {
                    // 该数据源没有此表或无权限，继续尝试下一个数据源
                }
            }
            if (hitDs == null) {
                noTable++;
                continue;
            }
            String codeField = defaultCodeField(cols);
            String nameField = defaultNameField(cols, codeField);
            List<AiOntologyPropertyDO> props = propertyMapper.selectListByObjectTypeId(type.getId());
            Map<String, String> propToCol = autoPropertyMap(props, cols);
            JSONObject fieldMapping = new JSONObject();
            fieldMapping.set("code", codeField);
            fieldMapping.set("name", nameField);
            JSONObject propJson = new JSONObject();
            for (Map.Entry<String, String> e : propToCol.entrySet()) propJson.set(e.getKey(), e.getValue());
            fieldMapping.set("properties", propJson);
            JSONObject sourceConfig = new JSONObject();
            sourceConfig.set("datasourceId", hitDs);
            sourceConfig.set("datasourceName", dsNames.getOrDefault(hitDs, ""));
            sourceConfig.set("sourceTable", table);

            AiOntologyMappingDO m = new AiOntologyMappingDO();
            m.setOntologyId(ontologyId);
            m.setObjectTypeId(type.getId());
            m.setName(type.getName() + "数据映射");
            m.setSourceType("TABLE");
            m.setSourceConfig(sourceConfig.toString());
            m.setFieldMapping(fieldMapping.toString());
            m.setSyncMode("FULL");
            m.setDatasourceId(hitDs);
            m.setSourceTable(table);
            m.setCodeField(codeField);
            m.setNameField(nameField);
            m.setWatermarkField("");
            m.setWatermarkValue("");
            m.setRelationConfig(null);
            m.setEnabled(1);
            m.setLastStatus("");
            m.setLastMessage("");
            mappingMapper.insert(m);
            created++;
            items.add(mapOf("id", m.getId(), "objectTypeCode", type.getCode(), "sourceTable", table,
                    "datasourceId", hitDs, "datasourceName", dsNames.getOrDefault(hitDs, ""),
                    "codeField", codeField, "nameField", nameField, "mappedProperties", propToCol.size()));
        }
        return mapOf("created", created, "skipped", skipped, "noTable", noTable, "items", items);
    }

    // ==================== 抽取核心 ====================

    private Map<String, Object> runExtraction(AiOntologyMappingDO m, String modeParam, boolean dryRun) {
        long t0 = System.currentTimeMillis();
        String mode = dryRun ? "DRY_RUN" : ("INCREMENTAL".equalsIgnoreCase(modeParam) ? "INCREMENTAL" : "FULL");
        AiOntologyObjectTypeDO type = objectTypeMapper.selectById(m.getObjectTypeId());
        if (type == null) throw new IllegalArgumentException("映射对应的对象类型不存在：" + m.getObjectTypeId());
        List<AiOntologyPropertyDO> props = propertyMapper.selectListByObjectTypeId(m.getObjectTypeId());
        String table = m.getSourceTable();
        try {
            List<String> cols;
            safeIdent(table, "来源表");
            if (m.getDatasourceId() == null) throw new IllegalArgumentException("映射未配置数据源");
            safeIdent(m.getCodeField(), "编码字段");
            if (!m.getNameField().isEmpty()) safeIdent(m.getNameField(), "名称字段");
            if (!m.getWatermarkField().isEmpty()) safeIdent(m.getWatermarkField(), "水位字段");
            cols = columnNames(m.getDatasourceId(), table);
            Map<String, String> colByLower = new HashMap<>();
            for (String c : cols) colByLower.put(c.toLowerCase(Locale.ROOT), c);
            String codeCol = colByLower.get(m.getCodeField().toLowerCase(Locale.ROOT));
            if (codeCol == null) throw new IllegalArgumentException("编码字段不存在于来源表：" + m.getCodeField());
            String nameCol = m.getNameField().isEmpty() ? codeCol : colByLower.get(m.getNameField().toLowerCase(Locale.ROOT));
            if (nameCol == null) throw new IllegalArgumentException("名称字段不存在于来源表：" + m.getNameField());
            String wmCol = m.getWatermarkField().isEmpty() ? null : colByLower.get(m.getWatermarkField().toLowerCase(Locale.ROOT));

            // 字段映射：配置指定优先，否则按属性与列同名自动匹配
            Map<String, String> propToCol = new LinkedHashMap<>();
            JSONObject fieldMapping = parseJsonObject(m.getFieldMapping());
            if (fieldMapping != null && fieldMapping.get("properties") instanceof Map) {
                Map<?, ?> pm = (Map<?, ?>) fieldMapping.get("properties");
                for (Map.Entry<?, ?> e : pm.entrySet()) {
                    String actual = colByLower.get(String.valueOf(e.getValue()).toLowerCase(Locale.ROOT));
                    if (actual != null) propToCol.put(String.valueOf(e.getKey()), actual);
                }
            }
            if (propToCol.isEmpty()) propToCol = autoPropertyMap(props, cols);

            // 关系映射解析 + 目标索引懒加载
            List<JSONObject> relationDefs = new ArrayList<>();
            JSONArray relArr = parseJsonArray(m.getRelationConfig());
            for (Object o : relArr) {
                JSONObject r = parseJsonObject(o);
                if (r != null) relationDefs.add(r);
            }
            Map<String, Long> linkTypeIdByCode = new HashMap<>();
            for (AiOntologyLinkTypeDO lt : linkTypeMapper.selectListByOntologyId(m.getOntologyId())) {
                linkTypeIdByCode.put(lt.getCode(), lt.getId());
            }
            List<Map<String, Object>> relationStats = new ArrayList<>();
            for (JSONObject r : relationDefs) {
                String linkCode = str(r.get("linkCode"));
                relationStats.add(mapOf("linkCode", linkCode, "column", str(r.get("column")),
                        "targetProperty", str(r.get("targetProperty")),
                        "targetTypeCode", str(r.get("targetTypeCode")),
                        "matched", 0, "unresolved", 0, "created", 0, "wouldCreate", 0));
            }
            Map<String, Map<String, Long>> targetIndexCache = new HashMap<>();
            Map<String, Long> linkTypeIdCache = linkTypeIdByCode;

            // 已有实例（按编码幂等）与已有关系
            List<AiOntologyObjectDO> existingList = objectMapper.selectList(new LambdaQueryWrapperX<AiOntologyObjectDO>()
                    .eq(AiOntologyObjectDO::getOntologyId, m.getOntologyId())
                    .eq(AiOntologyObjectDO::getObjectTypeId, m.getObjectTypeId()));
            Map<String, AiOntologyObjectDO> existingByCode = new LinkedHashMap<>();
            Map<String, AiOntologyObjectDO> legacyByProp = new LinkedHashMap<>();
            for (AiOntologyObjectDO o : existingList) {
                if (o.getCode() != null && !o.getCode().trim().isEmpty()) {
                    existingByCode.putIfAbsent(o.getCode().trim(), o);
                } else if (o.getProperties() != null) {
                    // 兼容历史种子 / AI 抽取实例：code 为空时按属性中的编码值（如 ID / BILLCODE）兜底匹配，避免重复建实例
                    Object pv = o.getProperties().get(m.getCodeField());
                    String pk = pv == null ? "" : keyOf(pv);
                    if (!pk.isEmpty()) legacyByProp.putIfAbsent(pk, o);
                }
            }
            Set<String> linkKeys = new HashSet<>();
            for (AiOntologyLinkDO l : linkMapper.selectListByOntologyId(m.getOntologyId())) {
                linkKeys.add(l.getLinkTypeId() + "|" + l.getSourceObjectId() + "|" + l.getTargetObjectId());
            }

            int totalRows = 0, inserted = 0, updated = 0, skipped = 0, failed = 0, missingName = 0, missingCode = 0;
            Map<String, Integer> codeCounts = new HashMap<>();
            Map<String, Integer> nullCounts = new LinkedHashMap<>();
            for (String prop : propToCol.keySet()) nullCounts.put(prop, 0);
            Object maxWm = null;
            List<Map<String, Object>> sample = new ArrayList<>();
            String firstError = "";
            boolean incremental = "INCREMENTAL".equals(mode) && wmCol != null
                    && m.getWatermarkValue() != null && !m.getWatermarkValue().trim().isEmpty();

            RowStream sourceStream = null;
            try {
                sourceStream = openTableRowStream(m.getDatasourceId(), table, wmCol, m.getWatermarkValue(), incremental, dryRun);
                Map<String, Object> row;
                while ((row = sourceStream.next()) != null) {
                    totalRows++;
                    try {
                            Object codeObj = row.get(codeCol);
                            String code = codeObj == null ? "" : String.valueOf(codeObj).trim();
                            if (code.isEmpty()) {
                                skipped++;
                                missingCode++;
                                continue;
                            }
                            Object nameObj = row.get(nameCol);
                            String name = nameObj == null ? "" : String.valueOf(nameObj).trim();
                            if (name.isEmpty()) {
                                missingName++;
                                name = code;
                            }
                            codeCounts.merge(code, 1, Integer::sum);
                            if (wmCol != null) {
                                Object wv = row.get(wmCol);
                                if (wv != null && (maxWm == null || compareVal(wv, maxWm) > 0)) maxWm = wv;
                            }
                            Map<String, Object> mappedProps = new LinkedHashMap<>();
                            for (Map.Entry<String, String> e : propToCol.entrySet()) {
                                Object v = row.get(e.getValue());
                                if (v == null || (v instanceof String && ((String) v).trim().isEmpty())) {
                                    nullCounts.merge(e.getKey(), 1, Integer::sum);
                                    if (v instanceof String && !((String) v).isEmpty()) mappedProps.put(e.getKey(), v);
                                } else {
                                    mappedProps.put(e.getKey(), v);
                                }
                            }
                            // 编码字段若对应同名属性则同步写入
                            for (AiOntologyPropertyDO p : props) {
                                if (p.getCode() != null && p.getCode().equalsIgnoreCase(m.getCodeField())
                                        && !mappedProps.containsKey(p.getCode())) {
                                    mappedProps.put(p.getCode(), code);
                                }
                            }
                            if (sample.size() < 3) {
                                sample.add(mapOf("code", code, "name", name, "properties", mappedProps));
                            }
                            AiOntologyObjectDO exist = existingByCode.get(code);
                            if (exist == null) {
                                exist = legacyByProp.remove(code);
                                if (exist != null) existingByCode.put(code, exist);
                            }
                            Long sourceObjectId;
                            if (dryRun) {
                                if (exist == null) {
                                    inserted++;
                                    AiOntologyObjectDO ghost = new AiOntologyObjectDO();
                                    ghost.setId(-1L);
                                    ghost.setCode(code);
                                    ghost.setName(name);
                                    existingByCode.put(code, ghost);
                                } else {
                                    updated++;
                                }
                                sourceObjectId = exist == null ? -1L : exist.getId();
                            } else if (exist == null) {
                                AiOntologyObjectDO o = new AiOntologyObjectDO();
                                o.setOntologyId(m.getOntologyId());
                                o.setObjectTypeId(m.getObjectTypeId());
                                o.setCode(code);
                                o.setName(name);
                                Map<String, Object> allProps = new LinkedHashMap<>(mappedProps);
                                allProps.put("code", code);
                                allProps.putIfAbsent("name", name);
                                o.setProperties(allProps);
                                o.setSource("SYSTEM");
                                o.setStatus(0);
                                objectMapper.insert(o);
                                existingByCode.put(code, o);
                                inserted++;
                                sourceObjectId = o.getId();
                            } else {
                                Map<String, Object> merged = new LinkedHashMap<>();
                                if (exist.getProperties() != null) merged.putAll(exist.getProperties());
                                merged.putAll(mappedProps);
                                merged.put("code", code);
                                merged.put("name", name);
                                AiOntologyObjectDO upd = new AiOntologyObjectDO();
                                upd.setId(exist.getId());
                                upd.setCode(code);
                                upd.setName(name);
                                upd.setProperties(merged);
                                objectMapper.updateById(upd);
                                exist.setCode(code);
                                exist.setProperties(merged);
                                exist.setName(name);
                                updated++;
                                sourceObjectId = exist.getId();
                            }

                            // 关系三元组
                            for (int ri = 0; ri < relationDefs.size(); ri++) {
                                JSONObject rd = relationDefs.get(ri);
                                Map<String, Object> stat = relationStats.get(ri);
                                String linkCode = str(rd.get("linkCode"));
                                String relCol = colByLower.get(str(rd.get("column")).toLowerCase(Locale.ROOT));
                                if (relCol == null) continue;
                                Object fkVal = row.get(relCol);
                                String fk = fkVal == null ? "" : keyOf(fkVal);
                                if (fk.isEmpty()) continue;
                                String targetProp = str(rd.get("targetProperty"));
                                String targetTypeCode = str(rd.get("targetTypeCode"));
                                String cacheKey = targetTypeCode + "|" + targetProp;
                                Map<String, Long> index = targetIndexCache.get(cacheKey);
                                if (index == null) {
                                    index = buildTargetIndex(m.getOntologyId(), targetTypeCode, targetProp);
                                    targetIndexCache.put(cacheKey, index);
                                }
                                Long targetId = index.get(fk);
                                if (targetId == null) {
                                    incStat(stat, "unresolved");
                                    continue;
                                }
                                incStat(stat, "matched");
                                Long linkTypeId = linkTypeIdCache.get(linkCode);
                                if (linkTypeId == null || sourceObjectId == null || sourceObjectId < 0) {
                                    // 试跑时新建对象尚无主键，只统计预计关系数
                                    if (linkTypeId != null) incStat(stat, dryRun ? "wouldCreate" : "created");
                                    continue;
                                }
                                String lk = linkTypeId + "|" + sourceObjectId + "|" + targetId;
                                if (linkKeys.contains(lk)) continue;
                                if (dryRun) {
                                    incStat(stat, "wouldCreate");
                                } else {
                                    AiOntologyLinkDO link = new AiOntologyLinkDO();
                                    link.setOntologyId(m.getOntologyId());
                                    link.setLinkTypeId(linkTypeId);
                                    link.setSourceObjectId(sourceObjectId);
                                    link.setTargetObjectId(targetId);
                                    linkMapper.insert(link);
                                    linkKeys.add(lk);
                                    incStat(stat, "created");
                                }
                            }
                    } catch (Exception rowEx) {
                        failed++;
                        if (firstError.isEmpty()) firstError = rootMessage(rowEx);
                    }
                }
            } finally {
                if (sourceStream != null) {
                    try { sourceStream.close(); } catch (Exception ignore) { }
                }
            }

            // 质量报告
            int dupCodes = 0, dupRows = 0;
            for (Integer n : codeCounts.values()) {
                if (n != null && n > 1) {
                    dupCodes++;
                    dupRows += n - 1;
                }
            }
            double coverage = props.isEmpty() ? 0 : round1(propToCol.size() * 100.0 / props.size());
            List<Map<String, Object>> nullStats = new ArrayList<>();
            for (Map.Entry<String, String> e : propToCol.entrySet()) {
                int nc = nullCounts.getOrDefault(e.getKey(), 0);
                nullStats.add(mapOf("property", e.getKey(), "column", e.getValue(), "nullCount", nc,
                        "nullRate", totalRows == 0 ? 0 : round1(nc * 100.0 / totalRows)));
            }
            Map<String, Object> quality = new LinkedHashMap<>();
            quality.put("dryRun", dryRun);
            quality.put("sampled", dryRun);
            quality.put("mappedProperties", propToCol.size());
            quality.put("totalProperties", props.size());
            quality.put("propertyCoverage", coverage);
            quality.put("missingCode", missingCode);
            quality.put("missingName", missingName);
            quality.put("duplicateCodes", dupCodes);
            quality.put("duplicateCodeRows", dupRows);
            quality.put("nullStats", nullStats);
            quality.put("relations", relationStats);
            quality.put("sample", sample);
            if (!firstError.isEmpty()) quality.put("firstError", firstError);
            if (maxWm != null) quality.put("maxWatermark", String.valueOf(maxWm));

            long duration = System.currentTimeMillis() - t0;
            String status = failed > 0 ? "PARTIAL" : "SUCCESS";
            String message = (dryRun ? "试跑完成" : "抽取完成") + "：读取 " + totalRows + " 行，"
                    + (dryRun ? "预计" : "") + "新增 " + inserted + "、更新 " + updated
                    + "、跳过 " + skipped + "、失败 " + failed
                    + "，字段覆盖率 " + coverage + "%"
                    + (maxWm != null ? "，水位推进至 " + maxWm : "");
            boolean dry = dryRun;
            Map<String, Object> out = mapOf("mappingId", m.getId(), "mode", mode, "status", status,
                    "dryRun", dry, "totalRows", totalRows, "inserted", inserted, "updated", updated,
                    "skipped", skipped, "failed", failed, "durationMs", duration, "message", message,
                    "quality", quality);
            if (dry) {
                out.put("wouldInsert", inserted);
                out.put("wouldUpdate", updated);
            }
            try {
                AiOntologyExtractLogDO lg = new AiOntologyExtractLogDO();
                lg.setOntologyId(m.getOntologyId());
                lg.setMappingId(m.getId());
                lg.setDatasourceId(m.getDatasourceId());
                lg.setMode(mode);
                lg.setStatus(status);
                lg.setTotalRows(totalRows);
                lg.setInserted(inserted);
                lg.setUpdated(updated);
                lg.setSkipped(skipped);
                lg.setFailed(failed);
                lg.setDurationMs(duration);
                lg.setQuality(JSONUtil.toJsonStr(quality));
                lg.setMessage(limit(message, 990));
                extractLogMapper.insert(lg);
                out.put("logId", lg.getId());

                AiOntologyMappingDO upd = new AiOntologyMappingDO();
                upd.setId(m.getId());
                upd.setLastStatus(mode);
                upd.setLastMessage(limit(message, 990));
                if (!dryRun) {
                    upd.setLastSyncTime(LocalDateTime.now());
                    if (wmCol != null && maxWm != null) upd.setWatermarkValue(limit(String.valueOf(maxWm), 60));
                }
                mappingMapper.updateById(upd);
            } catch (Exception logEx) {
                log.warn("[ontology-mapping] 写入抽取日志失败 mappingId={} msg={}", m.getId(), logEx.getMessage());
            }
            return out;
        } catch (IllegalArgumentException ex) {
            writeFailure(m, mode, t0, ex.getMessage());
            throw ex;
        } catch (Exception ex) {
            String msg = rootMessage(ex);
            writeFailure(m, mode, t0, msg);
            throw new IllegalArgumentException("数据抽取失败：" + msg);
        }
    }

    private void writeFailure(AiOntologyMappingDO m, String mode, long t0, String error) {
        try {
            String message = "执行失败：" + (error == null ? "" : error);
            AiOntologyExtractLogDO lg = new AiOntologyExtractLogDO();
            lg.setOntologyId(m.getOntologyId());
            lg.setMappingId(m.getId());
            lg.setDatasourceId(m.getDatasourceId());
            lg.setMode(mode);
            lg.setStatus("FAILED");
            lg.setTotalRows(0);
            lg.setInserted(0);
            lg.setUpdated(0);
            lg.setSkipped(0);
            lg.setFailed(0);
            lg.setDurationMs(System.currentTimeMillis() - t0);
            lg.setQuality("{\"error\":\"" + (error == null ? "" : error.replace("\"", "'")) + "\"}");
            lg.setMessage(limit(message, 990));
            extractLogMapper.insert(lg);
            AiOntologyMappingDO upd = new AiOntologyMappingDO();
            upd.setId(m.getId());
            upd.setLastStatus("FAILED");
            upd.setLastMessage(limit(message, 990));
            mappingMapper.updateById(upd);
        } catch (Exception ignore) { }
    }

    private Map<String, Long> buildTargetIndex(Long ontologyId, String targetTypeCode, String targetProperty) {
        Map<String, Long> index = new HashMap<>();
        LambdaQueryWrapperX<AiOntologyObjectDO> q = new LambdaQueryWrapperX<AiOntologyObjectDO>()
                .eq(AiOntologyObjectDO::getOntologyId, ontologyId);
        if (targetTypeCode != null && !targetTypeCode.isEmpty()) {
            Long typeId = objectTypeMapper.selectListByOntologyId(ontologyId).stream()
                    .filter(t -> targetTypeCode.equals(t.getCode())).map(AiOntologyObjectTypeDO::getId)
                    .findFirst().orElse(null);
            if (typeId == null) return index;
            q.eq(AiOntologyObjectDO::getObjectTypeId, typeId);
        }
        for (AiOntologyObjectDO o : objectMapper.selectList(q)) {
            Object val;
            if ("code".equalsIgnoreCase(targetProperty)) {
                val = o.getCode();
            } else {
                Map<String, Object> props = o.getProperties();
                val = null;
                if (props != null) {
                    val = props.get(targetProperty);
                    if (val == null) {
                        for (Map.Entry<String, Object> e : props.entrySet()) {
                            if (e.getKey() != null && e.getKey().equalsIgnoreCase(targetProperty)) {
                                val = e.getValue();
                                break;
                            }
                        }
                    }
                }
            }
            if (val == null) continue;
            String key = keyOf(val);
            if (!key.isEmpty()) index.putIfAbsent(key, o.getId());
        }
        return index;
    }

    private RowStream openTableRowStream(Long datasourceId, String table, String wmCol, String watermarkValue,
                                         boolean incremental, boolean dryRun) throws Exception {
        StringBuilder sql = new StringBuilder("SELECT * FROM ").append(q(table));
        if (incremental && wmCol != null) {
            sql.append(" WHERE ").append(q(wmCol)).append(" > ? ORDER BY ").append(q(wmCol)).append(" ASC");
        }
        final Connection c = datasourceService.connection(datasourceId);
        final PreparedStatement ps;
        final ResultSet rs;
        try {
            ps = c.prepareStatement(sql.toString());
            if (incremental && wmCol != null) ps.setString(1, watermarkValue == null ? "" : watermarkValue.trim());
            if (dryRun) ps.setMaxRows(200);
            rs = ps.executeQuery();
        } catch (Exception ex) {
            try { c.close(); } catch (Exception ignore) { }
            throw ex;
        }
        final List<String> labels = columnLabels(rs.getMetaData());
        return new RowStream() {
            @Override
            public List<String> columns() {
                return labels;
            }

            @Override
            public Map<String, Object> next() throws Exception {
                if (!rs.next()) return null;
                Map<String, Object> row = new LinkedHashMap<>();
                for (int i = 0; i < labels.size(); i++) row.put(labels.get(i), normalizeVal(rs.getObject(i + 1)));
                return row;
            }

            @Override
            public void close() {
                try { rs.close(); } catch (Exception ignore) { }
                try { ps.close(); } catch (Exception ignore) { }
                try { c.close(); } catch (Exception ignore) { }
            }
        };
    }

    /** 统一来源行流 */
    private interface RowStream extends AutoCloseable {
        List<String> columns();
        Map<String, Object> next() throws Exception;
        @Override
        default void close() throws Exception { }
    }

    // ==================== 内部工具 ====================

    private AiOntologyMappingDO requireMapping(Map<String, Object> req) {
        Long id = req == null ? null : longVal(req.get("id"));
        if (id == null) throw new IllegalArgumentException("映射 id 不能为空");
        AiOntologyMappingDO m = mappingMapper.selectById(id);
        if (m == null) throw new IllegalArgumentException("映射配置不存在：" + id);
        return m;
    }

    private Map<String, Object> baseMap(AiOntologyMappingDO m, Map<Long, String> typeNames, Map<Long, String> dsNames) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", m.getId());
        row.put("ontologyId", m.getOntologyId());
        row.put("objectTypeId", m.getObjectTypeId());
        row.put("objectTypeName", typeNames.getOrDefault(m.getObjectTypeId(), ""));
        row.put("name", m.getName());
        row.put("sourceType", "TABLE");
        row.put("sourceLabel", "数据表");
        row.put("syncMode", m.getSyncMode());
        row.put("datasourceId", m.getDatasourceId());
        row.put("datasourceName", dsNames.getOrDefault(m.getDatasourceId(), ""));
        row.put("sourceTable", m.getSourceTable());
        row.put("codeField", m.getCodeField());
        row.put("nameField", m.getNameField());
        row.put("watermarkField", m.getWatermarkField());
        row.put("watermarkValue", m.getWatermarkValue());
        row.put("enabled", m.getEnabled());
        row.put("lastSyncTime", m.getLastSyncTime() == null ? null : m.getLastSyncTime().format(DT));
        row.put("lastStatus", m.getLastStatus());
        row.put("lastMessage", m.getLastMessage());
        row.put("createTime", m.getCreateTime() == null ? null : m.getCreateTime().format(DT));
        return row;
    }

    private Map<Long, String> typeNames(Long ontologyId) {
        Map<Long, String> map = new HashMap<>();
        for (AiOntologyObjectTypeDO t : objectTypeMapper.selectListByOntologyId(ontologyId)) {
            map.put(t.getId(), t.getName() + "（" + t.getCode() + "）");
        }
        return map;
    }

    private Map<Long, String> datasourceNames() {
        Map<Long, String> map = new HashMap<>();
        try {
            for (Map<String, Object> d : datasourceService.list()) {
                Long id = longVal(d.get("id"));
                if (id != null) map.put(id, str(d.get("name")));
            }
        } catch (Exception ignore) { }
        return map;
    }

    private List<String> columnNames(Long datasourceId, String table) {
        List<String> names = new ArrayList<>();
        for (Map<String, Object> c : datasourceService.columns(datasourceId, table)) {
            String name = str(c.get("name"));
            if (!name.isEmpty()) names.add(name);
        }
        return names;
    }

    private static Map<String, String> autoPropertyMap(List<AiOntologyPropertyDO> props, List<String> cols) {
        Map<String, String> map = new LinkedHashMap<>();
        Map<String, String> lower = new HashMap<>();
        for (String c : cols) lower.put(c.toLowerCase(Locale.ROOT), c);
        for (AiOntologyPropertyDO p : props) {
            if (p.getCode() == null) continue;
            String actual = lower.get(p.getCode().toLowerCase(Locale.ROOT));
            if (actual != null) map.put(p.getCode(), actual);
        }
        return map;
    }

    private static String matchColumn(String raw, List<String> columns) {
        if (raw == null || raw.trim().isEmpty()) return "";
        for (String c : columns) {
            if (c.equalsIgnoreCase(raw.trim())) return c;
        }
        return "";
    }

    private static String defaultCodeField(List<String> columns) {
        for (String pref : Arrays.asList("BILLCODE", "CODE", "ID")) {
            String hit = matchColumn(pref, columns);
            if (!hit.isEmpty()) return hit;
        }
        return columns.isEmpty() ? "" : columns.get(0);
    }

    private static String defaultNameField(List<String> columns, String codeField) {
        List<String> keys = Arrays.asList("NAME", "BILLCODE", "SUMMARY", "BILLTYPE", "MC", "TITLE", "CODE");
        for (String key : keys) {
            for (String c : columns) {
                if (c.equalsIgnoreCase(codeField)) continue;
                if (c.toUpperCase(Locale.ROOT).contains(key)) return c;
            }
        }
        for (String c : columns) {
            if (!c.equalsIgnoreCase(codeField) && !"ID".equalsIgnoreCase(c)) return c;
        }
        return codeField;
    }

    private static String q(String ident) {
        return "`" + ident + "`";
    }

    private static void safeIdent(String v, String label) {
        if (v == null || !SAFE_IDENT.matcher(v).matches()) {
            throw new IllegalArgumentException(label + "不合法：" + v);
        }
    }

    private static Object normalizeVal(Object v) {
        if (v == null) return null;
        try {
            if (v instanceof Timestamp) return ((Timestamp) v).toLocalDateTime().format(DT);
            if (v instanceof LocalDateTime) return ((LocalDateTime) v).format(DT);
            if (v instanceof java.sql.Date) return ((java.sql.Date) v).toLocalDate().toString();
            if (v instanceof java.sql.Time) return v.toString();
            if (v instanceof java.util.Date) return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format((java.util.Date) v);
            if (v instanceof byte[]) return null;
            if (v instanceof java.sql.Blob || v instanceof java.sql.Clob) return null;
            if (v instanceof Boolean) return v;
            if (v instanceof BigDecimal) {
                BigDecimal bd = (BigDecimal) v;
                return bd.stripTrailingZeros().scale() <= 0 ? (Object) bd.longValue() : (Object) bd.doubleValue();
            }
            if (v instanceof Number) {
                if (v instanceof Integer || v instanceof Long || v instanceof Short || v instanceof Byte) {
                    return ((Number) v).longValue();
                }
                double d = ((Number) v).doubleValue();
                if (d == Math.rint(d) && Math.abs(d) < 1e15) return (long) d;
                return d;
            }
            return String.valueOf(v);
        } catch (Exception ex) {
            return String.valueOf(v);
        }
    }

    private static String keyOf(Object v) {
        if (v == null) return "";
        if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            if (d == Math.rint(d) && Math.abs(d) < 1e15) return String.valueOf((long) d);
            return String.valueOf(d);
        }
        return String.valueOf(v).trim();
    }

    private static int compareVal(Object a, Object b) {
        if (a == null && b == null) return 0;
        if (a == null) return -1;
        if (b == null) return 1;
        Double da = asDouble(a), db = asDouble(b);
        if (da != null && db != null) return Double.compare(da, db);
        return String.valueOf(a).compareTo(String.valueOf(b));
    }

    private static Double asDouble(Object v) {
        try {
            return Double.valueOf(String.valueOf(v).trim());
        } catch (Exception ex) {
            return null;
        }
    }

    private static long countSql(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getLong(1) : 0L;
        }
    }

    private static List<String> columnLabels(ResultSetMetaData md) throws SQLException {
        List<String> cols = new ArrayList<>();
        for (int i = 1; i <= md.getColumnCount(); i++) cols.add(md.getColumnLabel(i));
        return cols;
    }

    private static JSONObject parseJsonObject(Object raw) {
        if (raw == null) return null;
        try {
            if (raw instanceof JSONObject) return (JSONObject) raw;
            if (raw instanceof Map) return new JSONObject(raw);
            String s = String.valueOf(raw).trim();
            if (s.isEmpty() || !s.startsWith("{")) return null;
            return JSONUtil.parseObj(s);
        } catch (Exception ex) {
            return null;
        }
    }

    private static JSONArray parseJsonArray(Object raw) {
        JSONArray out = new JSONArray();
        if (raw == null) return out;
        try {
            if (raw instanceof JSONArray) return (JSONArray) raw;
            if (raw instanceof Collection) {
                for (Object o : (Collection<?>) raw) out.add(o);
                return out;
            }
            String s = String.valueOf(raw).trim();
            if (s.isEmpty()) return out;
            if (s.startsWith("[")) return JSONUtil.parseArray(s);
        } catch (Exception ignore) { }
        return out;
    }

    private static void incStat(Map<String, Object> stat, String key) {
        Object v = stat.get(key);
        long n = v instanceof Number ? ((Number) v).longValue() : 0L;
        stat.put(key, n + 1);
    }

    private static boolean isTrue(Object v) {
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return ((Number) v).intValue() != 0;
        String s = String.valueOf(v).trim();
        return "1".equals(s) || "true".equalsIgnoreCase(s) || "是".equals(s);
    }

    private static String firstNonEmpty(String a, String b) {
        return a != null && !a.trim().isEmpty() ? a.trim() : (b == null ? "" : b.trim());
    }

    private static String limit(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static String rootMessage(Throwable e) {
        Throwable cur = e;
        while (cur.getCause() != null && cur.getCause() != cur) cur = cur.getCause();
        return cur.getMessage() == null ? cur.toString() : cur.getMessage();
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private static Long longVal(Object v) {
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) return null;
        try {
            return Long.valueOf(s);
        } catch (Exception ex) {
            return null;
        }
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    private static Map<String, Object> mapOf(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }
}
