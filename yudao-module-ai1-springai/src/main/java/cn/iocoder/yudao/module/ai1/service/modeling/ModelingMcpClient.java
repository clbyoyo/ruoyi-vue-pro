package cn.iocoder.yudao.module.ai1.service.modeling;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import com.fasterxml.jackson.core.type.TypeReference;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientSseClientTransport;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 建模画布 MCP 客户端：AI 建模通过 MCP 协议调用本服务的建模画布 MCP 工具（SSE 端点 /sse）创建模型。
 *
 * - 复用长连接客户端，初始化后缓存；调用异常时销毁，下次调用重新建连
 * - MCP 调用失败（如端口未就绪、连接中断）时回退为直接调用同一个 {@link ModelingMcpTools} 工具实现，保证建模不中断
 *
 * @author yudao
 */
@Component
@Slf4j
public class ModelingMcpClient {

    /**
     * 建模画布 MCP 工具：创建模型
     */
    public static final String TOOL_CREATE_MODEL = "modeling_create_model";

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration INITIALIZATION_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);

    @Value("${server.port:48080}")
    private int serverPort;
    @Value("${spring.ai.mcp.server.sse-endpoint:/sse}")
    private String sseEndpoint;
    @Resource
    private ModelingMcpTools localTools;

    /**
     * 缓存的 MCP 客户端；为 null 或未初始化时重新创建
     */
    private volatile McpSyncClient client;
    private final Object lock = new Object();

    /**
     * 调用建模画布 MCP 工具 modeling_create_model 创建模型草稿
     *
     * @return 工具结果 Map：{ok, id, name, code, ...}；via 标识本次调用方式（mcp / local-fallback）
     */
    public Map<String, Object> createModel(String name, String code, String dialect, Long datasourceId,
                                           String graphJson, String remark, String clueThought) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("name", name);
        args.put("code", StrUtil.nullToEmpty(code));
        args.put("dialect", StrUtil.blankToDefault(dialect, "mysql"));
        if (datasourceId != null) {
            args.put("datasourceId", datasourceId);
        }
        args.put("graphJson", graphJson);
        args.put("remark", StrUtil.nullToEmpty(remark));
        args.put("clueThought", StrUtil.nullToEmpty(clueThought));
        try {
            Map<String, Object> result = callTool(TOOL_CREATE_MODEL, args);
            result.put("via", "mcp");
            return result;
        } catch (Exception e) {
            log.warn("[createModel][通过 MCP 调用建模画布工具失败，回退本地工具实现] err={}", e.toString());
            Map<String, Object> result = parseResult(localTools.createModel(name, code, dialect, datasourceId, graphJson, remark, clueThought));
            result.put("via", "local-fallback");
            return result;
        }
    }

    /**
     * 通过 MCP 协议调用指定工具，返回解析后的 JSON 结果；传输或解析失败时抛出异常
     */
    public Map<String, Object> callTool(String toolName, Map<String, Object> args) {
        McpSyncClient current = getClient();
        McpSchema.CallToolResult result;
        try {
            synchronized (current) {
                result = current.callTool(McpSchema.CallToolRequest.builder().name(toolName).arguments(args).build());
            }
        } catch (Exception e) {
            // 连接类异常：销毁客户端，下次调用重建
            resetClient(current);
            throw e;
        }
        String text = extractText(result);
        if (Boolean.TRUE.equals(result.isError())) {
            throw new IllegalStateException("MCP 工具(" + toolName + ")调用失败：" + StrUtil.maxLength(text, 300));
        }
        return parseResult(text);
    }

    // ==================== 客户端管理 ====================

    private McpSyncClient getClient() {
        McpSyncClient current = client;
        if (current != null && current.isInitialized()) {
            return current;
        }
        synchronized (lock) {
            if (client != null && client.isInitialized()) {
                return client;
            }
            closeQuietly(client);
            String baseUri = "http://127.0.0.1:" + serverPort;
            String endpoint = StrUtil.blankToDefault(sseEndpoint, "/sse");
            if (!endpoint.startsWith("/")) {
                endpoint = "/" + endpoint;
            }
            McpClientTransport transport = HttpClientSseClientTransport.builder(baseUri)
                    .sseEndpoint(endpoint)
                    .connectTimeout(CONNECT_TIMEOUT)
                    .build();
            McpSyncClient created = McpClient.sync(transport)
                    .requestTimeout(REQUEST_TIMEOUT)
                    .initializationTimeout(INITIALIZATION_TIMEOUT)
                    .build();
            created.initialize();
            client = created;
            return created;
        }
    }

    private void resetClient(McpSyncClient failed) {
        synchronized (lock) {
            if (client == failed) {
                client = null;
            }
        }
        closeQuietly(failed);
    }

    private static void closeQuietly(McpSyncClient c) {
        if (c == null) {
            return;
        }
        try {
            c.closeGracefully();
        } catch (Exception e) {
            log.warn("[closeQuietly][MCP 客户端关闭失败] err={}", e.toString());
        }
    }

    @PreDestroy
    public void destroy() {
        synchronized (lock) {
            closeQuietly(client);
            client = null;
        }
    }

    // ==================== 结果解析 ====================

    private static String extractText(McpSchema.CallToolResult result) {
        if (result == null || result.content() == null) {
            return "";
        }
        List<McpSchema.Content> contents = result.content();
        StringBuilder sb = new StringBuilder();
        for (McpSchema.Content content : contents) {
            if (content instanceof McpSchema.TextContent tc && tc.text() != null) {
                sb.append(tc.text());
            }
        }
        return sb.toString();
    }

    private static Map<String, Object> parseResult(String text) {
        if (StrUtil.isBlank(text)) {
            return new LinkedHashMap<>();
        }
        Map<String, Object> map = JsonUtils.parseObjectQuietly(text, new TypeReference<LinkedHashMap<String, Object>>() {
        });
        if (map == null) {
            throw new IllegalStateException("建模画布 MCP 工具返回的不是合法 JSON：" + StrUtil.maxLength(text, 200));
        }
        return map;
    }

}
