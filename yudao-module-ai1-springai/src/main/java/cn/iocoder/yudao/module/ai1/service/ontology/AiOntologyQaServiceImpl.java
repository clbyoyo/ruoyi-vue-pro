package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.NumberUtil;
import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.*;
import cn.iocoder.yudao.module.ai1.dal.dataobject.model.AiModelDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.*;
import cn.iocoder.yudao.module.ai1.dal.mysql.ontology.*;
import cn.iocoder.yudao.module.ai1.enums.model.AiModelTypeEnum;
import cn.iocoder.yudao.module.ai1.enums.model.AiPlatformEnum;
import cn.iocoder.yudao.module.ai1.service.model.AiModelService;
import cn.iocoder.yudao.module.ai1.util.AiChatUtils;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.annotation.Resource;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId;

/**
 * AI 本体-智能问答 Service 实现类
 *
 * 安全边界：模型只输出受限 JSON DSL（对象类型 + 属性过滤 + 最多两跳关系），
 * 服务端逐项校验后才执行，模型永远不直接产出 SQL / Cypher。
 *
 * @author yudao
 */
@Service
@Validated
@Slf4j
public class AiOntologyQaServiceImpl implements AiOntologyQaService {

    /** 允许的过滤操作符 */
    private static final Set<String> ALLOWED_OPS = Set.of("eq", "ne", "contains", "gt", "gte", "lt", "lte", "in", "notEmpty");
    /** 最大跳数 */
    private static final int MAX_HOPS = 2;
    /** 单次最多返回条数 */
    private static final int MAX_LIMIT = 50;
    /** 单类型最多扫描实例数 */
    private static final int MAX_SCAN = 2000;

    private static final String SYSTEM_PROMPT = """
            你是企业本体（Ontology）的查询规划器。用户用自然语言提问，你只能输出一个 JSON 查询计划，不能输出任何解释文字。
            可用元素来自给定的本体结构（对象类型、属性、关系类型）。输出格式：
            {"objectTypeCode":"对象类型编码","filters":[{"propertyCode":"属性编码","op":"eq|ne|contains|gt|gte|lt|lte|in|notEmpty","value":"值或数组"}],"linkTypes":[{"linkTypeCode":"关系编码","direction":"OUT|IN"}],"limit":10,"reason":"一句话说明"}
            硬性约束：
            1. objectTypeCode 必须来自给定的对象类型编码；propertyCode 必须属于该对象类型。
            2. linkTypes 最多 2 个，仅在问题涉及"关联/对应的 X"时才填写；direction 表示从命中对象出发的方向。
            3. limit 不超过 50。
            4. 无法判断属性时，filters 留空，禁止编造属性编码。
            5. 只输出 JSON，不要 Markdown 代码块，不要注释。
            """;

    @Resource
    private AiOntologyService ontologyService;
    @Resource
    private AiOntologyObjectTypeMapper objectTypeMapper;
    @Resource
    private AiOntologyPropertyMapper propertyMapper;
    @Resource
    private AiOntologyLinkTypeMapper linkTypeMapper;
    @Resource
    private AiOntologyObjectMapper objectMapper;
    @Resource
    private AiOntologyLinkMapper linkMapper;
    @Resource
    private AiOntologyQaLogMapper qaLogMapper;
    @Resource
    private AiModelService modelService;

    @Override
    public AiOntologyQaRespVO ask(AiOntologyQaReqVO reqVO) {
        long start = System.currentTimeMillis();
        AiOntologyDO ontology = ontologyService.validateOntologyExists(reqVO.getOntologyId());
        AiOntologyQaRespVO resp = new AiOntologyQaRespVO();
        resp.setDslValid(false);
        resp.setFallback(false);
        int limit = reqVO.getLimit() == null ? 10 : Math.max(1, Math.min(reqVO.getLimit(), MAX_LIMIT));

        // ========== 1. 召回本体元素 ==========
        long t0 = System.currentTimeMillis();
        List<AiOntologyObjectTypeDO> types = objectTypeMapper.selectListByOntologyId(ontology.getId());
        List<AiOntologyPropertyDO> properties = propertyMapper.selectListByOntologyId(ontology.getId());
        List<AiOntologyLinkTypeDO> linkTypes = linkTypeMapper.selectListByOntologyId(ontology.getId());
        Map<Long, List<AiOntologyPropertyDO>> propertyMap = properties.stream()
                .collect(Collectors.groupingBy(AiOntologyPropertyDO::getObjectTypeId));
        Map<Long, AiOntologyObjectTypeDO> typeMap = types.stream()
                .collect(Collectors.toMap(AiOntologyObjectTypeDO::getId, t -> t, (a, b) -> a));
        Map<String, AiOntologyObjectTypeDO> typeByCode = types.stream()
                .filter(t -> StrUtil.isNotBlank(t.getCode()))
                .collect(Collectors.toMap(AiOntologyObjectTypeDO::getCode, t -> t, (a, b) -> a));
        resp.getTrace().add(trace("召回本体元素", "OK",
                String.format("%d 个对象类型 / %d 个属性 / %d 条关系类型", types.size(), properties.size(), linkTypes.size()),
                System.currentTimeMillis() - t0));
        if (types.isEmpty()) {
            resp.setAnswer("该本体还没有定义对象类型，请先完成建模。");
            resp.setTotal(0);
            saveLog(reqVO, resp, System.currentTimeMillis() - start);
            return resp;
        }

        // ========== 2. 模型生成 DSL ==========
        long t1 = System.currentTimeMillis();
        Plan plan = null;
        String aiReason = null;
        AiModelDO model = null;
        try {
            model = reqVO.getModelId() != null
                    ? modelService.validateChatModel(null, reqVO.getModelId())
                    : modelService.getRequiredDefaultModel(AiModelTypeEnum.CHAT.getType());
            resp.setModel(model.getModel());
            String userPrompt = buildUserPrompt(ontology, types, propertyMap, linkTypes, reqVO.getQuestion(), limit);
            ChatModel chatModel = modelService.getChatModel(model.getId());
            ChatOptions options = AiChatUtils.buildChatOptions(
                    AiPlatformEnum.validatePlatform(model.getPlatform()), model.getModel(), 0d, model.getMaxOutputTokens());
            List<Message> messages = List.of(new SystemMessage(SYSTEM_PROMPT), new UserMessage(userPrompt));
            ChatResponse response = chatModel.call(new Prompt(messages, options));
            String answer = AiChatUtils.getChatResponseContent(response);
            resp.setDsl(answer);
            plan = parsePlan(answer);
            if (plan == null) {
                aiReason = "模型返回内容无法解析为查询计划";
            }
        } catch (RuntimeException ex) {
            aiReason = "AI 调用失败：" + StrUtil.maxLength(String.valueOf(ex.getMessage()), 100);
            log.warn("[ask][{}]", aiReason, ex);
        }
        resp.getTrace().add(trace("生成查询 DSL", plan == null ? "FAIL" : "OK",
                plan == null ? StrUtil.blankToDefault(aiReason, "未生成") : StrUtil.blankToDefault(plan.getReason(), "已生成"),
                System.currentTimeMillis() - t1));

        // ========== 3. 校验 DSL ==========
        long t2 = System.currentTimeMillis();
        String invalidReason = null;
        if (plan != null) {
            invalidReason = validatePlan(plan, typeByCode, propertyMap, linkTypes, limit);
            if (invalidReason != null) {
                plan = null;
            }
        }
        resp.setDslValid(plan != null);
        resp.getTrace().add(trace("校验 DSL", plan != null ? "OK" : "SKIP",
                plan != null ? "对象类型、属性、操作符、跳数与条数均通过白名单校验" : StrUtil.blankToDefault(invalidReason, "无可用计划，转关键词兜底"),
                System.currentTimeMillis() - t2));

        // ========== 4. 执行 ==========
        long t3 = System.currentTimeMillis();
        List<AiOntologyObjectDO> matched;
        AiOntologyObjectTypeDO targetType;
        if (plan != null) {
            targetType = typeByCode.get(plan.getObjectTypeCode());
            matched = execute(plan, targetType, propertyMap.getOrDefault(targetType.getId(), Collections.emptyList()), limit);
            resp.setObjectTypeCode(targetType.getCode());
            resp.setObjectTypeName(targetType.getName());
        } else {
            resp.setFallback(true);
            resp.setMessage(StrUtil.blankToDefault(invalidReason, aiReason));
            targetType = pickFallbackType(reqVO.getQuestion(), types, propertyMap);
            matched = executeFallback(reqVO.getQuestion(), targetType,
                    propertyMap.getOrDefault(targetType.getId(), Collections.emptyList()), limit);
            resp.setObjectTypeCode(targetType == null ? null : targetType.getCode());
            resp.setObjectTypeName(targetType == null ? null : targetType.getName());
        }
        resp.setTotal(matched.size());
        Map<String, AiOntologyPropertyDO> targetPropByCode = propertyMap
                .getOrDefault(targetType == null ? -1L : targetType.getId(), Collections.emptyList()).stream()
                .collect(Collectors.toMap(AiOntologyPropertyDO::getCode, p -> p, (a, b) -> a));
        resp.setObjects(matched.stream().limit(limit).map(o -> toQaObject(o, targetType, targetPropByCode)).collect(Collectors.toList()));
        resp.getTrace().add(trace("执行查询", "OK",
                String.format("%s 命中 %d 个实例", targetType == null ? "-" : targetType.getName(), matched.size()),
                System.currentTimeMillis() - t3));

        // ========== 5. 关联扩展（最多两跳） ==========
        long t4 = System.currentTimeMillis();
        if (plan != null && CollUtil.isNotEmpty(plan.getLinkTypes()) && CollUtil.isNotEmpty(matched)) {
            resp.setRelated(expandRelated(plan, matched, linkTypes, typeMap));
            resp.getTrace().add(trace("关联扩展", resp.getRelated().isEmpty() ? "SKIP" : "OK",
                    resp.getRelated().isEmpty() ? "命中对象没有关联实例" : "扩展出 " + resp.getRelated().size() + " 个关联对象",
                    System.currentTimeMillis() - t4));
        } else {
            resp.getTrace().add(trace("关联扩展", "SKIP", "问题未涉及关联对象", 0L));
        }

        // ========== 6. 组装回答 ==========
        long t5 = System.currentTimeMillis();
        resp.setAnswer(buildAnswer(ontology.getName(), reqVO.getQuestion(), resp, plan));
        resp.getTrace().add(trace("汇总回答", "OK", "生成带溯源的回答", System.currentTimeMillis() - t5));
        resp.setElapsedMs(System.currentTimeMillis() - start);
        saveLog(reqVO, resp, resp.getElapsedMs());
        return resp;
    }

    @Override
    public List<AiOntologyQaHistoryRespVO> getHistory(Long ontologyId, Integer limit, Boolean onlyMine) {
        ontologyService.validateOntologyExists(ontologyId);
        Long userId = Boolean.TRUE.equals(onlyMine) ? getLoginUserId() : null;
        return qaLogMapper.selectListByOntologyId(ontologyId, userId, limit).stream().map(log -> {
            AiOntologyQaHistoryRespVO vo = new AiOntologyQaHistoryRespVO();
            vo.setId(log.getId());
            vo.setQuestion(log.getQuestion());
            vo.setAnswer(StrUtil.maxLength(log.getAnswer(), 200));
            vo.setLatencyMs(log.getLatencyMs());
            vo.setCreateTime(log.getCreateTime());
            return vo;
        }).collect(Collectors.toList());
    }

    // ==================== 提示词与解析 ====================

    private String buildUserPrompt(AiOntologyDO ontology, List<AiOntologyObjectTypeDO> types,
                                   Map<Long, List<AiOntologyPropertyDO>> propertyMap,
                                   List<AiOntologyLinkTypeDO> linkTypes, String question, int limit) {
        Map<Long, String> typeCodeMap = types.stream()
                .collect(Collectors.toMap(AiOntologyObjectTypeDO::getId, AiOntologyObjectTypeDO::getCode, (a, b) -> a));
        StringBuilder sb = new StringBuilder();
        sb.append("本体：").append(ontology.getName()).append('\n');
        sb.append("对象类型与属性：\n");
        for (AiOntologyObjectTypeDO type : types) {
            sb.append("- ").append(type.getCode()).append('（').append(type.getName()).append("）");
            List<AiOntologyPropertyDO> props = propertyMap.getOrDefault(type.getId(), Collections.emptyList());
            if (CollUtil.isNotEmpty(props)) {
                sb.append(" 属性：");
                sb.append(props.stream().limit(24)
                        .map(p -> p.getCode() + ":" + p.getName() + ":" + p.getDataType())
                        .collect(Collectors.joining("，")));
            }
            sb.append('\n');
        }
        if (CollUtil.isNotEmpty(linkTypes)) {
            sb.append("关系类型：\n");
            for (AiOntologyLinkTypeDO link : linkTypes) {
                sb.append("- ").append(link.getCode()).append('（').append(link.getName()).append("）")
                        .append(typeCodeMap.get(link.getSourceObjectTypeId())).append(" → ")
                        .append(typeCodeMap.get(link.getTargetObjectTypeId()))
                        .append(' ').append(link.getCardinality()).append('\n');
            }
        }
        sb.append("问题：").append(question).append('\n');
        sb.append("请输出 JSON 查询计划，limit 不超过 ").append(limit).append("。");
        return sb.toString();
    }

    private Plan parsePlan(String answer) {
        if (StrUtil.isBlank(answer)) {
            return null;
        }
        String text = answer.trim();
        if (text.startsWith("```")) {
            int first = text.indexOf('\n');
            int last = text.lastIndexOf("```");
            if (first > 0 && last > first) {
                text = text.substring(first + 1, last).trim();
            }
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        JsonNode root;
        try {
            root = JsonUtils.parseTree(text.substring(start, end + 1));
        } catch (Exception e) {
            return null;
        }
        if (root == null || !root.hasNonNull("objectTypeCode")) {
            return null;
        }
        Plan plan = new Plan();
        plan.setObjectTypeCode(root.path("objectTypeCode").asText());
        plan.setReason(root.path("reason").asText(null));
        plan.setLimit(root.path("limit").asInt(10));
        JsonNode filters = root.path("filters");
        if (filters.isArray()) {
            for (JsonNode node : filters) {
                if (!node.hasNonNull("propertyCode") || !node.hasNonNull("op")) {
                    continue;
                }
                Filter filter = new Filter();
                filter.setPropertyCode(node.path("propertyCode").asText());
                filter.setOp(node.path("op").asText());
                JsonNode value = node.path("value");
                if (value.isArray()) {
                    List<String> list = new ArrayList<>();
                    value.forEach(v -> list.add(v.asText()));
                    filter.setValue(list);
                } else if (!value.isMissingNode() && !value.isNull()) {
                    filter.setValue(value.asText());
                }
                plan.getFilters().add(filter);
            }
        }
        JsonNode links = root.path("linkTypes");
        if (links.isArray()) {
            for (JsonNode node : links) {
                if (!node.hasNonNull("linkTypeCode")) {
                    continue;
                }
                LinkHop hop = new LinkHop();
                hop.setLinkTypeCode(node.path("linkTypeCode").asText());
                hop.setDirection(StrUtil.blankToDefault(node.path("direction").asText(null), "OUT"));
                plan.getLinkTypes().add(hop);
            }
        }
        return plan;
    }

    /**
     * 三段校验：对象类型白名单 → 属性归属 → 操作符 / 跳数 / 条数
     */
    private String validatePlan(Plan plan, Map<String, AiOntologyObjectTypeDO> typeByCode,
                                Map<Long, List<AiOntologyPropertyDO>> propertyMap,
                                List<AiOntologyLinkTypeDO> linkTypes, int limit) {
        AiOntologyObjectTypeDO type = typeByCode.get(plan.getObjectTypeCode());
        if (type == null) {
            return "对象类型编码不在当前本体内：" + plan.getObjectTypeCode();
        }
        Set<String> allowedProps = propertyMap.getOrDefault(type.getId(), Collections.emptyList()).stream()
                .map(AiOntologyPropertyDO::getCode).collect(Collectors.toSet());
        for (Filter filter : plan.getFilters()) {
            if (!allowedProps.contains(filter.getPropertyCode())) {
                return "属性编码不属于该对象类型：" + filter.getPropertyCode();
            }
            if (!ALLOWED_OPS.contains(filter.getOp())) {
                return "不支持的操作符：" + filter.getOp();
            }
        }
        if (plan.getLinkTypes().size() > MAX_HOPS) {
            return "关系跳数超过上限 " + MAX_HOPS;
        }
        Set<String> allowedLinks = linkTypes.stream().map(AiOntologyLinkTypeDO::getCode).collect(Collectors.toSet());
        for (LinkHop hop : plan.getLinkTypes()) {
            if (!allowedLinks.contains(hop.getLinkTypeCode())) {
                return "关系编码不存在：" + hop.getLinkTypeCode();
            }
            if (!"IN".equalsIgnoreCase(hop.getDirection()) && !"OUT".equalsIgnoreCase(hop.getDirection())) {
                return "关系方向只能是 IN 或 OUT";
            }
        }
        plan.setLimit(Math.min(Math.max(plan.getLimit(), 1), Math.min(limit, MAX_LIMIT)));
        return null;
    }

    // ==================== 执行 ====================

    private List<AiOntologyObjectDO> execute(Plan plan, AiOntologyObjectTypeDO type,
                                             List<AiOntologyPropertyDO> props, int limit) {
        Map<String, AiOntologyPropertyDO> propByCode = props.stream()
                .collect(Collectors.toMap(AiOntologyPropertyDO::getCode, p -> p, (a, b) -> a));
        List<AiOntologyObjectDO> all = objectMapper.selectListByObjectTypeId(type.getId());
        List<AiOntologyObjectDO> result = new ArrayList<>();
        for (AiOntologyObjectDO object : all) {
            if (result.size() >= limit) {
                break;
            }
            if (matches(object, plan.getFilters(), propByCode)) {
                result.add(object);
            }
        }
        return result;
    }

    private boolean matches(AiOntologyObjectDO object, List<Filter> filters, Map<String, AiOntologyPropertyDO> propByCode) {
        if (CollUtil.isEmpty(filters)) {
            return true;
        }
        Map<String, Object> values = object.getProperties() == null ? Collections.emptyMap() : object.getProperties();
        for (Filter filter : filters) {
            Object raw = values.get(filter.getPropertyCode());
            AiOntologyPropertyDO prop = propByCode.get(filter.getPropertyCode());
            String dataType = prop == null ? "TEXT" : prop.getDataType();
            if (!matchOne(raw, filter, dataType)) {
                return false;
            }
        }
        return true;
    }

    private boolean matchOne(Object raw, Filter filter, String dataType) {
        String actual = raw == null ? null : String.valueOf(raw);
        String expected = filter.getValue() == null ? null : String.valueOf(filter.getValue());
        switch (filter.getOp()) {
            case "notEmpty":
                return StrUtil.isNotBlank(actual);
            case "eq":
                if (filter.getValue() instanceof List) {
                    return ((List<?>) filter.getValue()).stream().anyMatch(v -> equalsValue(actual, String.valueOf(v), dataType));
                }
                return equalsValue(actual, expected, dataType);
            case "ne":
                return actual != null && !equalsValue(actual, expected, dataType);
            case "contains":
                return actual != null && expected != null && StrUtil.containsIgnoreCase(actual, expected);
            case "in":
                if (filter.getValue() instanceof List) {
                    return ((List<?>) filter.getValue()).stream().anyMatch(v -> equalsValue(actual, String.valueOf(v), dataType));
                }
                return actual != null && expected != null && StrUtil.containsIgnoreCase(actual, expected);
            default:
                return compare(actual, expected, filter.getOp());
        }
    }

    private boolean equalsValue(String actual, String expected, String dataType) {
        if (actual == null) {
            return false;
        }
        if ("NUMBER".equals(dataType)) {
            BigDecimal a = toDecimal(actual);
            BigDecimal b = toDecimal(expected);
            if (a != null && b != null) {
                return a.compareTo(b) == 0;
            }
        }
        return StrUtil.equalsIgnoreCase(StrUtil.trim(actual), StrUtil.trim(expected));
    }

    private boolean compare(String actual, String expected, String op) {
        if (StrUtil.isBlank(actual) || StrUtil.isBlank(expected)) {
            return false;
        }
        BigDecimal a = toDecimal(actual);
        BigDecimal b = toDecimal(expected);
        if (a == null || b == null) {
            int cmp = actual.compareTo(expected);
            return compareWith(cmp, op);
        }
        return compareWith(a.compareTo(b), op);
    }

    private boolean compareWith(int cmp, String op) {
        switch (op) {
            case "gt":
                return cmp > 0;
            case "gte":
                return cmp >= 0;
            case "lt":
                return cmp < 0;
            case "lte":
                return cmp <= 0;
            default:
                return false;
        }
    }

    private BigDecimal toDecimal(String value) {
        if (StrUtil.isBlank(value) || !NumberUtil.isNumber(value.trim())) {
            return null;
        }
        try {
            return new BigDecimal(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 关键词兜底：优先选问题里提到名称的对象类型，其次取实例最多的类型；按名称 / 主键 / 属性值模糊匹配
     */
    private AiOntologyObjectTypeDO pickFallbackType(String question, List<AiOntologyObjectTypeDO> types,
                                                    Map<Long, List<AiOntologyPropertyDO>> propertyMap) {
        if (types.isEmpty()) {
            return null;
        }
        AiOntologyObjectTypeDO best = null;
        int bestScore = -1;
        for (AiOntologyObjectTypeDO type : types) {
            int score = 0;
            if (StrUtil.isNotBlank(type.getName()) && StrUtil.containsIgnoreCase(question, type.getName())) {
                score += 100;
            }
            for (AiOntologyPropertyDO prop : propertyMap.getOrDefault(type.getId(), Collections.emptyList())) {
                if (StrUtil.isNotBlank(prop.getName()) && StrUtil.containsIgnoreCase(question, prop.getName())) {
                    score += 3;
                }
            }
            score += (int) Math.min(objectMapper.selectCountByObjectTypeId(type.getId()), 20);
            if (score > bestScore) {
                bestScore = score;
                best = type;
            }
        }
        return best;
    }

    private List<AiOntologyObjectDO> executeFallback(String question, AiOntologyObjectTypeDO type,
                                                     List<AiOntologyPropertyDO> props, int limit) {
        if (type == null) {
            return Collections.emptyList();
        }
        Set<String> tokens = Arrays.stream(question.split("[\\s，。？?、；;：:,.!！]+"))
                .filter(t -> t.length() >= 2).collect(Collectors.toSet());
        List<AiOntologyObjectDO> all = objectMapper.selectListByObjectTypeId(type.getId());
        List<AiOntologyObjectDO> result = all.stream().filter(o -> {
            if (StrUtil.containsIgnoreCase(o.getName(), question.trim())) {
                return true;
            }
            for (String token : tokens) {
                if (StrUtil.containsIgnoreCase(o.getName(), token) || StrUtil.containsIgnoreCase(o.getCode(), token)) {
                    return true;
                }
                if (o.getProperties() != null && o.getProperties().values().stream()
                        .anyMatch(v -> v != null && StrUtil.containsIgnoreCase(String.valueOf(v), token))) {
                    return true;
                }
            }
            return false;
        }).limit(limit).collect(Collectors.toList());
        // 没有关键词命中时，返回最近的若干实例，避免"完全空手"
        return result.isEmpty() ? all.stream().limit(Math.min(limit, 5)).collect(Collectors.toList()) : result;
    }

    private List<AiOntologyQaRespVO.QaRelated> expandRelated(Plan plan, List<AiOntologyObjectDO> matched,
                                                             List<AiOntologyLinkTypeDO> linkTypes,
                                                             Map<Long, AiOntologyObjectTypeDO> typeMap) {
        Map<String, AiOntologyLinkTypeDO> linkByCode = linkTypes.stream()
                .filter(l -> StrUtil.isNotBlank(l.getCode()))
                .collect(Collectors.toMap(AiOntologyLinkTypeDO::getCode, l -> l, (a, b) -> a));
        Set<Long> current = matched.stream().map(AiOntologyObjectDO::getId).collect(Collectors.toSet());
        Map<Long, AiOntologyQaRespVO.QaRelated> related = new LinkedHashMap<>();
        for (LinkHop hop : plan.getLinkTypes()) {
            AiOntologyLinkTypeDO linkType = linkByCode.get(hop.getLinkTypeCode());
            if (linkType == null) {
                continue;
            }
            boolean out = !"IN".equalsIgnoreCase(hop.getDirection());
            Set<Long> next = new HashSet<>();
            for (AiOntologyLinkDO link : linkMapper.selectListByLinkTypeId(linkType.getId())) {
                Long from = out ? link.getSourceObjectId() : link.getTargetObjectId();
                Long to = out ? link.getTargetObjectId() : link.getSourceObjectId();
                if (!current.contains(from)) {
                    continue;
                }
                next.add(to);
                AiOntologyObjectDO peer = objectMapper.selectById(to);
                if (peer == null || related.containsKey(peer.getId())) {
                    continue;
                }
                AiOntologyObjectTypeDO peerType = typeMap.get(peer.getObjectTypeId());
                AiOntologyQaRespVO.QaRelated item = new AiOntologyQaRespVO.QaRelated();
                item.setId(peer.getId());
                item.setName(peer.getName());
                item.setCode(peer.getCode());
                item.setTypeName(peerType == null ? null : peerType.getName());
                item.setViaLinkTypeName(linkType.getName());
                item.setDirection(out ? "OUT" : "IN");
                related.put(peer.getId(), item);
                if (related.size() >= 30) {
                    return new ArrayList<>(related.values());
                }
            }
            if (next.isEmpty()) {
                break;
            }
            current = next;
        }
        return new ArrayList<>(related.values());
    }

    private AiOntologyQaRespVO.QaObject toQaObject(AiOntologyObjectDO object, AiOntologyObjectTypeDO type,
                                                   Map<String, AiOntologyPropertyDO> propByCode) {
        AiOntologyQaRespVO.QaObject item = new AiOntologyQaRespVO.QaObject();
        item.setId(object.getId());
        item.setName(object.getName());
        item.setCode(object.getCode());
        item.setTypeName(type == null ? null : type.getName());
        Map<String, Object> summary = new LinkedHashMap<>();
        if (object.getProperties() != null) {
            object.getProperties().forEach((code, value) -> {
                AiOntologyPropertyDO prop = propByCode.get(code);
                String label = prop == null ? code : prop.getName();
                if (summary.size() < 8 && value != null && StrUtil.isNotBlank(String.valueOf(value))) {
                    summary.put(label, value);
                }
            });
        }
        item.setProperties(summary);
        return item;
    }

    // ==================== 回答 ====================

    private String buildAnswer(String ontologyName, String question, AiOntologyQaRespVO resp, Plan plan) {
        if (resp.getTotal() == null || resp.getTotal() == 0) {
            return String.format("在《%s》中没有找到符合条件的%s实例。可以放宽筛选条件，或换用实例名称 / 主键关键词再问一次。",
                    ontologyName, StrUtil.blankToDefault(resp.getObjectTypeName(), "对象"));
        }
        String names = resp.getObjects().stream().limit(5)
                .map(o -> StrUtil.blankToDefault(o.getName(), o.getCode()))
                .collect(Collectors.joining("、"));
        StringBuilder sb = new StringBuilder();
        if (Boolean.TRUE.equals(resp.getFallback())) {
            sb.append(String.format("按关键词检索，在《%s》中找到 %d 个%s：%s",
                    ontologyName, resp.getTotal(), StrUtil.blankToDefault(resp.getObjectTypeName(), "对象"), names));
        } else {
            sb.append(String.format("在《%s》中找到 %d 个%s：%s",
                    ontologyName, resp.getTotal(), StrUtil.blankToDefault(resp.getObjectTypeName(), "对象"), names));
            String condition = describeFilters(plan);
            if (StrUtil.isNotBlank(condition)) {
                sb.append("（筛选条件：").append(condition).append("）");
            }
        }
        if (resp.getTotal() > 5) {
            sb.append(String.format(" 等 %d 个", resp.getTotal()));
        }
        if (CollUtil.isNotEmpty(resp.getRelated())) {
            Map<String, Long> byType = resp.getRelated().stream()
                    .collect(Collectors.groupingBy(r -> StrUtil.blankToDefault(r.getTypeName(), "关联对象"), Collectors.counting()));
            sb.append("。关联到 ");
            sb.append(byType.entrySet().stream().map(e -> e.getKey() + " " + e.getValue() + " 个").collect(Collectors.joining("、")));
        }
        sb.append("。");
        if (Boolean.TRUE.equals(resp.getFallback())) {
            sb.append("（本轮为关键词兜底，未使用模型解析。）");
        }
        return sb.toString();
    }

    private String describeFilters(Plan plan) {
        if (plan == null || CollUtil.isEmpty(plan.getFilters())) {
            return null;
        }
        return plan.getFilters().stream().map(f -> {
            String value = f.getValue() instanceof List ? String.join("/", ((List<?>) f.getValue()).stream()
                    .map(String::valueOf).collect(Collectors.toList())) : String.valueOf(f.getValue());
            String op = switch (f.getOp()) {
                case "eq" -> "=";
                case "ne" -> "≠";
                case "contains" -> "包含";
                case "gt" -> ">";
                case "gte" -> "≥";
                case "lt" -> "<";
                case "lte" -> "≤";
                case "in" -> "属于";
                default -> "非空";
            };
            return f.getPropertyCode() + " " + op + " " + value;
        }).collect(Collectors.joining(" 且 "));
    }

    // ==================== 日志 ====================

    private void saveLog(AiOntologyQaReqVO reqVO, AiOntologyQaRespVO resp, long elapsed) {
        try {
            AiOntologyQaLogDO log = new AiOntologyQaLogDO();
            log.setOntologyId(reqVO.getOntologyId());
            Long userId = getLoginUserId();
            log.setUserId(userId);
            log.setQuestion(reqVO.getQuestion());
            log.setAnswer(resp.getAnswer());
            log.setDsl(resp.getDsl());
            log.setTrace(JsonUtils.toJsonString(resp.getTrace()));
            log.setLatencyMs(elapsed);
            qaLogMapper.insert(log);
        } catch (RuntimeException ex) {
            log.warn("[saveLog][问答日志写入失败]", ex);
        }
    }

    private AiOntologyQaRespVO.TraceStep trace(String step, String status, String detail, Long elapsed) {
        AiOntologyQaRespVO.TraceStep item = new AiOntologyQaRespVO.TraceStep();
        item.setStep(step);
        item.setStatus(status);
        item.setDetail(detail);
        item.setElapsedMs(elapsed == null ? 0L : elapsed);
        return item;
    }

    // ==================== DSL 结构 ====================

    @Data
    public static class Plan {

        private String objectTypeCode;
        private List<Filter> filters = new ArrayList<>();
        private List<LinkHop> linkTypes = new ArrayList<>();
        private Integer limit = 10;
        private String reason;

    }

    @Data
    public static class Filter {

        private String propertyCode;
        private String op;
        private Object value;

    }

    @Data
    public static class LinkHop {

        private String linkTypeCode;
        private String direction;

    }

}
