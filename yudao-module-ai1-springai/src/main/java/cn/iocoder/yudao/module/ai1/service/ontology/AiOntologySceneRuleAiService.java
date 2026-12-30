package cn.iocoder.yudao.module.ai1.service.ontology;

import java.util.Map;

/**
 * 监督规则库 - AI 从知识库提取规则 Service
 *
 * 支持从本地知识库 / IMA 知识库中读取（检索）材料，交给对话模型按八要素提取可执行监督规则，
 * 并支持将勾选的规则批量导入规则库。
 *
 * @author yudao
 */
public interface AiOntologySceneRuleAiService {

    /**
     * 从知识库提取监督规则（仅生成预览，不落库）
     *
     * @param req 请求参数：ontologyId、knowledgeIds、query（提取方向，可空）、modelId（可空）、
     *            maxCount（最多生成条数）、topK（每个知识库参考片段数）、userId（当前用户）
     * @return 提取结果：模型信息、材料统计、规则列表（含校验结果与来源）
     */
    Map<String, Object> extractRules(Map<String, Object> req);

    /**
     * 将 AI 提取（或人工编辑后）的规则批量导入规则库
     *
     * @param req 请求参数：ontologyId、rules（规则列表）
     * @return 导入结果：成功/失败数量与明细
     */
    Map<String, Object> saveRules(Map<String, Object> req);

}
