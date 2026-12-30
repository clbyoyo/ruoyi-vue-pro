package cn.iocoder.yudao.module.report.tool.jmreport;

import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.framework.test.core.ut.BaseMockitoUnitTest;
import cn.iocoder.yudao.module.ai1.tool.AiToolContext;
import cn.iocoder.yudao.module.report.service.jmreport.JimuReportBuildService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.springframework.ai.tool.ToolCallback;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link AiJimuReportToolProvider} 的单元测试类
 */
public class AiJimuReportToolProviderTest extends BaseMockitoUnitTest {

    @InjectMocks
    private AiJimuReportToolProvider provider;

    @Mock
    private JimuReportBuildService buildService;

    @AfterEach
    public void tearDown() {
        TenantContextHolder.clear();
    }

    private AiToolContext context() {
        return AiToolContext.builder().tenantId(1L).userId(7L).toolTitles(new HashMap<>()).build();
    }

    @Test
    public void test_getToolCallbacks() {
        AiToolContext context = context();
        List<ToolCallback> callbacks = provider.getToolCallbacks(context);

        assertEquals(5, callbacks.size());
        assertEquals(AiJimuReportToolProvider.LIST_NAME, callbacks.get(0).getToolDefinition().name());
        assertEquals(AiJimuReportToolProvider.GET_NAME, callbacks.get(1).getToolDefinition().name());
        assertEquals(AiJimuReportToolProvider.PREVIEW_NAME, callbacks.get(2).getToolDefinition().name());
        assertEquals(AiJimuReportToolProvider.CREATE_FROM_MODEL_NAME, callbacks.get(3).getToolDefinition().name());
        assertEquals(AiJimuReportToolProvider.CREATE_FROM_SQL_NAME, callbacks.get(4).getToolDefinition().name());
        // 工具展示标题已登记
        assertEquals(AiJimuReportToolProvider.LIST_TITLE, context.getToolTitles().get(AiJimuReportToolProvider.LIST_NAME));
        assertEquals(AiJimuReportToolProvider.CREATE_FROM_MODEL_TITLE,
                context.getToolTitles().get(AiJimuReportToolProvider.CREATE_FROM_MODEL_NAME));
        // 输入 schema 为合法 JSON 对象
        for (ToolCallback callback : callbacks) {
            String schema = callback.getToolDefinition().inputSchema();
            assertTrue(schema.contains("\"type\": \"object\""));
        }
        assertNotNull(provider.getSystemPrompt(context, callbacks));
    }

    @Test
    public void test_createFromModel_runsInSessionTenant() {
        when(buildService.buildFromModel(any(), eq(7L))).thenAnswer(invocation -> {
            // 工具回调内部应已切到会话租户
            assertEquals(1L, TenantContextHolder.getTenantId());
            Map<String, Object> result = new HashMap<>();
            result.put("id", "1001");
            return result;
        });
        AiToolContext context = context();
        ToolCallback callback = provider.getToolCallbacks(context).get(3);

        String result = callback.call("{\"modelId\":84,\"name\":\"验收报表\"}");

        assertTrue(result.contains("1001"));
        verify(buildService).buildFromModel(any(), eq(7L));
        // 调用结束后租户上下文恢复
        assertEquals(null, TenantContextHolder.getTenantId());
    }

    @Test
    public void test_createFromModel_businessErrorReturnedToModel() {
        when(buildService.buildFromModel(any(), eq(7L))).thenThrow(new IllegalArgumentException("报表编码已存在"));
        ToolCallback callback = provider.getToolCallbacks(context()).get(3);

        String result = callback.call("{\"modelId\":84}");

        assertEquals("操作失败：报表编码已存在", result);
    }

    @Test
    public void test_list_missingRequiredArg() {
        ToolCallback callback = provider.getToolCallbacks(context()).get(1);

        String result = callback.call("{}");

        assertEquals("操作失败：缺少参数 reportId", result);
    }

    @Test
    public void test_workflowLikeContextWithoutTenant() {
        // 未传租户时直接在当前线程执行
        AtomicReference<Object> captured = new AtomicReference<>();
        when(buildService.listReports(any())).thenAnswer(invocation -> {
            captured.set(TenantContextHolder.getTenantId());
            return List.of();
        });
        ToolCallback callback = provider.getToolCallbacks(AiToolContext.builder()
                .userId(7L).toolTitles(new HashMap<>()).build()).get(0);

        String result = callback.call("{\"keyword\":\"宽表\"}");

        assertEquals("[]", result);
        assertEquals(null, captured.get());
    }

}
