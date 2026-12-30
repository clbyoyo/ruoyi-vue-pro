package cn.iocoder.yudao.module.report.tool.jmreport;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.ai1.tool.AiToolContext;
import cn.iocoder.yudao.module.ai1.tool.AiToolProvider;
import cn.iocoder.yudao.module.report.service.jmreport.JimuReportBuildService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 积木报表 AI 工具提供者：让 AI 对话 / Agent 直接查询、预览、构建积木报表
 *
 * 1. 只读工具：jimu_report_list、jimu_report_get、jimu_report_preview_data
 * 2. 写工具：jimu_report_create_from_model（从建模宽表构建）、jimu_report_create_from_sql（用 SQL 构建），
 *    仅在用户明确要求创建报表时调用
 * 3. 每次调用都按本轮会话的租户与用户执行（模型线程没有租户上下文）
 *
 * @author yudao
 */
@Component
@Slf4j
public class AiJimuReportToolProvider implements AiToolProvider {

    public static final String LIST_NAME = "jimu_report_list";
    public static final String GET_NAME = "jimu_report_get";
    public static final String PREVIEW_NAME = "jimu_report_preview_data";
    public static final String CREATE_FROM_MODEL_NAME = "jimu_report_create_from_model";
    public static final String CREATE_FROM_SQL_NAME = "jimu_report_create_from_sql";

    public static final String LIST_TITLE = "查询积木报表";
    public static final String GET_TITLE = "查看积木报表";
    public static final String PREVIEW_TITLE = "预览报表数据";
    public static final String CREATE_FROM_MODEL_TITLE = "从宽表创建报表";
    public static final String CREATE_FROM_SQL_TITLE = "用SQL创建报表";

    /** 工具返回给模型的最大字符数 */
    private static final int RESULT_MAX_CHARS = 6000;

    private static final String SYSTEM_PROMPT = """
            ## 积木报表
            平台已集成「积木报表」（JimuReport），你可以调用以下工具直接操作报表：
            - jimu_report_list：按关键字查询已有积木报表的编号、编码、名称
            - jimu_report_get：查看某张积木报表的详情、数据集 SQL 与字段
            - jimu_report_preview_data：预览某张积木报表的数据集数据（最多 20 行）
            - jimu_report_create_from_model：把建模宽表（宽表编号）构建成积木报表
            - jimu_report_create_from_sql：用一条只读 SELECT 查询构建积木报表
            使用要求：
            1. 用户要查看、分析或构建报表时，优先调用这些工具，不要编造报表编号、字段或数据
            2. 创建报表前确认用户已明确要求创建；已有报表优先查看，不要重复创建同名报表
            3. 工具返回的报表编号可用于后续查看与预览；创建成功后把报表名称、编码告知用户，并可提示在设计器中精修""";

    @Resource
    private JimuReportBuildService buildService;

    @Override
    public List<ToolCallback> getToolCallbacks(AiToolContext context) {
        List<ToolCallback> result = new ArrayList<>();
        result.add(buildCallback(context, LIST_NAME, LIST_TITLE,
                "查询积木报表列表（只读）。可按名称或编码关键字过滤，返回报表编号、编码、名称、说明与更新时间。查看或预览报表前可先用它定位报表编号。",
                schema("""
                        "keyword": { "type": "string", "description": "可选：按报表名称或编码模糊查询的关键字" }""", null),
                args -> JsonUtils.toJsonString(buildService.listReports(str(args.get("keyword"))))));
        result.add(buildCallback(context, GET_NAME, GET_TITLE,
                "查看某张积木报表的详情（只读）：包括报表基本信息、数据集 SQL 与字段（字段名与中文表头）。",
                schema("""
                        "reportId": { "type": "string", "description": "积木报表编号（jimu_report_list 返回的 id）" }""", new String[]{"reportId"}),
                args -> JsonUtils.toJsonString(buildService.getReport(requireStr(args, "reportId")))));
        result.add(buildCallback(context, PREVIEW_NAME, PREVIEW_TITLE,
                "预览某张积木报表的数据集数据（只读）：执行报表首个数据集的 SQL，最多返回 20 行，用于核对报表数据。",
                schema("""
                        "reportId": { "type": "string", "description": "积木报表编号" },
                        "limit": { "type": "integer", "description": "可选：返回行数，默认 10，最大 20" }""", new String[]{"reportId"}),
                args -> JsonUtils.toJsonString(buildService.previewData(requireStr(args, "reportId"), intVal(args.get("limit"))))));
        result.add(buildCallback(context, CREATE_FROM_MODEL_NAME, CREATE_FROM_MODEL_TITLE,
                "把建模宽表构建为积木报表（写操作）：发布模型已输出实体表时直接以实体表作为数据集基础表，否则用宽表编译后的 SQL 创建数据集，并生成标题、表头、数据行的积木报表。"
                        + "仅在用户明确要求创建/构建报表时调用；不传编码时自动生成。",
                schema("""
                        "modelId": { "type": "integer", "description": "建模宽表编号（模型 id）" },
                        "name": { "type": "string", "description": "可选：报表名称，默认「宽表名称+报表」" },
                        "code": { "type": "string", "description": "可选：报表编码（字母开头，字母数字下划线中划线，最长50），不传自动生成" },
                        "description": { "type": "string", "description": "可选：报表说明" }""", new String[]{"modelId"}),
                args -> createFromModel(context, args)));
        result.add(buildCallback(context, CREATE_FROM_SQL_NAME, CREATE_FROM_SQL_TITLE,
                "用一条只读 SELECT 查询构建积木报表（写操作）：按查询返回的字段自动创建数据集并生成表格报表。"
                        + "仅在用户明确要求创建报表时调用；SQL 必须是单条 SELECT/WITH 查询。",
                schema("""
                        "name": { "type": "string", "description": "报表名称（必填）" },
                        "sql": { "type": "string", "description": "只读查询 SQL（单条 SELECT 或 WITH）" },
                        "code": { "type": "string", "description": "可选：报表编码，不传自动生成" },
                        "description": { "type": "string", "description": "可选：报表说明" }""", new String[]{"name", "sql"}),
                args -> createFromSql(context, args)));
        return result;
    }

    @Override
    public String getSystemPrompt(AiToolContext context, List<ToolCallback> toolCallbacks) {
        if (toolCallbacks == null || toolCallbacks.isEmpty()) {
            return null;
        }
        return SYSTEM_PROMPT;
    }

    // ==================== 工具实现 ====================

    private String createFromModel(AiToolContext context, Map<String, Object> args) {
        Long modelId = longVal(args.get("modelId"));
        if (modelId == null) {
            throw new IllegalArgumentException("缺少宽表编号 modelId");
        }
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("modelId", modelId);
        if (StrUtil.isNotBlank(str(args.get("name")))) {
            req.put("name", str(args.get("name")));
        }
        if (StrUtil.isNotBlank(str(args.get("code")))) {
            req.put("code", str(args.get("code")));
        }
        if (StrUtil.isNotBlank(str(args.get("description")))) {
            req.put("description", str(args.get("description")));
        }
        Map<String, Object> result = buildService.buildFromModel(req, context.getUserId());
        return limitResult(JsonUtils.toJsonString(result));
    }

    private String createFromSql(AiToolContext context, Map<String, Object> args) {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("name", requireStr(args, "name"));
        req.put("sql", requireStr(args, "sql"));
        if (StrUtil.isNotBlank(str(args.get("code")))) {
            req.put("code", str(args.get("code")));
        }
        if (StrUtil.isNotBlank(str(args.get("description")))) {
            req.put("description", str(args.get("description")));
        }
        Map<String, Object> result = buildService.buildFromSql(req, context.getUserId());
        return limitResult(JsonUtils.toJsonString(result));
    }

    /**
     * 在会话租户上下文中执行；失败时把可读原因返回给模型，由模型向用户解释
     */
    private <T> T runInTenant(AiToolContext context, java.util.concurrent.Callable<T> action) {
        try {
            if (context.getTenantId() != null) {
                return TenantUtils.execute(context.getTenantId(), action);
            }
            return action.call();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    // ==================== 工具回调封装 ====================

    private ToolCallback buildCallback(AiToolContext context, String name, String title, String description,
                                       String inputSchema, Function<Map<String, Object>, String> handler) {
        context.getToolTitles().put(name, title);
        ToolDefinition definition = ToolDefinition.builder().name(name).description(description)
                .inputSchema(inputSchema).build();
        return new JimuReportToolCallback(definition, handler, context);
    }

    private static String schema(String properties, String[] required) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n  \"type\": \"object\",\n  \"properties\": {\n    ").append(properties).append("\n  }");
        if (required != null && required.length > 0) {
            sb.append(",\n  \"required\": [");
            for (int i = 0; i < required.length; i++) {
                if (i > 0) {
                    sb.append(", ");
                }
                sb.append("\"").append(required[i]).append("\"");
            }
            sb.append("]");
        }
        sb.append("\n}");
        return sb.toString();
    }

    /**
     * 工具回调：解析 JSON 入参 → 在会话租户中执行 → 返回字符串结果
     */
    private class JimuReportToolCallback implements ToolCallback {

        private final ToolDefinition definition;
        private final Function<Map<String, Object>, String> handler;
        private final AiToolContext context;

        JimuReportToolCallback(ToolDefinition definition, Function<Map<String, Object>, String> handler, AiToolContext context) {
            this.definition = definition;
            this.handler = handler;
            this.context = context;
        }

        @Override
        public ToolDefinition getToolDefinition() {
            return definition;
        }

        @Override
        public String call(String toolInput, ToolContext toolContext) {
            return call(toolInput);
        }

        @Override
        public String call(String toolInput) {
            Map<String, Object> args;
            try {
                args = StrUtil.isBlank(toolInput) ? Collections.emptyMap() : JsonUtils.parseMap(toolInput);
                if (args == null) {
                    args = Collections.emptyMap();
                }
            } catch (Exception e) {
                return "工具入参不是合法的 JSON 对象：" + e.getMessage();
            }
            final Map<String, Object> toolArgs = args;
            try {
                String result = runInTenant(context, () -> handler.apply(toolArgs));
                return limitResult(result);
            } catch (IllegalArgumentException e) {
                return "操作失败：" + StrUtil.blankToDefault(e.getMessage(), "参数不合法");
            } catch (Exception e) {
                log.warn("[call][积木报表工具({}) 执行失败]", definition.name(), e);
                return "操作失败：" + StrUtil.blankToDefault(e.getMessage(), e.getClass().getSimpleName());
            }
        }

    }

    private static String limitResult(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= RESULT_MAX_CHARS ? text : text.substring(0, RESULT_MAX_CHARS) + "…（结果过长已截断）";
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static String requireStr(Map<String, Object> args, String key) {
        String value = str(args.get(key));
        if (value.isEmpty()) {
            throw new IllegalArgumentException("缺少参数 " + key);
        }
        return value;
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

    private static Integer intVal(Object value) {
        Long v = longVal(value);
        return v == null ? null : v.intValue();
    }

}
