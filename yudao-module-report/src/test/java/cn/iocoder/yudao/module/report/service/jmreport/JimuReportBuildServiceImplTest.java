package cn.iocoder.yudao.module.report.service.jmreport;

import cn.iocoder.yudao.framework.test.core.ut.BaseMockitoUnitTest;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@link JimuReportBuildServiceImpl} 参数内联相关单元测试
 */
public class JimuReportBuildServiceImplTest extends BaseMockitoUnitTest {

    @Test
    public void test_inlineParams_basic() {
        String sql = "SELECT * FROM t WHERE status = ? AND name = ? AND id > ?";
        String result = JimuReportBuildServiceImpl.inlineParams(sql, List.of(0, "O'Neil", 12));
        assertEquals("SELECT * FROM t WHERE status = 0 AND name = 'O''Neil' AND id > 12", result);
    }

    @Test
    public void test_inlineParams_skipLiteralsAndComments() {
        String sql = "SELECT '?' AS q, `a?b`, \"c?d\" FROM t /* ? */ WHERE x = ? -- tail ?\n AND y = ?";
        String result = JimuReportBuildServiceImpl.inlineParams(sql, Arrays.asList("v", null));
        assertEquals("SELECT '?' AS q, `a?b`, \"c?d\" FROM t /* ? */ WHERE x = 'v' -- tail ?\n AND y = NULL", result);
    }

    @Test
    public void test_inlineParams_noParams() {
        assertEquals("SELECT 1", JimuReportBuildServiceImpl.inlineParams("SELECT 1", Collections.emptyList()));
        // 无参数但 SQL 带占位符时报错，避免生成无法执行的数据集
        assertThrows(IllegalArgumentException.class,
                () -> JimuReportBuildServiceImpl.inlineParams("SELECT * FROM t WHERE id = ?", Collections.emptyList()));
    }

    @Test
    public void test_inlineParams_countMismatch() {
        assertThrows(IllegalArgumentException.class,
                () -> JimuReportBuildServiceImpl.inlineParams("SELECT * FROM t WHERE a = ? AND b = ?", List.of(1)));
        assertThrows(IllegalArgumentException.class,
                () -> JimuReportBuildServiceImpl.inlineParams("SELECT * FROM t WHERE a = ?", List.of(1, 2)));
    }

    @Test
    public void test_sqlLiteral_types() {
        assertEquals("NULL", JimuReportBuildServiceImpl.sqlLiteral(null));
        assertEquals("1", JimuReportBuildServiceImpl.sqlLiteral(true));
        assertEquals("0", JimuReportBuildServiceImpl.sqlLiteral(false));
        assertEquals("3.14", JimuReportBuildServiceImpl.sqlLiteral(3.14));
        assertEquals("'a\\\\b''c'", JimuReportBuildServiceImpl.sqlLiteral("a\\b'c"));
    }

    @Test
    public void test_mysqlSessionUrl_appendSessionVariables() {
        String url = "jdbc:mysql://127.0.0.1:3306/jdgt_zy?useUnicode=true&characterEncoding=utf8";
        String result = JimuReportBuildServiceImpl.mysqlSessionUrl(url);
        assertEquals(url + "&sessionVariables=tmp_table_size=1073741824,max_heap_table_size=1073741824,"
                + "join_buffer_size=16777216,sort_buffer_size=16777216", result);
        // 无查询参数时以 ? 连接
        assertEquals("jdbc:mysql://127.0.0.1:3306/jdgt_zy?sessionVariables=tmp_table_size=1073741824,"
                        + "max_heap_table_size=1073741824,join_buffer_size=16777216,sort_buffer_size=16777216",
                JimuReportBuildServiceImpl.mysqlSessionUrl("jdbc:mysql://127.0.0.1:3306/jdgt_zy"));
    }

    @Test
    public void test_mysqlSessionUrl_keepExistingOrNonMysql() {
        String withVars = "jdbc:mysql://127.0.0.1:3306/jdgt_zy?sessionVariables=sql_mode='ANSI'";
        assertEquals(withVars, JimuReportBuildServiceImpl.mysqlSessionUrl(withVars));
        String pg = "jdbc:postgresql://127.0.0.1:5432/demo";
        assertEquals(pg, JimuReportBuildServiceImpl.mysqlSessionUrl(pg));
        assertEquals("", JimuReportBuildServiceImpl.mysqlSessionUrl(""));
    }

    @Test
    public void test_bindingName_lowercaseAsciiLetters() {
        // 积木报表 SQL 数据集列名统一小写：投标人A → 投标人a
        assertEquals("投标人a", JimuReportBuildServiceImpl.bindingName("投标人A"));
        assertEquals("b中标率", JimuReportBuildServiceImpl.bindingName("B中标率"));
        assertEquals("a总投标标段数", JimuReportBuildServiceImpl.bindingName("A总投标标段数"));
        // 纯中文、纯小写保持不变
        assertEquals("相遇标段数", JimuReportBuildServiceImpl.bindingName("相遇标段数"));
        assertEquals("amount", JimuReportBuildServiceImpl.bindingName("amount"));
        assertEquals(null, JimuReportBuildServiceImpl.bindingName(null));
    }

    // ==================== 实体表作为数据集基础表 ====================

    private static Map<String, Object> graph(boolean entityTable, String entityTableName, String label) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("label", label);
        data.put("entityTable", entityTable);
        if (entityTableName != null) {
            data.put("entityTableName", entityTableName);
        }
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", "p_out");
        project.put("type", "project");
        project.put("data", data);
        return Map.of("nodes", List.of(project), "edges", List.of());
    }

    @Test
    public void test_resolveEntityTableName_publishedGraph() {
        Map<String, Object> model = new LinkedHashMap<>();
        // 发布版本已输出实体表
        model.put("publishedGraph", graph(true, "疑似经典围标配对清单", "疑似经典围标配对清单"));
        // 草稿画布未开启时优先取发布版本
        model.put("graph", graph(false, "", "草稿输出"));
        assertEquals("疑似经典围标配对清单", JimuReportBuildServiceImpl.resolveEntityTableName(model));
    }

    @Test
    public void test_resolveEntityTableName_defaultNameAndDisabled() {
        Map<String, Object> model = new LinkedHashMap<>();
        // 未指定实体表名时取组件名称
        model.put("publishedGraph", graph(true, null, "拆分结果输出"));
        assertEquals("拆分结果输出", JimuReportBuildServiceImpl.resolveEntityTableName(model));
        // 未开启生成实体表
        model.put("publishedGraph", graph(false, "t_any", "拆分结果输出"));
        assertEquals("", JimuReportBuildServiceImpl.resolveEntityTableName(model));
        // 无发布版本时回退草稿画布
        model.remove("publishedGraph");
        model.put("graph", graph(true, " t_entity ", "输出"));
        assertEquals("t_entity", JimuReportBuildServiceImpl.resolveEntityTableName(model));
    }

    @Test
    public void test_resolveEntityTableName_ignoreNonOutputNode() {
        Map<String, Object> midData = new LinkedHashMap<>();
        midData.put("label", "中间输出");
        midData.put("entityTable", true);
        Map<String, Object> mid = new LinkedHashMap<>();
        mid.put("id", "p_mid");
        mid.put("type", "project");
        mid.put("data", midData);
        Map<String, Object> outData = new LinkedHashMap<>();
        outData.put("label", "最终输出");
        outData.put("entityTable", false);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", "p_out");
        out.put("type", "project");
        out.put("data", outData);
        Map<String, Object> model = new LinkedHashMap<>();
        // p_mid 有出边不是输出节点，实体表配置不生效
        model.put("publishedGraph", Map.of("nodes", List.of(mid, out),
                "edges", List.of(Map.of("source", "p_mid", "target", "p_out"))));
        assertEquals("", JimuReportBuildServiceImpl.resolveEntityTableName(model));
        assertEquals("", JimuReportBuildServiceImpl.resolveEntityTableName(null));
    }

    @Test
    public void test_splitTableRef_and_quoteIdentifier() {
        assertEquals(List.of("db", "t_entity"), JimuReportBuildServiceImpl.splitTableRef("`db`.`t_entity`"));
        assertEquals(List.of("db", "疑似围标"), JimuReportBuildServiceImpl.splitTableRef("db.疑似围标"));
        assertEquals(List.of("疑似围标"), JimuReportBuildServiceImpl.splitTableRef(" [疑似围标] "));
        assertEquals(List.of(), JimuReportBuildServiceImpl.splitTableRef("  "));
        assertEquals("`t_entity`", JimuReportBuildServiceImpl.quoteIdentifier("`", "t_entity"));
        assertEquals("[t_entity]", JimuReportBuildServiceImpl.quoteIdentifier("[", "t_entity"));
        assertEquals("\"t_entity\"", JimuReportBuildServiceImpl.quoteIdentifier("\"", "t_entity"));
        assertEquals("t_entity", JimuReportBuildServiceImpl.quoteIdentifier("", "t_entity"));
    }

}
