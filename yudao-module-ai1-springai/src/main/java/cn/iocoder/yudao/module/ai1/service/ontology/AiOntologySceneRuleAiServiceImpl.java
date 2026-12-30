package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.convert.Convert;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.ai1.controller.admin.knowledge.vo.chunk.AiKnowledgeChunkSearchRespVO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.knowledge.AiKnowledgeChunkDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.knowledge.AiKnowledgeDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.knowledge.AiKnowledgeDocumentDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.model.AiModelDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyLinkTypeDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyObjectTypeDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyPropertyDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyRuleDO;
import cn.iocoder.yudao.module.ai1.dal.mysql.knowledge.AiKnowledgeChunkMapper;
import cn.iocoder.yudao.module.ai1.dal.mysql.ontology.AiOntologyLinkTypeMapper;
import cn.iocoder.yudao.module.ai1.dal.mysql.ontology.AiOntologyMapper;
import cn.iocoder.yudao.module.ai1.dal.mysql.ontology.AiOntologyObjectTypeMapper;
import cn.iocoder.yudao.module.ai1.dal.mysql.ontology.AiOntologyPropertyMapper;
import cn.iocoder.yudao.module.ai1.dal.mysql.ontology.AiOntologyRuleMapper;
import cn.iocoder.yudao.module.ai1.enums.knowledge.AiKnowledgeSourceEnum;
import cn.iocoder.yudao.module.ai1.enums.model.AiModelTypeEnum;
import cn.iocoder.yudao.module.ai1.enums.model.AiPlatformEnum;
import cn.iocoder.yudao.module.ai1.service.knowledge.AiKnowledgeDocumentService;
import cn.iocoder.yudao.module.ai1.service.knowledge.AiKnowledgeService;
import cn.iocoder.yudao.module.ai1.service.knowledge.search.AiKnowledgeSearchService;
import cn.iocoder.yudao.module.ai1.service.knowledge.search.bo.AiKnowledgeChunkSearchReqBO;
import cn.iocoder.yudao.module.ai1.service.model.AiModelService;
import cn.iocoder.yudao.module.ai1.util.AiChatUtils;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.ai1.enums.ErrorCodeConstants.*;

/**
 * 监督规则库 - AI 从知识库提取规则 Service 实现
 *
 * <p>流程：选择知识库（本地 / IMA）→ 读取或检索材料片段 → 按本体对象类型 / 属性 / 算子 schema 组装提示词 →
 * 调用对话模型 → 解析 JSON 并逐条校验（算子、类型、关系、必填参数、属性编码、查重）→ 返回可导入的规则草案。</p>
 *
 * @author yudao
 */
@Service
@Slf4j
public class AiOntologySceneRuleAiServiceImpl implements AiOntologySceneRuleAiService {

    /** 支持的算子（与可视化规则编辑器保持一致） */
    private static final Set<String> VALID_OPS = new LinkedHashSet<>(Arrays.asList(
            "DUP_IN_SCOPE", "ARITH_SERIES", "SUM_EXCEED", "FLAG", "NUM_COMPARE",
            "FIELD_NOT_EQUAL", "RELATION_EXISTS", "DATE_WITHIN", "LEVEL_BELOW"));

    private static final int DEFAULT_MAX_COUNT = 8;
    private static final int MAX_COUNT = 20;
    private static final int DEFAULT_TOP_K = 8;
    private static final int MAX_TOP_K = 30;
    private static final int MAX_CHUNK_CHARS = 900;
    private static final int MAX_ONTOLOGY_CHARS = 6000;
    private static final int MAX_CONTEXT_CHARS = 16000;
    /** IMA 知识库无法通读全部内容，检索语句需简短（实测多词长句易零命中），未指定方向或零命中时用该通用词兜底 */
    private static final String DEFAULT_IMA_QUERY = "管理";
    private static final String FALLBACK_IMA_QUERY = "管理";

    @Resource
    private AiKnowledgeService knowledgeService;
    @Resource
    private AiKnowledgeSearchService knowledgeSearchService;
    @Resource
    private AiKnowledgeDocumentService knowledgeDocumentService;
    @Resource
    private AiKnowledgeChunkMapper knowledgeChunkMapper;
    @Resource
    private AiOntologySceneService sceneService;
    @Resource
    private AiOntologyRuleMapper ruleMapper;
    @Resource
    private AiOntologyMapper ontologyMapper;
    @Resource
    private AiOntologyObjectTypeMapper objectTypeMapper;
    @Resource
    private AiOntologyPropertyMapper propertyMapper;
    @Resource
    private AiOntologyLinkTypeMapper linkTypeMapper;
    @Resource
    private AiModelService modelService;

    // ==================== 从知识库提取规则 ====================

    @Override
    public Map<String, Object> extractRules(Map<String, Object> req) {
        Long ontologyId = parseLong(req.get("ontologyId"));
        if (ontologyId == null) {
            ontologyId = 100L;
        }
        List<Long> knowledgeIds = parseLongList(req.get("knowledgeIds"));
        boolean includeOntology = parseBool(req.get("includeOntology"));
        if (knowledgeIds.isEmpty() && !includeOntology) {
            throw exception(ONTOLOGY_RULE_AI_NO_KNOWLEDGE);
        }
        Long userId = parseLong(req.get("userId"));
        List<AiKnowledgeDO> knowledges = knowledgeIds.isEmpty() ? Collections.emptyList()
                : knowledgeService.getUsableKnowledgeList(knowledgeIds, userId);
        if (!knowledgeIds.isEmpty() && CollUtil.isEmpty(knowledges) && !includeOntology) {
            throw exception(ONTOLOGY_RULE_AI_NO_KNOWLEDGE);
        }
        String query = StrUtil.trimToEmpty(parseString(req.get("query")));
        int topK = clamp(parseInt(req.get("topK"), DEFAULT_TOP_K), 3, MAX_TOP_K);
        int maxCount = clamp(parseInt(req.get("maxCount"), DEFAULT_MAX_COUNT), 1, MAX_COUNT);
        Long modelId = parseLong(req.get("modelId"));

        // 1. 读取提取材料：本体建模内容（可选，置顶防止被知识库长文挤出上下文）+ 知识库分段
        List<Material> materials = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        OntologyMaterial ontologyMaterial = includeOntology ? collectOntologyMaterial(ontologyId) : null;
        if (ontologyMaterial != null) {
            materials.add(new Material(null, "本体建模", "本体建模·" + ontologyMaterial.name,
                    truncate(ontologyMaterial.text, MAX_ONTOLOGY_CHARS)));
        } else if (includeOntology) {
            warnings.add("当前本体尚未初始化对象类型（本体建模为空），已忽略本体建模内容");
        }
        if (!knowledgeIds.isEmpty() && CollUtil.isEmpty(knowledges)) {
            warnings.add("所选知识库均不可用，已忽略知识库材料");
        }
        for (AiKnowledgeDO knowledge : knowledges) {
            if (AiKnowledgeSourceEnum.isIma(knowledge.getSourceType())) {
                collectImaMaterials(knowledge, query, topK, materials, warnings);
            } else {
                collectLocalMaterials(knowledge, query, topK, materials);
            }
        }
        if (materials.isEmpty()) {
            throw exception(ONTOLOGY_RULE_AI_NO_MATERIAL);
        }

        // 2. 约束上下文长度：片段截断 + 总字数上限
        String materialText = buildMaterialText(materials);

        // 3. 规则编辑器元数据 + 已有规则（用于提示词约束与结果校验）
        Map<String, Object> meta = sceneService.ruleMeta(ontologyId);
        List<AiOntologyRuleDO> existingRules = ruleMapper.selectListByOntologyId(ontologyId);
        String systemPrompt = buildSystemPrompt(meta, existingRules, maxCount, query, ontologyMaterial != null);
        String userPrompt = buildUserPrompt(materialText, query, maxCount, ontologyMaterial != null);

        // 4. 选择模型并调用
        AiModelDO model = resolveModel(modelId);
        String answer;
        try {
            ChatModel chatModel = modelService.getChatModel(model.getId());
            ChatOptions options = AiChatUtils.buildChatOptions(
                    AiPlatformEnum.validatePlatform(model.getPlatform()),
                    model.getModel(), 0.2, model.getMaxOutputTokens());
            List<Message> messages = List.of(new SystemMessage(systemPrompt), new UserMessage(userPrompt));
            ChatResponse response = chatModel.call(new Prompt(messages, options));
            answer = AiChatUtils.getChatResponseContent(response);
        } catch (RuntimeException ex) {
            log.warn("[extractRules][ontologyId={} modelId={} 调用模型失败]", ontologyId, model.getId(), ex);
            throw exception(ONTOLOGY_RULE_AI_FAILED,
                    StrUtil.maxLength(StrUtil.blankToDefault(ex.getMessage(), ex.getClass().getSimpleName()), 160));
        }
        if (StrUtil.isBlank(answer)) {
            throw exception(ONTOLOGY_RULE_AI_FAILED, "模型返回为空");
        }

        // 5. 解析、校验、查重
        List<Map<String, Object>> items = parseAndValidate(answer, meta, existingRules);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("ontologyId", ontologyId);
        resp.put("modelId", model.getId());
        resp.put("modelName", model.getName());
        resp.put("model", model.getModel());
        resp.put("knowledgeCount", knowledges.size());
        resp.put("knowledgeIds", knowledges.stream().map(AiKnowledgeDO::getId).collect(Collectors.toList()));
        resp.put("ontologyIncluded", ontologyMaterial != null);
        if (ontologyMaterial != null) {
            resp.put("ontologyName", ontologyMaterial.name);
            resp.put("ontologyObjectTypeCount", ontologyMaterial.typeCount);
            resp.put("ontologyPropertyCount", ontologyMaterial.propertyCount);
            resp.put("ontologyLinkCount", ontologyMaterial.linkCount);
        }
        resp.put("chunkCount", materials.size());
        resp.put("query", query);
        resp.put("items", items);
        resp.put("totalCount", items.size());
        resp.put("validCount", items.stream().filter(x -> Boolean.TRUE.equals(x.get("valid"))).count());
        resp.put("invalidCount", items.stream().filter(x -> !Boolean.TRUE.equals(x.get("valid"))).count());
        resp.put("warnings", warnings);
        return resp;
    }

    // ==================== 本体建模内容 ====================

    /**
     * 读取已初始化的本体建模内容（对象类型、属性、关系及其业务说明 / 来源表字段），组装为提取材料。
     *
     * @return 本体尚未建模（无对象类型）时返回 null
     */
    private OntologyMaterial collectOntologyMaterial(Long ontologyId) {
        List<AiOntologyObjectTypeDO> types = objectTypeMapper.selectListByOntologyId(ontologyId);
        if (CollUtil.isEmpty(types)) {
            return null;
        }
        AiOntologyDO ontology = ontologyMapper.selectById(ontologyId);
        List<AiOntologyLinkTypeDO> links = linkTypeMapper.selectListByOntologyId(ontologyId);
        Map<Long, List<AiOntologyPropertyDO>> propMap = propertyMapper.selectListByOntologyId(ontologyId).stream()
                .filter(p -> p.getObjectTypeId() != null)
                .collect(Collectors.groupingBy(AiOntologyPropertyDO::getObjectTypeId, LinkedHashMap::new, Collectors.toList()));
        Map<Long, String> typeNames = new LinkedHashMap<>();
        for (AiOntologyObjectTypeDO t : types) {
            typeNames.put(t.getId(), StrUtil.blankToDefault(t.getName(), t.getCode()));
        }
        int propertyCount = propMap.values().stream().mapToInt(List::size).sum();
        int linkCount = links == null ? 0 : links.size();

        String ontologyName = ontology != null ? StrUtil.blankToDefault(ontology.getName(), "本体") : "本体";
        StringBuilder sb = new StringBuilder();
        sb.append("以下为已初始化的本体建模内容，请结合其中对象类型的业务含义、属性（含说明、来源表字段）与关系，"
                + "提取可通过这些对象 / 属性 / 关系数据判别或校验的监督规则；规则表达式中的对象类型、属性编码、关系类型必须取自本建模内容。\n");
        sb.append("本体名称：").append(ontologyName);
        if (ontology != null) {
            if (StrUtil.isNotBlank(ontology.getCode())) {
                sb.append("；编码：").append(ontology.getCode());
            }
            if (StrUtil.isNotBlank(ontology.getDomain())) {
                sb.append("；业务域：").append(ontology.getDomain());
            }
            if (StrUtil.isNotBlank(ontology.getDescription())) {
                sb.append("；说明：").append(ontology.getDescription());
            }
        }
        sb.append("\n\n对象类型（").append(types.size()).append(" 个）：\n");
        for (AiOntologyObjectTypeDO t : types) {
            List<AiOntologyPropertyDO> props = propMap.getOrDefault(t.getId(), Collections.emptyList());
            sb.append("- ").append(StrUtil.blankToDefault(t.getName(), t.getCode()))
                    .append("（").append(t.getCode()).append("）");
            if (StrUtil.isNotBlank(t.getDescription())) {
                sb.append("：").append(t.getDescription());
            }
            if (StrUtil.isNotBlank(t.getSourceTable())) {
                sb.append("；来源表 ").append(t.getSourceTable());
            }
            if (StrUtil.isNotBlank(t.getPrimaryPropertyCode())) {
                sb.append("；主标识属性 ").append(t.getPrimaryPropertyCode());
            }
            sb.append("\n  属性：");
            List<String> fields = new ArrayList<>();
            for (AiOntologyPropertyDO p : props) {
                StringBuilder f = new StringBuilder();
                f.append(p.getCode()).append("(").append(StrUtil.blankToDefault(p.getName(), p.getCode()));
                if (StrUtil.isNotBlank(p.getDataType())) {
                    f.append("，").append(p.getDataType());
                }
                if (StrUtil.isNotBlank(p.getSourceColumn())
                        && !String.valueOf(p.getSourceColumn()).equals(p.getCode())) {
                    f.append("，来源字段 ").append(p.getSourceColumn());
                }
                if (StrUtil.isNotBlank(p.getDescription())) {
                    f.append("，").append(p.getDescription());
                }
                if (p.getRefObjectTypeId() != null && typeNames.containsKey(p.getRefObjectTypeId())) {
                    f.append("，引用 ").append(typeNames.get(p.getRefObjectTypeId()));
                }
                if (Boolean.TRUE.equals(p.getRequired())) {
                    f.append("，必填");
                }
                f.append(")");
                fields.add(f.toString());
            }
            sb.append(CollUtil.isEmpty(fields) ? "（无）" : CollUtil.join(fields, "；")).append("\n");
            if (sb.length() > MAX_ONTOLOGY_CHARS) {
                sb.append("……（其余对象类型因长度限制省略，计数仍按完整建模统计）\n");
                break;
            }
        }
        if (CollUtil.isNotEmpty(links) && sb.length() <= MAX_ONTOLOGY_CHARS + 1500) {
            sb.append("\n关系类型（").append(linkCount).append(" 个）：\n");
            for (AiOntologyLinkTypeDO l : links) {
                String src = typeNames.getOrDefault(l.getSourceObjectTypeId(), String.valueOf(l.getSourceObjectTypeId()));
                String tgt = typeNames.getOrDefault(l.getTargetObjectTypeId(), String.valueOf(l.getTargetObjectTypeId()));
                sb.append("- ").append(StrUtil.blankToDefault(l.getName(), l.getCode()))
                        .append("（").append(l.getCode()).append("）：")
                        .append(src).append(" → ").append(tgt);
                if (StrUtil.isNotBlank(l.getCardinality())) {
                    sb.append("，基数 ").append(l.getCardinality());
                }
                if (StrUtil.isNotBlank(l.getDescription())) {
                    sb.append("；").append(l.getDescription());
                }
                sb.append("\n");
                if (sb.length() > MAX_ONTOLOGY_CHARS + 2000) {
                    break;
                }
            }
        }
        return new OntologyMaterial(ontologyName, types.size(), propertyCount, linkCount, sb.toString());
    }

    // ==================== 材料收集 ====================

    /**
     * 本地知识库：直接读取分段。指定提取方向时，优先取命中关键词的分段；未指定时按文档顺序均匀抽样。
     */
    private void collectLocalMaterials(AiKnowledgeDO knowledge, String query, int topK, List<Material> materials) {
        List<AiKnowledgeChunkDO> chunks = knowledgeChunkMapper.selectListByKnowledgeId(knowledge.getId());
        if (CollUtil.isEmpty(chunks)) {
            return;
        }
        Map<Long, AiKnowledgeDocumentDO> documentMap = knowledgeDocumentService.getKnowledgeDocumentMap(
                chunks.stream().map(AiKnowledgeChunkDO::getDocumentId).filter(Objects::nonNull)
                        .collect(Collectors.toSet()));
        List<String> terms = splitTerms(query);
        List<AiKnowledgeChunkDO> picked = new ArrayList<>();
        Set<Long> pickedIds = new HashSet<>();
        // 指定提取方向时：命中关键词的分段优先，按命中数从高到低
        if (!terms.isEmpty()) {
            List<AiKnowledgeChunkDO> matched = new ArrayList<>();
            for (AiKnowledgeChunkDO chunk : chunks) {
                if (scoreContent(chunk.getContent(), terms) > 0) {
                    matched.add(chunk);
                }
            }
            matched.sort((a, b) -> Integer.compare(scoreContent(b.getContent(), terms), scoreContent(a.getContent(), terms)));
            for (AiKnowledgeChunkDO chunk : matched) {
                if (picked.size() >= topK) {
                    break;
                }
                picked.add(chunk);
                pickedIds.add(chunk.getId());
            }
        }
        // 未指定方向或命中不足时：其余分段按文档顺序均匀补足，保证材料覆盖各个文档
        if (picked.size() < topK) {
            final Set<Long> pickedSnapshot = pickedIds;
            List<AiKnowledgeChunkDO> rest = chunks.stream()
                    .filter(c -> !pickedSnapshot.contains(c.getId())).collect(Collectors.toList());
            picked.addAll(pickEvenly(rest, topK - picked.size()));
        }
        for (AiKnowledgeChunkDO chunk : picked) {
            AiKnowledgeDocumentDO doc = documentMap.get(chunk.getDocumentId());
            String docName = doc != null && StrUtil.isNotBlank(doc.getName()) ? doc.getName() : ("分段 #" + chunk.getId());
            materials.add(new Material(knowledge.getId(), knowledge.getName(), docName,
                    truncate(StrUtil.nullToEmpty(chunk.getContent()), MAX_CHUNK_CHARS)));
        }
    }

    /**
     * IMA 知识库：调用统一检索接口（内部转发 IMA OpenAPI）取回命中片段
     */
    private void collectImaMaterials(AiKnowledgeDO knowledge, String query, int topK,
                                     List<Material> materials, List<String> warnings) {
        String q = StrUtil.isNotBlank(query) ? query : DEFAULT_IMA_QUERY;
        List<AiKnowledgeChunkSearchRespVO.Item> items = searchIma(knowledge, q, topK, warnings);
        // 按提取方向零命中时，用通用检索词兜底并给出提示，避免用户反复换词
        if (CollUtil.isEmpty(items) && !FALLBACK_IMA_QUERY.equals(q)) {
            items = searchIma(knowledge, FALLBACK_IMA_QUERY, topK, warnings);
            if (CollUtil.isNotEmpty(items)) {
                warnings.add("IMA 知识库「" + knowledge.getName() + "」按提取方向「" + q
                        + "」未检索到内容，已改用通用检索词「" + FALLBACK_IMA_QUERY + "」取回 " + items.size() + " 条片段");
            }
        }
        if (CollUtil.isEmpty(items)) {
            return;
        }
        for (AiKnowledgeChunkSearchRespVO.Item item : items) {
            if (StrUtil.isBlank(item.getContent())) {
                continue;
            }
            String docName = StrUtil.blankToDefault(item.getDocumentName(), "IMA 片段 #" + item.getChunkId());
            materials.add(new Material(knowledge.getId(), knowledge.getName(), docName,
                    truncate(item.getContent(), MAX_CHUNK_CHARS)));
        }
    }

    /**
     * 检索单个 IMA 知识库；失败时记录告警并返回空列表
     */
    private List<AiKnowledgeChunkSearchRespVO.Item> searchIma(AiKnowledgeDO knowledge, String query, int topK,
                                                              List<String> warnings) {
        try {
            AiKnowledgeChunkSearchRespVO resp = knowledgeSearchService.searchKnowledgeChunk(
                    new AiKnowledgeChunkSearchReqBO().setKnowledgeId(knowledge.getId()).setContent(query)
                            .setSearchConfig(new AiKnowledgeDO.SearchConfig().setTopK(topK)));
            return resp == null || resp.getList() == null ? Collections.emptyList() : resp.getList();
        } catch (RuntimeException ex) {
            log.warn("[extractRules][IMA 知识库({}) 检索失败]", knowledge.getId(), ex);
            warnings.add("IMA 知识库「" + knowledge.getName() + "」检索失败，已跳过："
                    + StrUtil.maxLength(StrUtil.blankToDefault(ex.getMessage(), "接口异常"), 80));
            return Collections.emptyList();
        }
    }

    private static int scoreContent(String content, List<String> terms) {
        if (StrUtil.isBlank(content)) {
            return 0;
        }
        int score = 0;
        for (String term : terms) {
            if (content.contains(term)) {
                score++;
            }
        }
        return score;
    }

    private static List<String> splitTerms(String query) {
        if (StrUtil.isBlank(query)) {
            return Collections.emptyList();
        }
        return Arrays.stream(query.split("[\\s,，、;；/]+"))
                .map(String::trim).filter(s -> !s.isEmpty() && s.length() >= 2)
                .distinct().collect(Collectors.toList());
    }

    private static List<AiKnowledgeChunkDO> pickEvenly(List<AiKnowledgeChunkDO> chunks, int count) {
        if (chunks.size() <= count) {
            return new ArrayList<>(chunks);
        }
        List<AiKnowledgeChunkDO> picked = new ArrayList<>(count);
        double step = (double) chunks.size() / count;
        for (int i = 0; i < count; i++) {
            int idx = Math.min(chunks.size() - 1, (int) Math.floor(i * step));
            picked.add(chunks.get(idx));
        }
        return picked;
    }

    private static String buildMaterialText(List<Material> materials) {
        StringBuilder sb = new StringBuilder();
        int index = 0;
        for (Material m : materials) {
            String title = StrUtil.isNotBlank(m.docName) ? m.docName : m.knowledgeName;
            String block = "【材料 " + (++index) + "｜来源：" + title + "】\n" + m.content + "\n\n";
            if (sb.length() + block.length() > MAX_CONTEXT_CHARS) {
                break;
            }
            sb.append(block);
        }
        return sb.toString();
    }

    // ==================== 提示词 ====================

    @SuppressWarnings("unchecked")
    private String buildSystemPrompt(Map<String, Object> meta, List<AiOntologyRuleDO> existingRules,
                                     int maxCount, String query, boolean withOntology) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是一名资深的监督业务专家（纪检监察 / 招标采购 / 财务监督），同时熟悉形式化规则建模。\n");
        sb.append("你的任务是根据给定的知识库材料");
        if (withOntology) {
            sb.append("与已初始化的本体建模内容（对象类型、属性、关系）");
        }
        sb.append("，提取可以直接落入「可视化监督规则编辑器」并执行的可执行监督规则。\n\n");

        sb.append("## 每条规则字段（八要素）\n");
        sb.append("- name：规则名称（具体、可判别，不超过 40 字）\n");
        sb.append("- category：规则分类（优先从已有分类中选择；都不合适时可用 4-8 字的新分类）\n");
        sb.append("- riskLevel：风险等级，只能取「高」「中」「低」之一\n");
        sb.append("- legalBasis：法规依据（必须来源于材料，注明法规/文件名称与条款，如《招标投标法实施条例》第四十条）\n");
        sb.append("- suggestion：处置建议（一句话，不超过 60 字）\n");
        sb.append("- expression：形式化表达式（JSON 对象，op 只能取下方算子之一）\n");
        sb.append("- sources：该规则所依据的材料来源标题数组（只能取材料中【来源：xxx】出现的标题）\n\n");

        sb.append("## 可用算子（expression 的 op 只能取以下之一，参数名与类型必须遵守）\n");
        Object opsObj = meta.get("operators");
        if (opsObj instanceof List) {
            for (Map<String, Object> op : (List<Map<String, Object>>) opsObj) {
                sb.append("- ").append(op.get("code")).append("（").append(op.get("label")).append("）：")
                        .append(op.get("description")).append("。参数：");
                List<String> parts = new ArrayList<>();
                Object fieldsObj = op.get("fields");
                if (fieldsObj instanceof List) {
                    for (Map<String, Object> f : (List<Map<String, Object>>) fieldsObj) {
                        StringBuilder p = new StringBuilder(String.valueOf(f.get("key")));
                        if ("type".equals(f.get("key"))) {
                            p.append("（对象类型编码）");
                        } else if ("link".equals(f.get("key"))) {
                            p.append("（关系类型编码）");
                        } else if ("field".equals(f.get("kind"))) {
                            p.append("（属性编码）");
                        } else if ("fields".equals(f.get("kind"))) {
                            p.append("（属性编码数组）");
                        }
                        if (f.get("target") != null && StrUtil.isNotBlank(String.valueOf(f.get("target")))) {
                            p.append("@{").append(f.get("target")).append("}");
                        }
                        if (f.get("default") != null) {
                            p.append("，默认").append(f.get("default"));
                        }
                        if (f.get("options") instanceof List && !((List<?>) f.get("options")).isEmpty()) {
                            p.append("，可选").append(f.get("options"));
                        }
                        if (Boolean.TRUE.equals(f.get("required"))) {
                            p.append("（必填）");
                        }
                        parts.add(p.toString());
                    }
                }
                sb.append(CollUtil.join(parts, "；")).append("\n");
            }
        }
        sb.append("说明：\n");
        sb.append("1. 只有参数标注「必填」的必须填写；type（对象类型）和 link（关系类型）只有在算子要求时才填；\n");
        sb.append("2. field/fields 类型的参数必须使用下方「对象类型与属性」中该对象类型已有的属性编码，不得自造字段；\n");
        sb.append("3. FLAG 的 expect 表示命中值，即规则描述的情形发生时该布尔字段的取值（如“未审批”字段为 false 时 expect 为 false）；\n");
        sb.append("4. 优先选用能直接表达材料中违规情形的算子；材料中的情形无法精确对应时，选择语义最接近的对象类型、属性与算子做合理映射，不要编造不存在的编码；\n");
        sb.append("5. 请尽量多提取；只有材料完全不含可监督的违规情形、管理要求或风险点时，才输出空数组；\n");
        sb.append("6. legalBasis 与 suggestion 的内容优先依据知识库材料原文；若本次材料仅包含本体建模内容（无知识库法规文本），"
                + "可依据该业务领域现行有效的法律法规填写 legalBasis，并注明法规 / 文件名称与条款；\n");
        sb.append("7. 若材料包含「本体建模内容」，请结合其中对象类型、属性（含来源表字段与说明）、关系及其业务含义，"
                + "构思能够通过这些对象 / 属性 / 关系的数据判别、比对、校验的监督规则，sources 填「本体建模·<本体名称>」或具体材料来源标题。\n\n");

        sb.append("## 对象类型与属性（编码(名称)）\n");
        Object propsObj = meta.get("properties");
        if (propsObj instanceof Map) {
            for (Map.Entry<String, Object> e : ((Map<String, Object>) propsObj).entrySet()) {
                List<String> fields = new ArrayList<>();
                if (e.getValue() instanceof List) {
                    for (Map<String, Object> p : (List<Map<String, Object>>) e.getValue()) {
                        fields.add(p.get("code") + "(" + p.get("name") + ")");
                    }
                }
                sb.append("- ").append(e.getKey()).append("：").append(CollUtil.join(fields, "，")).append("\n");
            }
        }
        sb.append("\n## 关系类型\n");
        Object linksObj = meta.get("linkTypes");
        if (linksObj instanceof List) {
            List<String> links = new ArrayList<>();
            for (Map<String, Object> l : (List<Map<String, Object>>) linksObj) {
                links.add(l.get("code") + "(" + l.get("name") + ")");
            }
            sb.append(CollUtil.join(links, "，")).append("\n");
        }
        sb.append("\n## 已有分类\n");
        Object cats = meta.get("categories");
        if (cats instanceof List && !((List<?>) cats).isEmpty()) {
            sb.append(CollUtil.join((List<?>) cats, "、")).append("\n");
        } else {
            sb.append("（暂无，可自拟简短分类）\n");
        }
        sb.append("\n## 已有规则（禁止重复或近似生成）\n");
        if (CollUtil.isEmpty(existingRules)) {
            sb.append("（暂无）\n");
        } else {
            for (AiOntologyRuleDO r : existingRules) {
                sb.append("- ").append(StrUtil.nullToEmpty(r.getRuleCode())).append(" ")
                        .append(StrUtil.nullToEmpty(r.getName())).append("\n");
            }
        }

        sb.append("\n## 输出要求\n");
        sb.append("1. 只输出一个 JSON 对象，不要 markdown 代码块，不要任何解释文字：\n");
        sb.append("{\"rules\":[{\"name\":\"...\",\"category\":\"...\",\"riskLevel\":\"高\",\"legalBasis\":\"...\",")
                .append("\"suggestion\":\"...\",\"expression\":{...},\"sources\":[\"材料来源标题\"]}]}\n");
        sb.append("2. 最多输出 ").append(maxCount).append(" 条规则；每条 expression 必须是合法 JSON 对象且包含 op；\n");
        sb.append("3. 不要生成与已有规则重复或换汤不换药的规则；请尽量提取，只有材料完全不含可监督的违规情形、管理要求或风险点时，才输出 {\"rules\":[]}。\n");
        if (StrUtil.isNotBlank(query)) {
            sb.append("4. 本次提取方向：").append(query).append("，优先提取与该方向相关的规则。\n");
        }
        return sb.toString();
    }

    private String buildUserPrompt(String materialText, String query, int maxCount, boolean withOntology) {
        StringBuilder sb = new StringBuilder();
        sb.append("请从以下提取材料（");
        sb.append(withOntology ? "知识库材料与本体建模内容" : "知识库材料");
        sb.append("）中提取最多 ").append(maxCount).append(" 条可执行监督规则。");
        if (StrUtil.isNotBlank(query)) {
            sb.append("提取方向：").append(query).append("。");
        }
        sb.append("\n法规依据优先来自知识库材料原文（仅提供本体建模内容时，可引用该业务领域现行有效法规并注明名称与条款）；"
                + "expression 只能使用系统提示中给定的算子、对象类型、属性编码与关系类型。\n");
        sb.append("只输出 JSON。\n\n===== 提取材料开始 =====\n");
        sb.append(materialText);
        sb.append("===== 提取材料结束 =====");
        return sb.toString();
    }

    // ==================== 解析与校验 ====================

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> parseAndValidate(String answer, Map<String, Object> meta,
                                                       List<AiOntologyRuleDO> existingRules) {
        JsonNode root = parseAiJson(answer);
        JsonNode rulesNode = null;
        if (root != null) {
            if (root.isArray()) {
                rulesNode = root;
            } else if (root.path("rules").isArray()) {
                rulesNode = root.path("rules");
            } else if (root.path("items").isArray()) {
                rulesNode = root.path("items");
            } else if (root.path("data").isArray()) {
                rulesNode = root.path("data");
            }
        }
        if (rulesNode == null) {
            log.warn("[extractRules][AI 返回无法解析为规则数组] answer={}", StrUtil.maxLength(answer, 800));
            throw exception(ONTOLOGY_RULE_AI_FAILED, "模型返回内容无法解析为规则 JSON 数组");
        }

        RuleValidationContext vc = buildValidationContext(meta);

        // 已有规则：名称集合与表达式签名（去掉 evidence 后比较）
        Set<String> existingNames = new LinkedHashSet<>();
        Map<String, String> existingSignatures = new LinkedHashMap<>();
        for (AiOntologyRuleDO r : existingRules) {
            if (StrUtil.isNotBlank(r.getName())) {
                existingNames.add(normalizeName(r.getName()));
            }
            String sig = expressionSignature(r.getExpression());
            if (sig != null) {
                existingSignatures.putIfAbsent(sig, StrUtil.nullToEmpty(r.getRuleCode()) + " " + StrUtil.nullToEmpty(r.getName()));
            }
        }

        Set<String> batchNames = new HashSet<>();
        Set<String> batchSignatures = new HashSet<>();
        List<Map<String, Object>> items = new ArrayList<>();
        int idx = 0;
        for (JsonNode node : rulesNode) {
            if (!node.isObject()) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            List<String> errors = new ArrayList<>();

            String name = StrUtil.trimToEmpty(textOf(node, "name"));
            if (name.isEmpty()) {
                name = StrUtil.trimToEmpty(textOf(node, "title"));
            }
            if (name.isEmpty()) {
                errors.add("缺少规则名称");
            } else if (name.length() > 60) {
                name = name.substring(0, 60);
            }
            String category = StrUtil.trimToEmpty(textOf(node, "category"));
            if (category.isEmpty()) {
                category = "AI提取";
            } else if (category.length() > 20) {
                category = category.substring(0, 20);
            }
            String riskLevel = normalizeRiskLevel(textOf(node, "riskLevel"));
            String legalBasis = StrUtil.trimToEmpty(textOf(node, "legalBasis"));
            String suggestion = StrUtil.trimToEmpty(textOf(node, "suggestion"));

            // 名称查重
            if (!name.isEmpty()) {
                String norm = normalizeName(name);
                if (existingNames.contains(norm)) {
                    errors.add("与已有规则名称重复");
                } else if (!batchNames.add(norm)) {
                    errors.add("与本次提取的其他规则名称重复");
                }
            }

            // 表达式解析与校验
            JsonNode exprNode = node.path("expression");
            JSONObject expr = null;
            if (exprNode.isMissingNode() || exprNode.isNull()) {
                errors.add("缺少形式化表达式 expression");
            } else if (exprNode.isTextual()) {
                String text = stripCodeFence(exprNode.asText());
                if (!JSONUtil.isTypeJSONObject(text)) {
                    errors.add("expression 不是合法的 JSON 对象");
                } else {
                    expr = JSONUtil.parseObj(text);
                }
            } else if (exprNode.isObject()) {
                try {
                    expr = JSONUtil.parseObj(exprNode.toString());
                } catch (RuntimeException ex) {
                    errors.add("expression 不是合法的 JSON 对象");
                }
            } else {
                errors.add("expression 必须是 JSON 对象");
            }
            String signature = null;
            if (expr != null) {
                validateExpression(expr, vc, errors);
                signature = signatureOf(expr);
                if (signature != null) {
                    String existing = existingSignatures.get(signature);
                    if (existing != null) {
                        errors.add("与已有规则「" + existing + "」表达式重复");
                    } else if (!batchSignatures.add(signature)) {
                        errors.add("与本次提取的其他规则表达式重复");
                    }
                }
            }

            // 来源：只保留材料中出现的文档标题 / 知识库名
            List<String> sources = new ArrayList<>();
            JsonNode sourcesNode = node.path("sources");
            if (sourcesNode.isArray()) {
                for (JsonNode s : sourcesNode) {
                    String v = StrUtil.trimToEmpty(s.asText(""));
                    if (!v.isEmpty() && !sources.contains(v)) {
                        sources.add(StrUtil.maxLength(v, 80));
                    }
                }
            }

            item.put("key", "r" + (idx++));
            item.put("name", name.isEmpty() ? "未命名规则" : name);
            item.put("category", category);
            item.put("riskLevel", riskLevel);
            item.put("legalBasis", legalBasis);
            item.put("suggestion", suggestion);
            item.put("expression", expr != null ? expr : new LinkedHashMap<>());
            item.put("expressionText", expr != null ? expr.toStringPretty() : "");
            item.put("op", expr != null ? StrUtil.nullToEmpty(expr.getStr("op")) : "");
            item.put("sources", sources);
            item.put("valid", errors.isEmpty());
            item.put("errors", errors);
            items.add(item);
            if (items.size() >= 40) {
                break;
            }
        }
        return items;
    }

    /** 校验上下文：从 ruleMeta 提取的对象类型/属性/关系/算子参数定义 */
    private static class RuleValidationContext {
        Map<String, Set<String>> propsByType = new LinkedHashMap<>();
        Set<String> allProps = new LinkedHashSet<>();
        Set<String> linkCodes = new LinkedHashSet<>();
        Map<String, Map<String, Object>> opSchemas = new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    private static RuleValidationContext buildValidationContext(Map<String, Object> meta) {
        RuleValidationContext vc = new RuleValidationContext();
        Object propsObj = meta.get("properties");
        if (propsObj instanceof Map) {
            for (Map.Entry<String, Object> e : ((Map<String, Object>) propsObj).entrySet()) {
                Set<String> codes = new LinkedHashSet<>();
                if (e.getValue() instanceof List) {
                    for (Map<String, Object> p : (List<Map<String, Object>>) e.getValue()) {
                        if (p.get("code") != null) {
                            codes.add(String.valueOf(p.get("code")));
                        }
                    }
                }
                vc.propsByType.put(e.getKey(), codes);
                vc.allProps.addAll(codes);
            }
        }
        Object linksObj = meta.get("linkTypes");
        if (linksObj instanceof List) {
            for (Map<String, Object> l : (List<Map<String, Object>>) linksObj) {
                if (l.get("code") != null) {
                    vc.linkCodes.add(String.valueOf(l.get("code")));
                }
            }
        }
        Object opsObj = meta.get("operators");
        if (opsObj instanceof List) {
            for (Map<String, Object> op : (List<Map<String, Object>>) opsObj) {
                vc.opSchemas.put(String.valueOf(op.get("code")), op);
            }
        }
        return vc;
    }

    @SuppressWarnings("unchecked")
    private void validateExpression(JSONObject expr, RuleValidationContext vc, List<String> errors) {
        Map<String, Map<String, Object>> opSchemas = vc.opSchemas;
        Map<String, Set<String>> propsByType = vc.propsByType;
        Set<String> allProps = vc.allProps;
        Set<String> linkCodes = vc.linkCodes;
        String op = StrUtil.trimToEmpty(expr.getStr("op"));
        if (op.isEmpty()) {
            errors.add("expression 缺少 op");
            return;
        }
        if (!VALID_OPS.contains(op)) {
            errors.add("不支持的算子：" + op);
            return;
        }
        Map<String, Object> schema = opSchemas.get(op);
        if (schema == null) {
            errors.add("算子缺少参数定义：" + op);
            return;
        }
        String type = StrUtil.trimToEmpty(expr.getStr("type"));
        if (!type.isEmpty() && !propsByType.containsKey(type)) {
            errors.add("对象类型不存在：" + type);
            type = "";
        }
        String link = StrUtil.trimToEmpty(expr.getStr("link"));
        if (!link.isEmpty() && !linkCodes.contains(link)) {
            errors.add("关系类型不存在：" + link);
        }
        Set<String> typeProps = type.isEmpty() ? Collections.emptySet() : propsByType.getOrDefault(type, Collections.emptySet());

        Object fieldsObj = schema.get("fields");
        if (!(fieldsObj instanceof List)) {
            return;
        }
        for (Map<String, Object> f : (List<Map<String, Object>>) fieldsObj) {
            String key = String.valueOf(f.get("key"));
            String label = String.valueOf(f.get("label"));
            String kind = String.valueOf(f.get("kind"));
            String path = StrUtil.blankToDefault(StrUtil.trimToEmpty(castStr(f.get("target"))), key);
            Object val = getByPath(expr, path);
            if (isEmptyValue(val)) {
                if (Boolean.TRUE.equals(f.get("required"))) {
                    errors.add("缺少必填参数「" + label + "」");
                }
                continue;
            }
            if ("select".equals(kind) && f.get("options") instanceof List) {
                List<?> options = (List<?>) f.get("options");
                String v = StrUtil.trim(String.valueOf(val));
                boolean ok = options.stream().anyMatch(o -> v.equals(String.valueOf(o).trim()));
                if (!ok) {
                    errors.add("参数「" + label + "」取值不在允许范围：" + v);
                }
            } else if ("field".equals(kind)) {
                String code = String.valueOf(val).trim();
                if (!allProps.contains(code)) {
                    errors.add("字段「" + code + "」不在本体属性中（" + label + "）");
                } else if (!type.isEmpty() && !"evidence".equals(key) && !typeProps.contains(code)) {
                    errors.add("字段「" + code + "」不属于对象类型 " + type + "（" + label + "）");
                }
            } else if ("fields".equals(kind)) {
                for (String code : toStringList(val)) {
                    if (!allProps.contains(code)) {
                        errors.add("字段「" + code + "」不在本体属性中（" + label + "）");
                    } else if (!type.isEmpty() && !"evidence".equals(key) && !typeProps.contains(code)) {
                        errors.add("字段「" + code + "」不属于对象类型 " + type + "（" + label + "）");
                    }
                }
            }
        }
    }

    // ==================== 批量导入 ====================

    @Override
    @SuppressWarnings("unchecked")
    public Map<String, Object> saveRules(Map<String, Object> req) {
        Long ontologyId = parseLong(req.get("ontologyId"));
        if (ontologyId == null) {
            ontologyId = 100L;
        }
        Object rulesObj = req.get("rules");
        if (!(rulesObj instanceof List) || CollUtil.isEmpty((List<?>) rulesObj)) {
            throw exception(ONTOLOGY_RULE_AI_RULES_EMPTY);
        }
        List<Map<String, Object>> rules = (List<Map<String, Object>>) rulesObj;
        RuleValidationContext vc = buildValidationContext(sceneService.ruleMeta(ontologyId));
        List<Map<String, Object>> created = new ArrayList<>();
        List<Map<String, Object>> failed = new ArrayList<>();
        for (Map<String, Object> rule : rules) {
            String name = StrUtil.blankToDefault(parseString(rule.get("name")), "未命名规则");
            try {
                // 1. 表达式校验：与提取阶段保持一致，防止绕过前端写入不合规规则
                Object expr = rule.get("expression");
                String exprText = expr instanceof String ? stripCodeFence((String) expr) : JSONUtil.toJsonStr(expr);
                JSONObject exprObj;
                try {
                    exprObj = JSONUtil.parseObj(exprText);
                } catch (RuntimeException ex) {
                    throw new IllegalArgumentException("expression 不是合法的 JSON 对象");
                }
                List<String> errors = new ArrayList<>();
                validateExpression(exprObj, vc, errors);
                if (!errors.isEmpty()) {
                    throw new IllegalArgumentException(CollUtil.join(errors, "；"));
                }
                // 2. 保存规则（编号自动生成）
                Map<String, Object> saveReq = new LinkedHashMap<>();
                saveReq.put("ontologyId", ontologyId);
                saveReq.put("name", name);
                saveReq.put("category", parseString(rule.get("category")));
                saveReq.put("riskLevel", normalizeRiskLevel(parseString(rule.get("riskLevel"))));
                saveReq.put("legalBasis", parseString(rule.get("legalBasis")));
                saveReq.put("suggestion", parseString(rule.get("suggestion")));
                saveReq.put("enabled", rule.get("enabled") == null ? Boolean.TRUE : rule.get("enabled"));
                saveReq.put("expression", exprText);
                saveReq.put("description", "AI 从知识库提取生成");
                Map<String, Object> res = sceneService.ruleSave(saveReq);
                Map<String, Object> c = new LinkedHashMap<>();
                c.put("id", res.get("id"));
                c.put("ruleCode", res.get("ruleCode"));
                c.put("name", name);
                created.add(c);
            } catch (RuntimeException ex) {
                log.warn("[saveRules][ontologyId={} 规则({}) 导入失败]", ontologyId, name, ex);
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("name", name);
                f.put("error", StrUtil.maxLength(StrUtil.blankToDefault(ex.getMessage(), "导入失败"), 160));
                failed.add(f);
            }
        }
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("total", rules.size());
        resp.put("createdCount", created.size());
        resp.put("failedCount", failed.size());
        resp.put("created", created);
        resp.put("failed", failed);
        return resp;
    }

    // ==================== 通用工具 ====================

    private AiModelDO resolveModel(Long modelId) {
        try {
            return modelId != null ? modelService.validateChatModel(null, modelId)
                    : modelService.getRequiredDefaultModel(AiModelTypeEnum.CHAT.getType());
        } catch (RuntimeException ex) {
            log.info("[resolveModel][未找到可用对话模型 modelId={}] {}", modelId, ex.getMessage());
            throw exception(ONTOLOGY_RULE_AI_NO_MODEL);
        }
    }

    /**
     * 解析 AI 返回 JSON：去 markdown 围栏，兼容顶层对象或数组
     */
    private JsonNode parseAiJson(String answer) {
        if (StrUtil.isBlank(answer)) {
            return null;
        }
        String text = stripCodeFence(answer);
        int objStart = text.indexOf('{');
        int arrStart = text.indexOf('[');
        int start;
        if (objStart < 0) {
            start = arrStart;
        } else if (arrStart < 0) {
            start = objStart;
        } else {
            start = Math.min(objStart, arrStart);
        }
        if (start < 0) {
            return null;
        }
        char open = text.charAt(start);
        char close = open == '{' ? '}' : ']';
        int end = text.lastIndexOf(close);
        if (end <= start) {
            return null;
        }
        try {
            return JsonUtils.parseObject(text.substring(start, end + 1), JsonNode.class);
        } catch (RuntimeException ex) {
            log.warn("[parseAiJson][AI 返回 JSON 解析失败] answer={}", StrUtil.maxLength(text, 500));
            return null;
        }
    }

    private static String stripCodeFence(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.trim();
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
        return text.trim();
    }

    private static String normalizeRiskLevel(String raw) {
        String v = StrUtil.trimToEmpty(raw).toLowerCase(Locale.ROOT);
        if (v.contains("高") || v.contains("high") || "h".equals(v)) {
            return "高";
        }
        if (v.contains("低") || v.contains("low") || "l".equals(v)) {
            return "低";
        }
        return "中";
    }

    private static String normalizeName(String name) {
        return StrUtil.trimToEmpty(name).replaceAll("\\s+", "");
    }

    private static String expressionSignature(String expression) {
        if (StrUtil.isBlank(expression)) {
            return null;
        }
        try {
            return signatureOf(JSONUtil.parseObj(expression));
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /**
     * 表达式签名：去掉 evidence 后按 key 排序序列化，用于判断两条规则是否实质等价
     */
    private static String signatureOf(JSONObject expr) {
        if (expr == null || expr.isEmpty()) {
            return null;
        }
        Map<String, Object> normalized = new TreeMap<>();
        for (Map.Entry<String, Object> e : expr.entrySet()) {
            if ("evidence".equals(e.getKey())) {
                continue;
            }
            Object v = e.getValue();
            if (v instanceof JSONObject) {
                Map<String, Object> nested = new TreeMap<>();
                for (Map.Entry<String, Object> ne : ((JSONObject) v).entrySet()) {
                    nested.put(ne.getKey(), ne.getValue());
                }
                normalized.put(e.getKey(), nested);
            } else if (v instanceof JSONArray) {
                List<Object> list = new ArrayList<>((JSONArray) v);
                normalized.put(e.getKey(), list);
            } else {
                normalized.put(e.getKey(), v);
            }
        }
        return JSONUtil.toJsonStr(normalized);
    }

    private static Object getByPath(JSONObject expr, String path) {
        Object cur = expr;
        for (String key : StrUtil.splitTrim(path, '.')) {
            if (!(cur instanceof JSONObject)) {
                return null;
            }
            cur = ((JSONObject) cur).get(key);
        }
        return cur;
    }

    private static boolean isEmptyValue(Object val) {
        if (val == null) {
            return true;
        }
        if (val instanceof CharSequence) {
            return StrUtil.isBlank(val.toString());
        }
        if (val instanceof Collection) {
            return ((Collection<?>) val).isEmpty();
        }
        if (val instanceof JSONArray) {
            return ((JSONArray) val).isEmpty();
        }
        if (val instanceof Map) {
            return ((Map<?, ?>) val).isEmpty();
        }
        return false;
    }

    private static List<String> toStringList(Object val) {
        if (val == null) {
            return Collections.emptyList();
        }
        if (val instanceof Collection) {
            return ((Collection<?>) val).stream().map(x -> String.valueOf(x).trim())
                    .filter(s -> !s.isEmpty()).collect(Collectors.toList());
        }
        if (val instanceof JSONArray) {
            return ((JSONArray) val).stream().map(x -> String.valueOf(x).trim())
                    .filter(s -> !s.isEmpty()).collect(Collectors.toList());
        }
        if (val instanceof CharSequence) {
            return Arrays.stream(String.valueOf(val).split("[,，]")).map(String::trim)
                    .filter(s -> !s.isEmpty()).collect(Collectors.toList());
        }
        return Collections.singletonList(String.valueOf(val).trim());
    }

    private static String textOf(JsonNode node, String field) {
        JsonNode v = node.path(field);
        return v.isMissingNode() || v.isNull() ? "" : v.asText("");
    }

    private static String parseString(Object val) {
        return val == null ? null : String.valueOf(val);
    }

    private static Long parseLong(Object val) {
        if (val == null) {
            return null;
        }
        if (val instanceof Number) {
            return ((Number) val).longValue();
        }
        String s = String.valueOf(val).trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            return Long.valueOf(s);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static boolean parseBool(Object val) {
        if (val == null) {
            return false;
        }
        if (val instanceof Boolean) {
            return (Boolean) val;
        }
        String s = String.valueOf(val).trim();
        return "true".equalsIgnoreCase(s) || "1".equals(s) || "是".equals(s);
    }

    private static Integer parseInt(Object val, int defaultValue) {
        if (val == null) {
            return defaultValue;
        }
        if (val instanceof Number) {
            return ((Number) val).intValue();
        }
        try {
            return Integer.valueOf(String.valueOf(val).trim());
        } catch (NumberFormatException ex) {
            return defaultValue;
        }
    }

    private static List<Long> parseLongList(Object val) {
        List<Long> result = new ArrayList<>();
        if (val == null) {
            return result;
        }
        if (val instanceof Collection) {
            for (Object o : (Collection<?>) val) {
                Long v = parseLong(o);
                if (v != null && !result.contains(v)) {
                    result.add(v);
                }
            }
        } else if (val instanceof JSONArray) {
            for (Object o : (JSONArray) val) {
                Long v = parseLong(o);
                if (v != null && !result.contains(v)) {
                    result.add(v);
                }
            }
        } else {
            for (Object o : Convert.toList(Object.class, val)) {
                Long v = parseLong(o);
                if (v != null && !result.contains(v)) {
                    result.add(v);
                }
            }
        }
        return result;
    }

    private static int clamp(Integer val, int min, int max) {
        int v = val == null ? min : val;
        return Math.max(min, Math.min(max, v));
    }

    private static String truncate(String text, int maxChars) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxChars ? text : text.substring(0, maxChars) + "……";
    }

    private static String castStr(Object val) {
        return val == null ? "" : String.valueOf(val);
    }

    /**
     * 本体建模内容材料（对象类型、属性、关系）
     */
    private static class OntologyMaterial {
        final String name;
        final int typeCount;
        final int propertyCount;
        final int linkCount;
        final String text;

        OntologyMaterial(String name, int typeCount, int propertyCount, int linkCount, String text) {
            this.name = name;
            this.typeCount = typeCount;
            this.propertyCount = propertyCount;
            this.linkCount = linkCount;
            this.text = text;
        }
    }

    /**
     * 知识库材料片段
     */
    private static class Material {
        final Long knowledgeId;
        final String knowledgeName;
        final String docName;
        final String content;

        Material(Long knowledgeId, String knowledgeName, String docName, String content) {
            this.knowledgeId = knowledgeId;
            this.knowledgeName = knowledgeName;
            this.docName = docName;
            this.content = content;
        }
    }

}
