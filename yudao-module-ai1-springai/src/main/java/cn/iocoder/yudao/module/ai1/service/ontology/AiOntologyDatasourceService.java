package cn.iocoder.yudao.module.ai1.service.ontology;

import java.util.List;
import java.util.Map;

/**
 * AI 本体 - 数据管理（多类型 JDBC 连接配置）Service
 *
 * <p>配置存于 ai1_ontology_datasource，连接按需通过 DriverManager 建立，
 * 不注册为 Spring 动态数据源，避免影响主库事务与租户上下文。</p>
 *
 * @author yudao
 */
public interface AiOntologyDatasourceService {

    /** 支持的数据库类型、驱动类、默认端口与 JDBC URL 模板 */
    List<Map<String, Object>> types();

    /** 配置列表（密码不返回） */
    List<Map<String, Object>> list();

    /** 配置详情（密码脱敏） */
    Map<String, Object> get(Long id);

    /** 新增 / 更新配置 */
    Map<String, Object> save(Map<String, Object> req);

    /** 逻辑删除配置 */
    Boolean delete(Long id);

    /** 测试连接：支持按 id 使用已存配置，或直接用表单参数测试 */
    Map<String, Object> test(Map<String, Object> req);

    /** 列出数据源中的表 / 视图 */
    List<Map<String, Object>> tables(Long id);

    /** 列出指定表的字段 */
    List<Map<String, Object>> columns(Long id, String table);

    /** 预览指定表前 N 行（只读） */
    Map<String, Object> preview(Long id, String table, int limit);

    /**
     * 按配置编号建立一条 JDBC 连接，供 UReport2 内置数据源使用
     *
     * <p>密码从配置表读取后解密，不经过任何接口；连接由调用方负责关闭。</p>
     *
     * @param id 数据源配置编号
     * @return 已建立的数据库连接
     */
    java.sql.Connection connection(Long id);

    /**
     * 读取建模所需的元数据（一次连接完成，供 AI 辅助建模使用）
     *
     * <p>tableNames 为空时返回全库表清单（含字段数、主键、外键数）；
     * 非空时只返回指定表的摘要与字段明细（含外键指向），用于生成草案。</p>
     *
     * @param id         数据源配置编号
     * @param tableNames 指定表名，可为空
     * @return {config, tableCount, tables, columns}
     */
    Map<String, Object> metadata(Long id, List<String> tableNames);
}
