package cn.iocoder.yudao.module.ai1.service.modeling;

import java.util.Map;

/**
 * AI 建模 Service：根据所选数据表、模型思路、模型依据与 AI Agent 知识库生成画布 IR，并调用建模画布 MCP 创建模型草稿。
 *
 * @author yudao
 */
public interface AiModelingAiService {

    /**
     * AI 建模并创建模型草稿
     *
     * @param req 请求参数：name、code、dialect、datasourceId、tables、idea、basis、knowledgeBaseIds
     * @param userId 当前登录用户编号（用于知识库可用性校验与模型请求日志）
     * @return 创建结果：包含模型 id、name、code 等（由建模画布 MCP 工具返回）
     */
    Map<String, Object> aiCreateModel(Map<String, Object> req, Long userId);

    /**
     * AI 优化已有画布：基于当前画布 IR、模型信息与优化要求，输出优化后的画布 IR（不改业务口径与最终输出字段）
     *
     * @param req 请求参数：modelId、graph、dialect、datasourceId、suggestion
     * @param userId 当前登录用户编号
     * @return 优化结果：{ok, graph, optimizeSummary, tables, dialect}
     */
    Map<String, Object> aiOptimizeModel(Map<String, Object> req, Long userId);

    /**
     * AI 生成报表草稿：按宽表字段与用户需求生成报表的配置草稿（基本信息 + 字段/图表建议），不落库。
     *
     * @param req 请求参数：modelId、modelName、modelCode、columns（宽表输出字段）、requirement（用户需求）
     * @param userId 当前登录用户编号（用于模型请求日志）
     * @return 草稿：{name, code, type, description, chartType, fields:[{field,label,role}], summary}
     */
    Map<String, Object> generateReportDraft(Map<String, Object> req, Long userId);

}
