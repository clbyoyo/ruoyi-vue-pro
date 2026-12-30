package cn.iocoder.yudao.module.ai1.service.modeling;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.ai1.service.ontology.AiOntologyDatasourceService;
import com.fasterxml.jackson.core.type.TypeReference;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import static cn.iocoder.yudao.module.ai1.service.modeling.AiModelingSqlCompiler.asMap;
import static cn.iocoder.yudao.module.ai1.service.modeling.AiModelingSqlCompiler.asMapList;
import static cn.iocoder.yudao.module.ai1.service.modeling.AiModelingSqlCompiler.longVal;
import static cn.iocoder.yudao.module.ai1.service.modeling.AiModelingSqlCompiler.str;

/**
 * 建模画布 MCP 工具：把可视化建模的画布能力暴露为 MCP 工具，供 AI 建模与外部 MCP 客户端调用。
 *
 * 通过 {@link McpTool} 注解，由 MCP Server 自动扫描并注册为工具（与示例工具 ps_get_person_by_id 一致）。
 * 返回值统一为 JSON 字符串，结构为 {ok, message, ...}，便于 MCP 客户端解析。
 *
 * MCP 工具可能在无登录态、无租户上下文的 SSE 线程中执行，这里统一补齐默认租户，避免多租户拦截器取不到租户编号。
 *
 * @author yudao
 */
@Component
@Slf4j
public class ModelingMcpTools {

    /**
     * 默认租户编号：外部 MCP 调用未携带租户上下文时使用
     */
    private static final Long DEFAULT_TENANT_ID = 1L;

    @Resource
    private AiModelingService modelingService;
    @Resource
    private AiOntologyDatasourceService datasourceService;

    // ==================== 查询类工具 ====================

    @McpTool(name = "modeling_list_tables", description = "列出指定数据源下的全部数据表（返回 name、remark 等信息），用于建模前确认可用表")
    public String listTables(@McpToolParam(description = "数据源编号", required = true) Long datasourceId) {
        return inTenant(() -> doListTables(datasourceId));
    }

    @McpTool(name = "modeling_get_table_columns", description = "查询指定数据源中某张表的全部字段（返回 name、typeName、remark），用于建模前确认字段结构")
    public String getTableColumns(@McpToolParam(description = "数据源编号", required = true) Long datasourceId,
                                  @McpToolParam(description = "数据表名称", required = true) String tableName) {
        return inTenant(() -> doGetTableColumns(datasourceId, tableName));
    }

    // ==================== 校验 / 创建工具 ====================

    @McpTool(name = "modeling_validate_graph", description = "校验建模画布 IR（JSON：nodes/edges）是否合法，返回 errors 与 warnings；通过时 ok 为 true")
    public String validateGraph(@McpToolParam(description = "画布 IR JSON 字符串：{\"nodes\":[...],\"edges\":[...]}", required = true) String graphJson) {
        return inTenant(() -> doValidateGraph(graphJson));
    }

    @McpTool(name = "modeling_create_model", description = "调用建模画布创建模型草稿：传入模型名称、编码、数据库类型、数据源编号与画布 IR（nodes/edges），可选传入「线索思路」（模型对应的疑点线索思路详细说明）；校验通过后保存并返回模型信息")
    public String createModel(@McpToolParam(description = "模型名称", required = true) String name,
                              @McpToolParam(description = "模型编码，字母开头，2-64 位字母/数字/下划线/中划线；为空时自动生成", required = false) String code,
                              @McpToolParam(description = "数据库类型：mysql、postgresql、duckdb、oracle、dm；默认 mysql", required = false) String dialect,
                              @McpToolParam(description = "数据源编号：表节点未填写 datasourceId 时使用", required = false) Long datasourceId,
                              @McpToolParam(description = "画布 IR JSON 字符串：{\"nodes\":[...],\"edges\":[...]}", required = true) String graphJson,
                              @McpToolParam(description = "模型备注（可选）", required = false) String remark,
                              @McpToolParam(description = "线索思路：模型对应的疑点线索思路详细说明（可选）", required = false) String clueThought) {
        return inTenant(() -> doCreateModel(name, code, dialect, datasourceId, graphJson, remark, clueThought));
    }

    // ==================== 工具实现 ====================

    private String doListTables(Long datasourceId) {
        try {
            if (datasourceId == null) {
                return error("数据源编号不能为空");
            }
            List<Map<String, Object>> tables = datasourceService.tables(datasourceId);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", true);
            out.put("datasourceId", datasourceId);
            out.put("tables", tables == null ? new ArrayList<>() : tables);
            return JSONUtil.toJsonStr(out);
        } catch (Exception e) {
            log.warn("[listTables][数据源({}) 读取表清单失败]", datasourceId, e);
            return error("读取表清单失败：" + rootMessage(e));
        }
    }

    private String doGetTableColumns(Long datasourceId, String tableName) {
        try {
            if (datasourceId == null) {
                return error("数据源编号不能为空");
            }
            if (StrUtil.isBlank(tableName)) {
                return error("数据表名称不能为空");
            }
            List<Map<String, Object>> columns = datasourceService.columns(datasourceId, tableName.trim());
            List<Map<String, Object>> list = new ArrayList<>();
            if (columns != null) {
                for (Map<String, Object> c : columns) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("name", str(c.get("name")));
                    item.put("type", str(c.get("typeName") != null ? c.get("typeName") : c.get("type")));
                    item.put("remark", str(c.get("remark")));
                    list.add(item);
                }
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", true);
            out.put("datasourceId", datasourceId);
            out.put("tableName", tableName.trim());
            out.put("columns", list);
            return JSONUtil.toJsonStr(out);
        } catch (Exception e) {
            log.warn("[getTableColumns][数据源({}) 表({}) 读取字段失败]", datasourceId, tableName, e);
            return error("读取字段失败：" + rootMessage(e));
        }
    }

    private String doValidateGraph(String graphJson) {
        try {
            Map<String, Object> graph = parseGraph(graphJson);
            Map<String, Object> validation = modelingService.validateGraph(graph);
            return JSONUtil.toJsonStr(validation);
        } catch (Exception e) {
            log.warn("[validateGraph][画布 IR 解析失败]", e);
            return error("画布 IR JSON 解析失败：" + rootMessage(e));
        }
    }

    private String doCreateModel(String name, String code, String dialect, Long datasourceId, String graphJson, String remark, String clueThought) {
        try {
            if (StrUtil.isBlank(name)) {
                return error("模型名称不能为空");
            }
            Map<String, Object> graph = parseGraph(graphJson);
            // 补全表节点的数据源、字段与标题，保证画布打开即可用
            enrichTableNodes(graph, datasourceId);
            // 创建前先校验 IR；校验失败直接返回错误列表，不创建脏模型
            Map<String, Object> validation = modelingService.validateGraph(graph);
            if (!Boolean.TRUE.equals(validation.get("ok"))) {
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("ok", false);
                out.put("message", "画布校验未通过");
                out.put("errors", validation.get("errors"));
                return JSONUtil.toJsonStr(out);
            }
            Map<String, Object> req = new LinkedHashMap<>();
            req.put("name", name.trim());
            if (StrUtil.isNotBlank(code)) {
                req.put("code", code.trim());
            }
            req.put("dialect", StrUtil.blankToDefault(dialect, "mysql"));
            if (datasourceId != null) {
                req.put("datasourceId", datasourceId);
            }
            req.put("remark", StrUtil.nullToEmpty(remark));
            req.put("clueThought", StrUtil.nullToEmpty(clueThought));
            req.put("graph", graph);
            Map<String, Object> model = modelingService.saveModel(req);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", true);
            out.put("id", model.get("id"));
            out.put("name", model.get("name"));
            out.put("code", model.get("code"));
            out.put("status", model.get("status"));
            out.put("version", model.get("version"));
            out.put("dialect", model.get("dialect"));
            out.put("datasourceId", model.get("datasourceId"));
            out.put("clueThought", StrUtil.nullToEmpty(str(model.get("clueThought"))));
            out.put("nodeCount", model.get("nodeCount"));
            out.put("edgeCount", model.get("edgeCount"));
            out.put("warnings", validation.get("warnings"));
            return JSONUtil.toJsonStr(out);
        } catch (IllegalArgumentException e) {
            return error(e.getMessage());
        } catch (Exception e) {
            log.warn("[createModel][创建模型失败]", e);
            return error("创建模型失败：" + rootMessage(e));
        }
    }

    // ==================== 内部方法 ====================

    /**
     * 在租户上下文中执行：已有租户（HTTP 登录请求）直接执行，否则补齐默认租户（MCP SSE 线程）
     */
    private static <T> T inTenant(Callable<T> callable) {
        Long tenantId = TenantContextHolder.getTenantId();
        try {
            if (tenantId != null) {
                return callable.call();
            }
            return TenantUtils.execute(DEFAULT_TENANT_ID, callable);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * 解析画布 IR JSON 为 Map；格式错误时抛出 IllegalArgumentException
     */
    static Map<String, Object> parseGraph(String graphJson) {
        if (StrUtil.isBlank(graphJson)) {
            throw new IllegalArgumentException("画布 IR 不能为空");
        }
        try {
            Map<String, Object> graph = JsonUtils.parseObject(graphJson, new TypeReference<LinkedHashMap<String, Object>>() {
            });
            if (graph == null) {
                throw new IllegalArgumentException("画布 IR 不能为空");
            }
            if (!(graph.get("nodes") instanceof List)) {
                graph.put("nodes", new ArrayList<>());
            }
            if (!(graph.get("edges") instanceof List)) {
                graph.put("edges", new ArrayList<>());
            }
            return graph;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("画布 IR JSON 解析失败：" + rootMessage(e));
        }
    }

    /**
     * 补全表节点：datasourceId、label 与 columns（来自数据源真实字段）
     */
    private void enrichTableNodes(Map<String, Object> graph, Long defaultDatasourceId) {
        for (Map<String, Object> node : asMapList(graph.get("nodes"))) {
            if (!"table".equals(str(node.get("type")))) {
                continue;
            }
            Map<String, Object> data = asMap(node.get("data"));
            if (data == null) {
                data = new LinkedHashMap<>();
                node.put("data", data);
            }
            String tableName = str(data.get("tableName"));
            if (tableName.isEmpty()) {
                tableName = str(data.get("label"));
                data.put("tableName", tableName);
            }
            if (str(data.get("label")).isEmpty()) {
                data.put("label", tableName);
            }
            Long dsId = longVal(data.get("datasourceId"));
            if (dsId == null) {
                dsId = defaultDatasourceId;
                data.put("datasourceId", dsId);
            }
            if (dsId == null || tableName.isEmpty() || !asMapList(data.get("columns")).isEmpty()) {
                continue;
            }
            try {
                List<Map<String, Object>> cols = datasourceService.columns(dsId, tableName);
                List<Map<String, Object>> converted = new ArrayList<>();
                if (cols != null) {
                    for (Map<String, Object> c : cols) {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("name", str(c.get("name")));
                        m.put("type", str(c.get("typeName") != null ? c.get("typeName") : c.get("type")));
                        converted.add(m);
                    }
                }
                data.put("columns", converted);
            } catch (Exception e) {
                log.warn("[enrichTableNodes][数据源({}) 表({}) 补全字段失败：{}]", dsId, tableName, e.getMessage());
            }
        }
    }

    private static String error(String message) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", false);
        out.put("message", StrUtil.blankToDefault(message, "操作失败"));
        return JSONUtil.toJsonStr(out);
    }

    private static String rootMessage(Throwable e) {
        Throwable cur = e;
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
        }
        return StrUtil.blankToDefault(cur.getMessage(), cur.getClass().getSimpleName());
    }

}
