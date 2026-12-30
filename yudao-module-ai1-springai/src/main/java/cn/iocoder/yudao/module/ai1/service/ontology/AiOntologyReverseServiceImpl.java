package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyColumnRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyDraftApplyReqVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyDraftLinkTypeVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyDraftObjectTypeVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyDraftPropertyVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyDraftRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyLinkTypeRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyObjectTypeRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyReverseReqVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyTableRespVO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.model.AiModelDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyLinkTypeDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyObjectTypeDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyPropertyDO;
import cn.iocoder.yudao.module.ai1.enums.model.AiModelTypeEnum;
import cn.iocoder.yudao.module.ai1.enums.model.AiPlatformEnum;
import cn.iocoder.yudao.module.ai1.enums.ontology.AiOntologyDataTypeEnum;
import cn.iocoder.yudao.module.ai1.service.model.AiModelService;
import cn.iocoder.yudao.module.ai1.util.AiChatUtils;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import javax.annotation.Resource;
import javax.sql.DataSource;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.ai1.enums.ErrorCodeConstants.*;

/**
 * AI 辅助建模（由数据库表反向生成本体）Service 实现
 *
 * 两段式：先用确定性的命名 / 类型 / 外键规则搭出草案骨架，再交给对话模型做语义增强（中文命名、描述、关系命名）。
 * AI 不可用或返回异常时直接返回规则草案，不阻断建模流程。
 *
 * @author yudao
 */
@Slf4j
@Service
@Validated
public class AiOntologyReverseServiceImpl implements AiOntologyReverseService {

    /**
     * 框架 / 中间件 / 报表引擎的表前缀，默认不作为业务表提供
     */
    private static final Set<String> NON_BUSINESS_PREFIXES = Set.of(
            "qrtz_", "act_", "flw_", "jimu_", "onl_drag_", "chat2bi_", "undo_log", "databasechangelog", "flyway_");

    /**
     * 审计与租户字段，默认不生成属性
     */
    private static final Set<String> SYSTEM_FIELDS = Set.of(
            "creator", "create_time", "updater", "update_time", "deleted", "tenant_id");

    /**
     * 本体主题色，按序号轮转
     */
    private static final String[] PALETTE = {
            "#409eff", "#67c23a", "#e6a23c", "#f56c6c",
            "#7c4dff", "#00b8d9", "#ff7d00", "#909399"};

    /**
     * 对象类型图标，按序号轮转；AI 建议的图标需在此白名单内
     */
    private static final String[] ICONS = {
            "ep:user", "ep:document", "ep:box", "ep:office-building",
            "ep:money", "ep:files", "ep:tickets", "ep:calendar"};

    private static final Set<String> ICON_SET = Set.of(ICONS);

    /**
     * 一次最多交给 AI 的表数量，超出部分只走规则
     */
    private static final int AI_TABLE_LIMIT = 12;

    private static final String SYSTEM_PROMPT = """
            你是企业知识建模专家，熟悉数据库表结构与业务本体的映射。你的任务是把关系型表结构翻译成业务人员能看懂的本体模型。

            规则：
            1. 每张表对应一个对象类型。name 用简洁的业务中文名词（2 到 6 个字，不要带"表"字，不要用下划线或英文）；
               description 用一句话说明这个对象在业务上代表什么。
            2. 每个字段对应一个属性。name 用简洁中文（2 到 8 个字），description 说明业务含义；
               字段编码 code 必须原样保留，不允许改动。
            3. primaryPropertyCode 从该对象的属性里挑一个最适合当"标题"的字段编码，优先选名称、编号、标题类字段。
            4. 表之间的关系用 linkTypes 表达。name 用动宾短语，例如"所属客户""包含明细""由...创建"；
               cardinality 只能是 1:1、1:N、N:1、N:N 四个值之一，按业务实际选择。
               sourceTable 是关系起点（通常是多方），targetTable 是关系终点（通常是一方）。
            5. icon 只能从这个列表里选：ep:user、ep:document、ep:box、ep:office-building、ep:money、ep:files、ep:tickets、ep:calendar。
            6. 不要臆造输入里没有的表；不要输出解释文字、不要输出 markdown 代码块，只输出一个 JSON 对象。

            输出 JSON 结构：
            {"objectTypes":[{"tableName":"表名","name":"对象名","description":"说明","icon":"ep:user",
              "primaryPropertyCode":"字段编码","properties":[{"code":"字段编码","name":"属性中文名","description":"说明"}]}],
             "linkTypes":[{"code":"关系编码","name":"关系名","sourceTable":"表名","targetTable":"表名",
              "cardinality":"N:1","description":"说明"}]}
            """;

    @Resource
    private DataSource dataSource;

    @Resource
    private AiOntologyService ontologyService;

    @Resource
    private AiOntologySchemaService schemaService;

    @Resource
    private AiModelService modelService;

    @Resource
    private AiOntologyDatasourceService datasourceService;

    private JdbcTemplate jdbcTemplate;

    /**
     * 元数据读取上下文：dsId 为空表示系统主库（information_schema 路径），
     * 否则表示「数据管理」里登记的外部 JDBC 数据源（DatabaseMetaData 路径），
     * meta 在同一次请求内缓存，避免重复建连。
     */
    private static class Meta {
        private final Long dsId;
        private Map<String, Object> meta;

        private Meta(Long dsId) {
            this.dsId = dsId == null || dsId <= 0 ? null : dsId;
        }

        private boolean external() {
            return dsId != null;
        }

        @SuppressWarnings("unchecked")
        private List<Map<String, Object>> tables() {
            return meta == null ? Collections.emptyList()
                    : (List<Map<String, Object>>) meta.getOrDefault("tables", Collections.emptyList());
        }

        @SuppressWarnings("unchecked")
        private Map<String, Object> columns() {
            return meta == null ? Collections.emptyMap()
                    : (Map<String, Object>) meta.getOrDefault("columns", Collections.emptyMap());
        }
    }

    private Meta loadMeta(Long dsId, List<String> tableNames) {
        Meta meta = new Meta(dsId);
        if (meta.external()) meta.meta = datasourceService.metadata(meta.dsId, tableNames);
        return meta;
    }

    // ==================== 表与字段元数据 ====================

    @Override
    public List<AiOntologyTableRespVO> getTableList(Long datasourceId, String keyword, Boolean includeSystem) {
        if (datasourceId != null && datasourceId > 0) {
            return externalTableList(loadMeta(datasourceId, Collections.emptyList()), keyword, includeSystem);
        }
        String schema = currentSchema();
        boolean showAll = Boolean.TRUE.equals(includeSystem);

        // 1. 表基本信息
        StringBuilder sql = new StringBuilder("SELECT TABLE_NAME, TABLE_COMMENT, TABLE_ROWS "
                + "FROM information_schema.TABLES WHERE TABLE_SCHEMA = ? AND TABLE_TYPE = 'BASE TABLE'");
        List<Object> args = new ArrayList<>();
        args.add(schema);
        if (StrUtil.isNotBlank(keyword)) {
            sql.append(" AND (TABLE_NAME LIKE ? OR TABLE_COMMENT LIKE ?)");
            args.add("%" + keyword.trim() + "%");
            args.add("%" + keyword.trim() + "%");
        }
        sql.append(" ORDER BY TABLE_NAME");

        // 2. 字段数、主键、外键数：一次批量取回，避免逐表查询
        Map<String, Integer> columnCountMap = new HashMap<>();
        Map<String, List<String>> pkMap = new HashMap<>();
        queryForList("SELECT TABLE_NAME, COUNT(*) AS c FROM information_schema.COLUMNS "
                + "WHERE TABLE_SCHEMA = ? GROUP BY TABLE_NAME", List.of(schema))
                .forEach(row -> columnCountMap.put(str(row.get("TABLE_NAME")), intVal(row.get("c"))));
        queryForList("SELECT TABLE_NAME, GROUP_CONCAT(COLUMN_NAME) AS pks FROM information_schema.COLUMNS "
                + "WHERE TABLE_SCHEMA = ? AND COLUMN_KEY = 'PRI' GROUP BY TABLE_NAME", List.of(schema))
                .forEach(row -> pkMap.put(str(row.get("TABLE_NAME")), splitCsv(str(row.get("pks")))));
        Map<String, Integer> fkCountMap = new HashMap<>();
        queryForList("SELECT TABLE_NAME, COUNT(*) AS c FROM information_schema.KEY_COLUMN_USAGE "
                + "WHERE TABLE_SCHEMA = ? AND REFERENCED_TABLE_NAME IS NOT NULL GROUP BY TABLE_NAME", List.of(schema))
                .forEach(row -> fkCountMap.put(str(row.get("TABLE_NAME")), intVal(row.get("c"))));

        List<AiOntologyTableRespVO> result = new ArrayList<>();
        for (Map<String, Object> row : queryForList(sql.toString(), args)) {
            String tableName = str(row.get("TABLE_NAME"));
            String skipReason = resolveSkipReason(tableName);
            if (skipReason != null && !showAll) continue;
            result.add(toTableVO(tableName, StrUtil.nullToEmpty(str(row.get("TABLE_COMMENT"))),
                    longVal(row.get("TABLE_ROWS")), columnCountMap.getOrDefault(tableName, 0),
                    pkMap.getOrDefault(tableName, Collections.emptyList()),
                    fkCountMap.getOrDefault(tableName, 0), skipReason));
        }
        return result;
    }

    /**
     * 外部数据源的表清单：来自 JDBC DatabaseMetaData，与主库口径保持一致
     */
    private List<AiOntologyTableRespVO> externalTableList(Meta meta, String keyword, Boolean includeSystem) {
        boolean showAll = Boolean.TRUE.equals(includeSystem);
        String kw = StrUtil.isBlank(keyword) ? "" : keyword.trim().toLowerCase();
        List<AiOntologyTableRespVO> result = new ArrayList<>();
        for (Map<String, Object> t : meta.tables()) {
            String tableName = str(t.get("name"));
            String comment = StrUtil.nullToEmpty(str(t.get("remark")));
            if (!kw.isEmpty() && !tableName.toLowerCase().contains(kw) && !comment.toLowerCase().contains(kw)) {
                continue;
            }
            String skipReason = resolveSkipReason(tableName);
            if (skipReason != null && !showAll) continue;
            result.add(toTableVO(tableName, comment, 0L, intVal(t.get("columnCount")),
                    t.get("primaryKeys") instanceof List ? (List<?>) t.get("primaryKeys") : Collections.emptyList(),
                    intVal(t.get("foreignKeyCount")), skipReason));
        }
        result.sort(Comparator.comparing(AiOntologyTableRespVO::getTableName));
        return result;
    }

    private AiOntologyTableRespVO toTableVO(String tableName, String comment, Long rows, Integer columnCount,
                                            List<?> primaryKeys, Integer foreignKeyCount, String skipReason) {
        AiOntologyTableRespVO vo = new AiOntologyTableRespVO();
        vo.setTableName(tableName);
        vo.setTableComment(comment);
        vo.setTableRows(rows);
        vo.setColumnCount(columnCount);
        List<String> pks = new ArrayList<>();
        for (Object pk : primaryKeys) pks.add(str(pk));
        vo.setPrimaryKeys(pks);
        vo.setForeignKeyCount(foreignKeyCount);
        vo.setBusiness(skipReason == null);
        vo.setSkipReason(skipReason);
        return vo;
    }

    @Override
    public List<AiOntologyColumnRespVO> getColumnList(Long datasourceId, String tableName) {
        Meta meta = loadMeta(datasourceId, List.of(tableName));
        validateTableExists(meta, tableName);
        return loadColumns(meta, List.of(tableName)).getOrDefault(tableName, Collections.emptyList());
    }

    // ==================== 草案生成 ====================

    @Override
    public AiOntologyDraftRespVO preview(AiOntologyReverseReqVO reqVO) {
        long start = System.currentTimeMillis();
        List<String> tableNames = distinctTables(reqVO.getTableNames());
        Meta meta = loadMeta(reqVO.getDatasourceId(), tableNames);
        tableNames.forEach(t -> validateTableExists(meta, t));

        boolean includeSystem = Boolean.TRUE.equals(reqVO.getIncludeSystemFields());
        DraftHolder draft = buildDraft(meta, tableNames, includeSystem);

        AiOntologyDraftRespVO respVO = new AiOntologyDraftRespVO();
        respVO.setWarnings(draft.warnings);
        respVO.setAiUsed(false);
        if (Boolean.FALSE.equals(reqVO.getUseAi())) {
            respVO.setAiMessage("已按规则生成（未启用 AI 增强）");
        } else {
            enhanceWithAi(draft, reqVO.getModelId(), respVO);
        }
        respVO.setObjectTypes(draft.objectTypes);
        respVO.setLinkTypes(draft.linkTypes);
        respVO.setElapsedMs(System.currentTimeMillis() - start);
        return respVO;
    }

    /**
     * 规则推断：表 → 对象类型，字段 → 属性，外键 / 命名约定 → 关系类型
     */
    private DraftHolder buildDraft(Meta meta, List<String> tableNames, boolean includeSystemFields) {
        DraftHolder holder = new DraftHolder();
        Map<String, List<AiOntologyColumnRespVO>> columnMap = loadColumns(meta, tableNames);
        Map<String, String> commentMap = loadTableComments(meta, tableNames);

        // 1. 对象类型与属性
        Map<String, AiOntologyDraftObjectTypeVO> typeByTable = new LinkedHashMap<>();
        int index = 0;
        for (String tableName : tableNames) {
            List<AiOntologyColumnRespVO> columns = columnMap.getOrDefault(tableName, Collections.emptyList());
            if (columns.isEmpty()) {
                holder.warnings.add("表 " + tableName + " 没有可读字段，已跳过");
                continue;
            }
            String tableComment = StrUtil.nullToEmpty(commentMap.get(tableName));
            AiOntologyDraftObjectTypeVO type = new AiOntologyDraftObjectTypeVO();
            type.setTableName(tableName);
            type.setTableComment(tableComment);
            type.setName(StrUtil.isNotBlank(tableComment) ? trimTableSuffix(tableComment) : cleanTableName(tableName));
            type.setCode(tableName);
            type.setIcon(ICONS[index % ICONS.length]);
            type.setColor(PALETTE[index % PALETTE.length]);
            type.setSelected(true);

            List<AiOntologyDraftPropertyVO> properties = new ArrayList<>();
            int sort = 0;
            for (AiOntologyColumnRespVO column : columns) {
                boolean systemField = Boolean.TRUE.equals(column.getSystemField());
                if (systemField && !includeSystemFields) {
                    continue;
                }
                AiOntologyDraftPropertyVO property = new AiOntologyDraftPropertyVO();
                property.setColumnName(column.getColumnName());
                property.setCode(column.getColumnName());
                property.setName(StrUtil.isNotBlank(column.getColumnComment())
                        ? column.getColumnComment() : column.getColumnName());
                property.setDataType(column.getMappedDataType());
                property.setDescription(column.getColumnComment());
                property.setRequired(Boolean.FALSE.equals(column.getNullable()) && !systemField);
                property.setUniqueFlag(Boolean.TRUE.equals(column.getUniqueFlag()));
                property.setSystemField(systemField);
                property.setSearchable(isSearchable(column));
                // 自增主键 id 不生成属性：本体实例本身有编号，避免冗余字段干扰阅读
                boolean skipPkId = Boolean.TRUE.equals(column.getPrimaryKey())
                        && Boolean.TRUE.equals(column.getAutoIncrement())
                        && "id".equalsIgnoreCase(column.getColumnName());
                property.setSelected(!skipPkId);
                properties.add(property);
                sort++;
            }
            type.setProperties(properties);
            type.setPrimaryPropertyCode(guessTitleProperty(properties));
            type.setDescription(StrUtil.isNotBlank(type.getTableComment())
                    ? type.getTableComment() : "来源于数据表 " + tableName);

            // 关联表（两个以上外键、几乎没有业务字段）不单独成对象，改为 N:N 关系
            boolean joinTable = isJoinTable(columns, includeSystemFields);
            if (joinTable) {
                type.setSelected(false);
                holder.warnings.add("表 " + tableName + " 判定为关联表，默认不生成对象类型，改用它建 N:N 关系");
            }
            typeByTable.put(tableName, type);
            index++;
        }

        // 2. 关系：先真实外键，再命名推断
        Map<String, AiOntologyDraftLinkTypeVO> linkByKey = new LinkedHashMap<>();
        for (String tableName : tableNames) {
            for (AiOntologyColumnRespVO column : columnMap.getOrDefault(tableName, Collections.emptyList())) {
                if (StrUtil.isBlank(column.getReferencedTable())) {
                    continue;
                }
                String target = column.getReferencedTable();
                if (!typeByTable.containsKey(target)) {
                    holder.warnings.add("表 " + tableName + " 的外键 " + column.getColumnName()
                            + " 指向未选中的表 " + target + "，该关系已忽略");
                    continue;
                }
                addLink(linkByKey, tableName, target, column.getColumnName(),
                        column.getReferencedColumn(), Boolean.TRUE.equals(column.getUniqueFlag()), "FK",
                        typeByTable);
            }
        }
        // 命名推断：xxx_id 且存在同名表
        for (String tableName : tableNames) {
            for (AiOntologyColumnRespVO column : columnMap.getOrDefault(tableName, Collections.emptyList())) {
                if (StrUtil.isNotBlank(column.getReferencedTable())) {
                    continue; // 已由真实外键处理
                }
                String columnName = column.getColumnName();
                if (!columnName.endsWith("_id") || columnName.length() <= 3) {
                    continue;
                }
                String stem = columnName.substring(0, columnName.length() - 3);
                String target = matchTableByStem(stem, typeByTable.keySet());
                if (target == null || target.equals(tableName)) {
                    continue;
                }
                addLink(linkByKey, tableName, target, columnName, "id",
                        Boolean.TRUE.equals(column.getUniqueFlag()), "NAME", typeByTable);
            }
        }
        // 关联表 → N:N
        for (AiOntologyDraftObjectTypeVO type : typeByTable.values()) {
            if (Boolean.TRUE.equals(type.getSelected())) {
                continue;
            }
            List<AiOntologyDraftLinkTypeVO> fkLinks = linkByKey.values().stream()
                    .filter(link -> type.getTableName().equals(link.getSourceTable()))
                    .collect(Collectors.toList());
            if (fkLinks.size() != 2) {
                continue;
            }
            AiOntologyDraftLinkTypeVO left = fkLinks.get(0);
            AiOntologyDraftLinkTypeVO right = fkLinks.get(1);
            AiOntologyDraftLinkTypeVO n2n = new AiOntologyDraftLinkTypeVO();
            n2n.setSourceTable(left.getTargetTable());
            n2n.setTargetTable(right.getTargetTable());
            n2n.setCardinality("N:N");
            n2n.setCode(singular(left.getTargetTable()) + "_and_" + singular(right.getTargetTable()));
            n2n.setName(typeNameOf(left.getTargetTable(), typeByTable) + "与"
                    + typeNameOf(right.getTargetTable(), typeByTable));
            n2n.setDescription("通过关联表 " + type.getTableName() + " 建立的 N:N 关系");
            n2n.setOrigin("JOIN");
            n2n.setSelected(true);
            // 关联表自身的两条 N:1 关系不再单独保留
            linkByKey.remove(key(left.getSourceTable(), left.getTargetTable(), left.getSourceColumn()));
            linkByKey.remove(key(right.getSourceTable(), right.getTargetTable(), right.getSourceColumn()));
            linkByKey.put(key(n2n.getSourceTable(), n2n.getTargetTable(), "N:N"), n2n);
        }

        holder.objectTypes = new ArrayList<>(typeByTable.values());
        holder.linkTypes = new ArrayList<>(linkByKey.values());
        long emptyTypes = holder.objectTypes.stream()
                .filter(t -> Boolean.TRUE.equals(t.getSelected()))
                .filter(t -> t.getProperties().stream().noneMatch(p -> Boolean.TRUE.equals(p.getSelected())))
                .count();
        if (emptyTypes > 0) {
            holder.warnings.add("有 " + emptyTypes + " 个对象类型没有任何可用属性（表里只有 id 和审计字段）");
        }
        return holder;
    }

    private void addLink(Map<String, AiOntologyDraftLinkTypeVO> linkByKey, String sourceTable, String targetTable,
                         String sourceColumn, String targetColumn, boolean unique, String origin,
                         Map<String, AiOntologyDraftObjectTypeVO> typeByTable) {
        String key = key(sourceTable, targetTable, sourceColumn);
        if (linkByKey.containsKey(key)) {
            return;
        }
        AiOntologyDraftLinkTypeVO link = new AiOntologyDraftLinkTypeVO();
        link.setSourceTable(sourceTable);
        link.setTargetTable(targetTable);
        link.setSourceColumn(sourceColumn);
        link.setTargetColumn(targetColumn);
        link.setCardinality(unique ? "1:1" : "N:1");
        String stem = sourceColumn.endsWith("_id")
                ? sourceColumn.substring(0, sourceColumn.length() - 3) : sourceColumn;
        link.setCode(singular(sourceTable) + "_" + stem);
        link.setName("所属" + typeNameOf(targetTable, typeByTable));
        link.setDescription("通过 " + sourceTable + "." + sourceColumn + " 关联 "
                + targetTable + "." + targetColumn);
        link.setOrigin(origin);
        link.setSelected(true);
        linkByKey.put(key, link);
    }

    private static String key(String sourceTable, String targetTable, String column) {
        return sourceTable + "->" + targetTable + "#" + column;
    }

    // ==================== AI 语义增强 ====================

    private void enhanceWithAi(DraftHolder draft, Long modelId, AiOntologyDraftRespVO respVO) {
        List<AiOntologyDraftObjectTypeVO> aiTargets = draft.objectTypes.stream()
                .filter(t -> Boolean.TRUE.equals(t.getSelected()))
                .limit(AI_TABLE_LIMIT)
                .collect(Collectors.toList());
        if (aiTargets.isEmpty()) {
            respVO.setAiMessage("没有可增强的对象类型，已按规则生成");
            return;
        }
        if (draft.objectTypes.size() > AI_TABLE_LIMIT) {
            draft.warnings.add("表数量超过 " + AI_TABLE_LIMIT + " 张，AI 只处理前 " + AI_TABLE_LIMIT + " 张，其余按规则生成");
        }

        AiModelDO model;
        try {
            model = modelId != null
                    ? modelService.validateChatModel(null, modelId)
                    : modelService.getRequiredDefaultModel(AiModelTypeEnum.CHAT.getType());
        } catch (RuntimeException ex) {
            respVO.setAiMessage("未找到可用的对话模型，已按规则生成：" + ex.getMessage());
            return;
        }
        respVO.setModelId(model.getId());
        respVO.setModel(model.getModel());

        String answer;
        try {
            String userPrompt = buildUserPrompt(aiTargets);
            ChatModel chatModel = modelService.getChatModel(model.getId());
            ChatOptions options = AiChatUtils.buildChatOptions(
                    AiPlatformEnum.validatePlatform(model.getPlatform()),
                    model.getModel(), 0.2, model.getMaxOutputTokens());
            List<Message> messages = List.of(new SystemMessage(SYSTEM_PROMPT), new UserMessage(userPrompt));
            ChatResponse response = chatModel.call(new Prompt(messages, options));
            answer = AiChatUtils.getChatResponseContent(response);
        } catch (RuntimeException ex) {
            log.warn("[enhanceWithAi][AI 调用失败，回退规则草案]", ex);
            respVO.setAiMessage("AI 调用失败，已按规则生成：" + StrUtil.maxLength(String.valueOf(ex.getMessage()), 120));
            return;
        }

        JsonNode root = parseAiJson(answer);
        if (root == null) {
            respVO.setAiMessage("AI 返回内容无法解析为 JSON，已按规则生成");
            respVO.setAiUsed(false);
            return;
        }
        int typePatched = applyAiObjectTypes(root.path("objectTypes"), draft);
        int linkAdded = applyAiLinkTypes(root.path("linkTypes"), draft);
        respVO.setAiUsed(typePatched > 0 || linkAdded > 0);
        respVO.setAiMessage(StrUtil.format("AI 语义增强完成：优化 {} 个对象类型，补充 {} 条关系", typePatched, linkAdded));
    }

    private String buildUserPrompt(List<AiOntologyDraftObjectTypeVO> types) {
        List<Map<String, Object>> payload = new ArrayList<>();
        for (AiOntologyDraftObjectTypeVO type : types) {
            Map<String, Object> table = new LinkedHashMap<>();
            table.put("tableName", type.getTableName());
            table.put("tableComment", type.getTableComment());
            List<Map<String, Object>> columns = new ArrayList<>();
            for (AiOntologyDraftPropertyVO property : type.getProperties()) {
                if (property.getSystemField() != null && property.getSystemField()) {
                    continue;
                }
                Map<String, Object> column = new LinkedHashMap<>();
                column.put("code", property.getCode());
                column.put("comment", property.getName());
                column.put("dataType", property.getDataType());
                if (property.getRequired() != null && property.getRequired()) {
                    column.put("required", true);
                }
                columns.add(column);
            }
            table.put("columns", columns);
            payload.add(table);
        }
        return "请根据以下表结构生成本体草案：\n" + JsonUtils.toJsonString(payload);
    }

    private int applyAiObjectTypes(JsonNode arrayNode, DraftHolder draft) {
        if (arrayNode == null || !arrayNode.isArray()) {
            return 0;
        }
        Map<String, AiOntologyDraftObjectTypeVO> typeByTable = draft.objectTypes.stream()
                .collect(Collectors.toMap(AiOntologyDraftObjectTypeVO::getTableName, t -> t, (a, b) -> a));
        int patched = 0;
        for (JsonNode node : arrayNode) {
            String tableName = node.path("tableName").asText("");
            AiOntologyDraftObjectTypeVO type = typeByTable.get(tableName);
            if (type == null) {
                draft.warnings.add("AI 返回了未选择的表 " + tableName + "，已忽略");
                continue;
            }
            boolean touched = false;
            String name = node.path("name").asText("");
            if (StrUtil.isNotBlank(name) && name.length() <= 32) {
                type.setName(name);
                touched = true;
            }
            String description = node.path("description").asText("");
            if (StrUtil.isNotBlank(description)) {
                type.setDescription(StrUtil.maxLength(description, 400));
                touched = true;
            }
            String icon = node.path("icon").asText("");
            if (ICON_SET.contains(icon)) {
                type.setIcon(icon);
            }
            String primary = node.path("primaryPropertyCode").asText("");
            if (StrUtil.isNotBlank(primary) && type.getProperties().stream()
                    .anyMatch(p -> primary.equals(p.getCode()))) {
                type.setPrimaryPropertyCode(primary);
            }
            JsonNode propertiesNode = node.path("properties");
            if (propertiesNode.isArray()) {
                Map<String, AiOntologyDraftPropertyVO> propertyByCode = type.getProperties().stream()
                        .collect(Collectors.toMap(AiOntologyDraftPropertyVO::getCode, p -> p, (a, b) -> a));
                for (JsonNode propertyNode : propertiesNode) {
                    String code = propertyNode.path("code").asText("");
                    AiOntologyDraftPropertyVO property = propertyByCode.get(code);
                    if (property == null) {
                        continue;
                    }
                    String propertyName = propertyNode.path("name").asText("");
                    if (StrUtil.isNotBlank(propertyName) && propertyName.length() <= 32) {
                        property.setName(propertyName);
                        touched = true;
                    }
                    String propertyDesc = propertyNode.path("description").asText("");
                    if (StrUtil.isNotBlank(propertyDesc)) {
                        property.setDescription(StrUtil.maxLength(propertyDesc, 200));
                    }
                }
            }
            if (touched) {
                patched++;
            }
        }
        return patched;
    }

    private int applyAiLinkTypes(JsonNode arrayNode, DraftHolder draft) {
        if (arrayNode == null || !arrayNode.isArray()) {
            return 0;
        }
        Set<String> tableNames = draft.objectTypes.stream()
                .filter(t -> Boolean.TRUE.equals(t.getSelected()))
                .map(AiOntologyDraftObjectTypeVO::getTableName)
                .collect(Collectors.toSet());
        Map<String, AiOntologyDraftObjectTypeVO> typeByTable = draft.objectTypes.stream()
                .collect(Collectors.toMap(AiOntologyDraftObjectTypeVO::getTableName, t -> t, (a, b) -> a));
        Set<String> existed = draft.linkTypes.stream()
                .map(link -> link.getSourceTable() + "->" + link.getTargetTable())
                .collect(Collectors.toCollection(HashSet::new));
        int added = 0;
        for (JsonNode node : arrayNode) {
            String source = node.path("sourceTable").asText("");
            String target = node.path("targetTable").asText("");
            if (!tableNames.contains(source) || !tableNames.contains(target) || source.equals(target)) {
                continue;
            }
            String cardinality = node.path("cardinality").asText("N:1");
            if (!AiOntologyCardinalityAllowed.contains(cardinality)) {
                cardinality = "N:1";
            }
            String pairKey = source + "->" + target;
            String aiName = node.path("name").asText("");
            // 已存在同名方向的关系：只优化名称与描述，不新增
            AiOntologyDraftLinkTypeVO exist = draft.linkTypes.stream()
                    .filter(link -> pairKey.equals(link.getSourceTable() + "->" + link.getTargetTable()))
                    .findFirst().orElse(null);
            if (exist != null) {
                if (StrUtil.isNotBlank(aiName)) {
                    exist.setName(aiName);
                }
                String desc = node.path("description").asText("");
                if (StrUtil.isNotBlank(desc)) {
                    exist.setDescription(StrUtil.maxLength(desc, 300));
                }
                continue;
            }
            if (existed.contains(pairKey)) {
                continue;
            }
            AiOntologyDraftLinkTypeVO link = new AiOntologyDraftLinkTypeVO();
            link.setSourceTable(source);
            link.setTargetTable(target);
            link.setCardinality(cardinality);
            link.setName(StrUtil.isNotBlank(aiName) ? aiName
                    : typeNameOf(source, typeByTable) + "关联" + typeNameOf(target, typeByTable));
            String code = node.path("code").asText("");
            link.setCode(StrUtil.isNotBlank(code) ? sanitizeCode(code)
                    : sanitizeCode(singular(source) + "_" + singular(target)));
            link.setDescription(StrUtil.maxLength(node.path("description").asText("由 AI 推断"), 300));
            link.setOrigin("AI");
            link.setSelected(true);
            draft.linkTypes.add(link);
            existed.add(pairKey);
            added++;
        }
        return added;
    }

    private static final Set<String> AiOntologyCardinalityAllowed = Set.of("1:1", "1:N", "N:1", "N:N");

    private JsonNode parseAiJson(String answer) {
        if (StrUtil.isBlank(answer)) {
            return null;
        }
        String text = answer.trim();
        // 去掉可能的 markdown 代码块
        if (text.startsWith("```")) {
            int firstLineEnd = text.indexOf('\n');
            if (firstLineEnd > 0) {
                text = text.substring(firstLineEnd + 1);
            }
            int end = text.lastIndexOf("```");
            if (end > 0) {
                text = text.substring(0, end);
            }
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            return JsonUtils.parseObject(text.substring(start, end + 1), JsonNode.class);
        } catch (RuntimeException ex) {
            log.warn("[parseAiJson][AI 返回 JSON 解析失败] answer={}", StrUtil.maxLength(text, 500));
            return null;
        }
    }

    // ==================== 应用草案 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long applyDraft(AiOntologyDraftApplyReqVO reqVO) {
        // 0. 至少要勾选一个对象类型，否则会建出一个空本体
        boolean anySelected = reqVO.getObjectTypes() != null && reqVO.getObjectTypes().stream()
                .anyMatch(type -> !Boolean.FALSE.equals(type.getSelected()));
        if (!anySelected) {
            throw exception(ONTOLOGY_DRAFT_EMPTY);
        }

        // 1. 目标本体：已有则追加，否则新建
        Long ontologyId = reqVO.getOntologyId();
        if (ontologyId == null) {
            String name = StrUtil.blankToDefault(reqVO.getOntologyName(), "数据模型本体");
            String code = StrUtil.blankToDefault(reqVO.getOntologyCode(), "ontology_" + System.currentTimeMillis());
            AiOntologyDO ontology = new AiOntologyDO();
            ontology.setName(name);
            ontology.setCode(sanitizeCode(code));
            ontology.setDomain(reqVO.getDomain());
            ontology.setDescription(reqVO.getDescription());
            ontology.setColor(PALETTE[0]);
            ontology.setIcon("ep:share");
            ontology.setStatus(0);
            ontologyId = ontologyService.createOntology(ontology);
        } else {
            ontologyService.validateOntologyExists(ontologyId);
        }

        // 2. 对象类型：编码去重后创建，记录 表名 → 对象类型编号
        Set<String> usedTypeCodes = schemaService.getObjectTypeList(ontologyId).stream()
                .map(AiOntologyObjectTypeRespVO::getCode).collect(Collectors.toCollection(HashSet::new));
        Map<String, Long> typeIdByTable = new HashMap<>();
        int sort = usedTypeCodes.size();
        List<AiOntologyDraftObjectTypeVO> objectTypes = reqVO.getObjectTypes() == null
                ? Collections.emptyList() : reqVO.getObjectTypes();
        for (AiOntologyDraftObjectTypeVO draft : objectTypes) {
            if (Boolean.FALSE.equals(draft.getSelected())) {
                continue;
            }
            AiOntologyObjectTypeDO type = new AiOntologyObjectTypeDO();
            type.setOntologyId(ontologyId);
            type.setName(StrUtil.blankToDefault(draft.getName(), draft.getTableName()));
            type.setCode(dedupeCode(sanitizeCode(StrUtil.blankToDefault(draft.getCode(), draft.getTableName())),
                    usedTypeCodes));
            type.setDescription(draft.getDescription());
            type.setIcon(StrUtil.blankToDefault(draft.getIcon(), ICONS[sort % ICONS.length]));
            type.setColor(StrUtil.blankToDefault(draft.getColor(), PALETTE[sort % PALETTE.length]));
            type.setPrimaryPropertyCode(draft.getPrimaryPropertyCode());
            // 记录来源表：实例页据此提供「下拉选择库中已有值」与「按真实字段造数」
            type.setSourceTable(draft.getTableName());
            type.setSort(sort++);
            type.setStatus(0);
            Long typeId = schemaService.createObjectType(type);
            typeIdByTable.put(draft.getTableName(), typeId);

            // 3. 属性
            Set<String> usedPropertyCodes = new HashSet<>();
            int propertySort = 0;
            for (AiOntologyDraftPropertyVO draftProperty : draft.getProperties() == null
                    ? Collections.<AiOntologyDraftPropertyVO>emptyList() : draft.getProperties()) {
                if (Boolean.FALSE.equals(draftProperty.getSelected())) {
                    continue;
                }
                AiOntologyPropertyDO property = new AiOntologyPropertyDO();
                property.setOntologyId(ontologyId);
                property.setObjectTypeId(typeId);
                property.setName(StrUtil.blankToDefault(draftProperty.getName(), draftProperty.getCode()));
                property.setCode(dedupeCode(sanitizeCode(StrUtil.blankToDefault(
                        draftProperty.getCode(), "prop")), usedPropertyCodes));
                // 记录来源字段：仅当编码未被去重改写时才成立，改了编码就说明与源字段已脱钩
                String sourceColumn = StrUtil.trim(draftProperty.getColumnName());
                property.setSourceColumn(StrUtil.isBlank(sourceColumn)
                        || !sourceColumn.equals(property.getCode()) ? null : sourceColumn);
                property.setDataType(StrUtil.blankToDefault(draftProperty.getDataType(),
                        AiOntologyDataTypeEnum.TEXT.getType()));
                property.setRequired(Boolean.TRUE.equals(draftProperty.getRequired()));
                property.setUniqueFlag(Boolean.TRUE.equals(draftProperty.getUniqueFlag()));
                property.setDescription(draftProperty.getDescription());
                property.setSearchable(Boolean.TRUE.equals(draftProperty.getSearchable()));
                property.setSort(propertySort++);
                property.setStatus(0);
                schemaService.createProperty(property);
            }
        }

        // 4. 关系类型
        Set<String> usedLinkCodes = schemaService.getLinkTypeList(ontologyId).stream()
                .map(AiOntologyLinkTypeRespVO::getCode).collect(Collectors.toCollection(HashSet::new));
        List<AiOntologyDraftLinkTypeVO> linkTypes = reqVO.getLinkTypes() == null
                ? Collections.emptyList() : reqVO.getLinkTypes();
        int linkSort = 0;
        for (AiOntologyDraftLinkTypeVO draft : linkTypes) {
            if (Boolean.FALSE.equals(draft.getSelected())) {
                continue;
            }
            Long sourceId = typeIdByTable.get(draft.getSourceTable());
            Long targetId = typeIdByTable.get(draft.getTargetTable());
            if (sourceId == null || targetId == null || sourceId.equals(targetId)) {
                continue;
            }
            AiOntologyLinkTypeDO link = new AiOntologyLinkTypeDO();
            link.setOntologyId(ontologyId);
            link.setName(StrUtil.blankToDefault(draft.getName(), "关联"));
            link.setCode(dedupeCode(sanitizeCode(StrUtil.blankToDefault(draft.getCode(), "link")), usedLinkCodes));
            link.setSourceObjectTypeId(sourceId);
            link.setTargetObjectTypeId(targetId);
            link.setCardinality(AiOntologyCardinalityAllowed.contains(draft.getCardinality())
                    ? draft.getCardinality() : "N:1");
            link.setDescription(draft.getDescription());
            link.setSort(linkSort++);
            link.setStatus(0);
            schemaService.createLinkType(link);
        }
        return ontologyId;
    }

    // ==================== 元数据读取 ====================

    private String currentSchema() {
        String schema = jdbcTemplate().queryForObject("SELECT DATABASE()", String.class);
        if (StrUtil.isBlank(schema)) {
            throw exception(ONTOLOGY_TABLE_SCHEMA_UNAVAILABLE);
        }
        return schema;
    }

    /**
     * 批量读取表字段：包含注释、类型、可空、主键、唯一、自增、外键指向
     */
    private Map<String, List<AiOntologyColumnRespVO>> loadColumns(Meta meta, List<String> tableNames) {
        if (tableNames.isEmpty()) {
            return Collections.emptyMap();
        }
        if (meta.external()) {
            return externalColumns(meta);
        }
        String schema = currentSchema();
        String placeholders = String.join(",", Collections.nCopies(tableNames.size(), "?"));

        // 外键指向：表 + 字段 → 被引用表/字段
        Map<String, String[]> fkMap = new HashMap<>();
        List<Object> fkArgs = new ArrayList<>();
        fkArgs.add(schema);
        fkArgs.addAll(tableNames);
        queryForList("SELECT TABLE_NAME, COLUMN_NAME, REFERENCED_TABLE_NAME, REFERENCED_COLUMN_NAME "
                        + "FROM information_schema.KEY_COLUMN_USAGE WHERE TABLE_SCHEMA = ? "
                        + "AND REFERENCED_TABLE_NAME IS NOT NULL AND TABLE_NAME IN (" + placeholders + ")", fkArgs)
                .forEach(row -> fkMap.put(str(row.get("TABLE_NAME")) + "." + str(row.get("COLUMN_NAME")),
                        new String[]{str(row.get("REFERENCED_TABLE_NAME")), str(row.get("REFERENCED_COLUMN_NAME"))}));

        List<Object> args = new ArrayList<>();
        args.add(schema);
        args.addAll(tableNames);
        List<Map<String, Object>> rows = queryForList("SELECT TABLE_NAME, COLUMN_NAME, COLUMN_COMMENT, DATA_TYPE, "
                + "COLUMN_TYPE, IS_NULLABLE, COLUMN_KEY, EXTRA FROM information_schema.COLUMNS "
                + "WHERE TABLE_SCHEMA = ? AND TABLE_NAME IN (" + placeholders + ") "
                + "ORDER BY TABLE_NAME, ORDINAL_POSITION", args);

        Map<String, List<AiOntologyColumnRespVO>> result = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            String tableName = str(row.get("TABLE_NAME"));
            String columnName = str(row.get("COLUMN_NAME"));
            AiOntologyColumnRespVO column = new AiOntologyColumnRespVO();
            column.setColumnName(columnName);
            column.setColumnComment(StrUtil.nullToEmpty(str(row.get("COLUMN_COMMENT"))));
            String dataType = StrUtil.nullToEmpty(str(row.get("DATA_TYPE"))).toLowerCase();
            String columnType = StrUtil.nullToEmpty(str(row.get("COLUMN_TYPE"))).toLowerCase();
            column.setDataType(dataType);
            column.setColumnType(columnType);
            column.setNullable("YES".equalsIgnoreCase(str(row.get("IS_NULLABLE"))));
            String columnKey = str(row.get("COLUMN_KEY"));
            column.setPrimaryKey("PRI".equalsIgnoreCase(columnKey));
            column.setUniqueFlag("UNI".equalsIgnoreCase(columnKey));
            column.setAutoIncrement(StrUtil.containsIgnoreCase(str(row.get("EXTRA")), "auto_increment"));
            column.setSystemField(SYSTEM_FIELDS.contains(columnName.toLowerCase()));
            column.setMappedDataType(mapDataType(dataType, columnType));
            String[] fk = fkMap.get(tableName + "." + columnName);
            if (fk != null) {
                column.setReferencedTable(fk[0]);
                column.setReferencedColumn(fk[1]);
            }
            result.computeIfAbsent(tableName, k -> new ArrayList<>()).add(column);
        }
        return result;
    }

    /**
     * 外部数据源字段：把 DatabaseMetaData 的统一结构转成字段 VO
     */
    @SuppressWarnings("unchecked")
    private Map<String, List<AiOntologyColumnRespVO>> externalColumns(Meta meta) {
        Map<String, List<AiOntologyColumnRespVO>> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : meta.columns().entrySet()) {
            List<AiOntologyColumnRespVO> cols = new ArrayList<>();
            for (Map<String, Object> row : (List<Map<String, Object>>) entry.getValue()) {
                String dataType = StrUtil.nullToEmpty(str(row.get("typeName"))).toLowerCase();
                String columnType = StrUtil.nullToEmpty(str(row.get("columnType"))).toLowerCase();
                AiOntologyColumnRespVO column = new AiOntologyColumnRespVO();
                column.setColumnName(str(row.get("name")));
                column.setColumnComment(StrUtil.nullToEmpty(str(row.get("remark"))));
                column.setDataType(dataType);
                column.setColumnType(columnType);
                column.setNullable(Boolean.TRUE.equals(row.get("nullable")));
                column.setPrimaryKey(Boolean.TRUE.equals(row.get("primaryKey")));
                column.setUniqueFlag(Boolean.TRUE.equals(row.get("uniqueFlag")));
                column.setAutoIncrement(Boolean.TRUE.equals(row.get("autoIncrement")));
                column.setSystemField(SYSTEM_FIELDS.contains(StrUtil.nullToEmpty(str(row.get("name"))).toLowerCase()));
                column.setMappedDataType(mapDataType(dataType, columnType));
                String refTable = str(row.get("referencedTable"));
                if (StrUtil.isNotBlank(refTable)) {
                    column.setReferencedTable(refTable);
                    column.setReferencedColumn(str(row.get("referencedColumn")));
                }
                cols.add(column);
            }
            result.put(entry.getKey(), cols);
        }
        return result;
    }

    private List<Map<String, Object>> queryForList(String sql, List<?> args) {
        return jdbcTemplate().queryForList(sql, args.toArray());
    }

    /**
     * 批量读取表注释，用于对象类型的名称与描述
     */
    private Map<String, String> loadTableComments(Meta meta, List<String> tableNames) {
        if (tableNames.isEmpty()) {
            return Collections.emptyMap();
        }
        if (meta.external()) {
            Map<String, String> comments = new HashMap<>();
            meta.tables().forEach(t -> comments.put(str(t.get("name")), StrUtil.nullToEmpty(str(t.get("remark")))));
            return comments;
        }
        String placeholders = String.join(",", Collections.nCopies(tableNames.size(), "?"));
        List<Object> args = new ArrayList<>();
        args.add(currentSchema());
        args.addAll(tableNames);
        Map<String, String> result = new HashMap<>();
        queryForList("SELECT TABLE_NAME, TABLE_COMMENT FROM information_schema.TABLES "
                + "WHERE TABLE_SCHEMA = ? AND TABLE_NAME IN (" + placeholders + ")", args)
                .forEach(row -> result.put(str(row.get("TABLE_NAME")), StrUtil.nullToEmpty(str(row.get("TABLE_COMMENT")))));
        return result;
    }

    private JdbcTemplate jdbcTemplate() {
        if (jdbcTemplate == null) {
            jdbcTemplate = new JdbcTemplate(dataSource);
        }
        return jdbcTemplate;
    }

    private void validateTableExists(Meta meta, String tableName) {
        if (StrUtil.isBlank(tableName)) {
            throw exception(ONTOLOGY_TABLE_NOT_EXISTS, tableName);
        }
        if (meta.external()) {
            boolean exists = meta.tables().stream().anyMatch(t -> tableName.equals(str(t.get("name"))));
            if (!exists) throw exception(ONTOLOGY_TABLE_NOT_EXISTS, tableName);
            return;
        }
        Integer count = jdbcTemplate().queryForObject(
                "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() "
                        + "AND TABLE_TYPE = 'BASE TABLE' AND TABLE_NAME = ?", Integer.class, tableName);
        if (count == null || count == 0) {
            throw exception(ONTOLOGY_TABLE_NOT_EXISTS, tableName);
        }
    }

    // ==================== 命名与类型工具 ====================

    private String resolveSkipReason(String tableName) {
        String lower = tableName.toLowerCase();
        for (String prefix : NON_BUSINESS_PREFIXES) {
            if (lower.startsWith(prefix)) {
                return "框架/中间件表（前缀 " + prefix + "）";
            }
        }
        return null;
    }

    private static String mapDataType(String dataType, String columnType) {
        switch (dataType) {
            case "bit":
                return AiOntologyDataTypeEnum.BOOL.getType();
            case "tinyint":
                // tinyint(1) 约定为布尔
                return columnType.startsWith("tinyint(1)") || columnType.equals("tinyint")
                        ? AiOntologyDataTypeEnum.BOOL.getType() : AiOntologyDataTypeEnum.NUMBER.getType();
            case "smallint":
            case "mediumint":
            case "int":
            case "integer":
            case "bigint":
            case "decimal":
            case "numeric":
            case "float":
            case "double":
            case "real":
                return AiOntologyDataTypeEnum.NUMBER.getType();
            case "date":
                return AiOntologyDataTypeEnum.DATE.getType();
            case "datetime":
            case "timestamp":
                return AiOntologyDataTypeEnum.DATETIME.getType();
            default:
                break;
        }
        // 外部数据源（SQL Server / Oracle / PostgreSQL / 达梦）的类型名兜底映射
        String t = StrUtil.nullToEmpty(dataType).toLowerCase();
        if (t.equals("bool") || t.equals("boolean") || t.startsWith("bit")) {
            return AiOntologyDataTypeEnum.BOOL.getType();
        }
        if (t.contains("int") || t.contains("numeric") || t.contains("decimal") || t.contains("number")
                || t.contains("serial") || t.startsWith("double") || t.startsWith("float")
                || t.startsWith("real") || t.equals("money") || t.equals("smallmoney")) {
            return AiOntologyDataTypeEnum.NUMBER.getType();
        }
        if (t.startsWith("timestamp") || t.startsWith("datetime") || t.equals("smalldatetime")
                || t.equals("datetimeoffset") || t.equals("time")) {
            return AiOntologyDataTypeEnum.DATETIME.getType();
        }
        return AiOntologyDataTypeEnum.TEXT.getType();
    }

    /**
     * 表名 → 对象名的兜底方案：去模块前缀、转义下划线；有表注释时优先用注释
     */
    private static String cleanTableName(String tableName) {
        return stripModulePrefix(tableName).replace('_', ' ');
    }

    /**
     * 去掉一层很短的模块前缀，如 system_、ai1_、infra_，便于 xxx_id 与外键表名做匹配
     */
    private static String stripModulePrefix(String tableName) {
        int idx = tableName.indexOf('_');
        if (idx > 0 && idx <= 7 && tableName.length() > idx + 2) {
            return tableName.substring(idx + 1);
        }
        return tableName;
    }

    /**
     * 表注释去掉结尾的"表"字："用户表" → "用户"
     */
    private static String trimTableSuffix(String comment) {
        String name = comment.trim();
        // 形如 "XX信息表"、"XX记录表" 也一并去掉，避免读起来别扭
        name = name.replaceAll("(信息|记录|明细)?表$", "");
        return StrUtil.isBlank(name) ? comment.trim() : name.trim();
    }

    /**
     * 推荐标题属性：名称类 → 编号类 → 首个文本属性 → 首个属性
     */
    private static String guessTitleProperty(List<AiOntologyDraftPropertyVO> properties) {
        if (properties.isEmpty()) {
            return null;
        }
        List<AiOntologyDraftPropertyVO> candidates = properties.stream()
                .filter(p -> Boolean.TRUE.equals(p.getSelected()))
                .collect(Collectors.toList());
        if (candidates.isEmpty()) {
            candidates = properties;
        }
        String[] nameKeywords = {"name", "title", "label", "nickname", "username", "subject"};
        for (String keyword : nameKeywords) {
            for (AiOntologyDraftPropertyVO property : candidates) {
                if (property.getCode() != null && property.getCode().toLowerCase().contains(keyword)) {
                    return property.getCode();
                }
            }
        }
        for (AiOntologyDraftPropertyVO property : candidates) {
            if (AiOntologyDataTypeEnum.TEXT.getType().equals(property.getDataType())) {
                return property.getCode();
            }
        }
        return candidates.get(0).getCode();
    }

    private static boolean isSearchable(AiOntologyColumnRespVO column) {
        if (!AiOntologyDataTypeEnum.TEXT.getType().equals(column.getMappedDataType())) {
            return false;
        }
        String name = column.getColumnName().toLowerCase();
        return name.contains("name") || name.contains("title") || name.contains("code") || name.contains("no")
                || name.contains("addr") || name.contains("phone") || name.contains("email")
                || name.contains("remark") || name.contains("desc") || name.contains("content");
    }

    /**
     * 判断关联表：外键 ≥ 2，且除外键与系统字段外几乎没有其它业务字段
     */
    private static boolean isJoinTable(List<AiOntologyColumnRespVO> columns, boolean includeSystemFields) {
        long fkCount = columns.stream().filter(c -> StrUtil.isNotBlank(c.getReferencedTable())).count();
        if (fkCount < 2) {
            return false;
        }
        long businessCount = columns.stream()
                .filter(c -> StrUtil.isBlank(c.getReferencedTable()))
                .filter(c -> !SYSTEM_FIELDS.contains(c.getColumnName().toLowerCase()))
                .filter(c -> !"id".equalsIgnoreCase(c.getColumnName()))
                .count();
        return businessCount <= 1;
    }

    /**
     * 把 xxx_id 的 xxx 匹配到已选表：支持单复数、下划线与模块前缀
     */
    private static String matchTableByStem(String stem, Collection<String> tableNames) {
        String normalized = stem.replace("_", "").toLowerCase();
        for (String tableName : tableNames) {
            // 同时比较原始表名与去掉模块前缀后的表名，避免 ai1_model 匹配不到 model_id
            for (String candidateName : new String[]{tableName, stripModulePrefix(tableName)}) {
                String candidate = candidateName.replace("_", "").toLowerCase();
                if (candidate.equals(normalized) || candidate.equals(normalized + "s")
                        || candidate.equals(normalized + "es") || singular(candidate).equals(normalized)) {
                    return tableName;
                }
            }
        }
        return null;
    }

    private static String typeNameOf(String tableName, Map<String, AiOntologyDraftObjectTypeVO> typeByTable) {
        AiOntologyDraftObjectTypeVO type = typeByTable.get(tableName);
        return type != null && StrUtil.isNotBlank(type.getName()) ? type.getName() : cleanTableName(tableName);
    }

    /**
     * 极简单数化：customers → customer，companies → company
     */
    private static String singular(String name) {
        String lower = name.toLowerCase();
        if (lower.endsWith("ies") && lower.length() > 3) {
            return name.substring(0, name.length() - 3) + "y";
        }
        if (lower.endsWith("ses") || lower.endsWith("xes") || lower.endsWith("ches") || lower.endsWith("shes")) {
            return name.substring(0, name.length() - 2);
        }
        if (lower.endsWith("s") && !lower.endsWith("ss") && name.length() > 1) {
            return name.substring(0, name.length() - 1);
        }
        return name;
    }

    private static String sanitizeCode(String code) {
        if (StrUtil.isBlank(code)) {
            return "code";
        }
        String result = code.trim().replaceAll("[^A-Za-z0-9_]", "_");
        if (result.isEmpty()) {
            result = "code";
        }
        if (Character.isDigit(result.charAt(0))) {
            result = "c" + result;
        }
        return StrUtil.maxLength(result, 60);
    }

    private static String dedupeCode(String code, Set<String> used) {
        String candidate = code;
        int index = 2;
        while (used.contains(candidate)) {
            candidate = StrUtil.maxLength(code, 55) + "_" + index++;
        }
        used.add(candidate);
        return candidate;
    }

    private static List<String> distinctTables(List<String> tableNames) {
        if (tableNames == null || tableNames.isEmpty()) {
            throw exception(ONTOLOGY_TABLE_NAMES_EMPTY);
        }
        return tableNames.stream().filter(StrUtil::isNotBlank).distinct().collect(Collectors.toList());
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Integer intVal(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }

    private static Long longVal(Object value) {
        return value instanceof Number ? ((Number) value).longValue() : null;
    }

    private static List<String> splitCsv(String value) {
        if (StrUtil.isBlank(value)) {
            return Collections.emptyList();
        }
        return Arrays.stream(value.split(",")).map(String::trim).filter(StrUtil::isNotBlank)
                .collect(Collectors.toList());
    }

    /**
     * 草案中间态：便于 AI 增强时原地修改
     */
    private static class DraftHolder {

        private List<AiOntologyDraftObjectTypeVO> objectTypes = new ArrayList<>();

        private List<AiOntologyDraftLinkTypeVO> linkTypes = new ArrayList<>();

        private final List<String> warnings = new ArrayList<>();

    }

}
