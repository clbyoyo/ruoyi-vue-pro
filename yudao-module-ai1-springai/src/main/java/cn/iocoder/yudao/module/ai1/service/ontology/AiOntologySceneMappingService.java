package cn.iocoder.yudao.module.ai1.service.ontology;

import java.util.List;
import java.util.Map;

/**
 * 本体场景数据映射接入 Service（一期试点：财务监督场景 + qy_fin 数据源）
 *
 * <p>把关系库表映射为本体实例：映射配置 → 字段映射自动派生 → 试跑质量预览 →
 * 全量/增量抽取（按水位字段）→ 实例幂等 upsert + 关系三元组 → 抽取日志与质量报告。</p>
 *
 * @author yudao
 */
public interface AiOntologySceneMappingService {

    /** 映射配置列表（含来源表、水位、上次抽取状态） */
    List<Map<String, Object>> list(Long ontologyId);

    /** 映射配置详情 */
    Map<String, Object> get(Long id);

    /** 新增 / 编辑映射配置（自动派生字段映射） */
    Map<String, Object> save(Map<String, Object> req);

    /** 删除映射配置（逻辑删除） */
    Boolean delete(Long id);

    /** 映射配置辅助选项：数据源、对象类型与已映射情况 */
    Map<String, Object> options(Long ontologyId);

    /** 数据源表清单 */
    List<Map<String, Object>> tables(Long datasourceId);

    /** 指定表字段清单 */
    List<Map<String, Object>> columns(Long datasourceId, String table);

    /** 测试映射配置：连通性、总行数、编码缺失、样例数据 */
    Map<String, Object> test(Map<String, Object> req);

    /** 试跑（DRY_RUN）：不落库，输出质量预览与预计新增/更新数量 */
    Map<String, Object> dryRun(Map<String, Object> req);

    /** 执行抽取（FULL / INCREMENTAL） */
    Map<String, Object> extract(Map<String, Object> req);

    /** 抽取日志（含质量报告） */
    List<Map<String, Object>> logs(Long ontologyId, Long mappingId, Integer limit);

    /** 一键识别：按对象类型的 source_table 自动匹配数据源表并生成映射（如 qy_fin 的 dzfk_*） */
    Map<String, Object> init(Map<String, Object> req);
}
