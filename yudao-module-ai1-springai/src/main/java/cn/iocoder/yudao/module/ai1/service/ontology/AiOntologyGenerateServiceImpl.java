package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.NumberUtil;
import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyBatchSaveReqVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyGenerateReqVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyGenerateRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyImportRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyObjectSaveReqVO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.model.AiModelDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyEnumValueDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyLinkTypeDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyObjectDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyObjectTypeDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyPropertyDO;
import cn.iocoder.yudao.module.ai1.dal.mysql.ontology.AiOntologyLinkTypeMapper;
import cn.iocoder.yudao.module.ai1.dal.mysql.ontology.AiOntologyObjectMapper;
import cn.iocoder.yudao.module.ai1.dal.mysql.ontology.AiOntologyObjectTypeMapper;
import cn.iocoder.yudao.module.ai1.dal.mysql.ontology.AiOntologyPropertyMapper;
import cn.iocoder.yudao.module.ai1.enums.model.AiModelTypeEnum;
import cn.iocoder.yudao.module.ai1.enums.model.AiPlatformEnum;
import cn.iocoder.yudao.module.ai1.enums.ontology.AiOntologyDataTypeEnum;
import cn.iocoder.yudao.module.ai1.service.model.AiModelService;
import cn.iocoder.yudao.module.ai1.util.AiChatUtils;
import com.fasterxml.jackson.databind.JsonNode;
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

import javax.annotation.Resource;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.ai1.enums.ErrorCodeConstants.*;

/**
 * AI 本体-实例生成 Service 实现
 *
 * 设计上分两条路，源表优先：
 * 1）系统数据：对象类型对应数据库表中有数据时，直接从源表（主库或数据管理配置的外部数据源）
 *    读取真实记录，来源标记 SYSTEM（系统数据），不调用 AI；
 * 2）AI 造数：源表无数据、无来源表或读取失败时，由模型按属性定义 + 真实样本值 + 可关联的
 *    对端实例生成，来源标记 AI（AI 生成），并在同一条回复里给出实例之间的关系。
 * 两条路都只产出"草案"，写入必须由用户确认，避免一次生成污染实例库。
 *
 * 关系生成的两个约束：
 * - 对端已存在的实例用 peerId 引用，候选集来自库里真实数据，模型不能凭空编编号；
 * - 对端类型就是当前类型本身（自关联，如上级部门）时，允许用 peerIndex 引用本批次第 N 条，
 *   写入时再解析成真实编号。
 *
 * @author yudao
 */
@Slf4j
@Service
@Validated
public class AiOntologyGenerateServiceImpl implements AiOntologyGenerateService {

    /**
     * 单次最多生成条数，与 VO 上的 @Max 保持一致
     */
    private static final int MAX_COUNT = 20;

    /**
     * 错误明细最多返回多少条，避免一次 20 条全失败把响应撑爆
     */
    private static final int MAX_ERRORS = 20;

    /**
     * 一次生成最多带几种关系类型，以及每种关系给多少个候选对端
     */
    private static final int MAX_LINK_TYPES = 8;
    private static final int MAX_PEER_CANDIDATES = 30;

    /**
     * 单条实例最多保留几条关系，防止模型把候选集全连上
     */
    private static final int MAX_LINKS_PER_ITEM = 6;

    private static final String SYSTEM_PROMPT = """
            你是企业业务数据构造助手，按给定的对象类型与属性定义，造一批贴近真实业务、格式合规的实例数据；
            如果给了 relations（可用的关联关系与候选对端），还要同时给出每条实例的关联关系。

            规则：
            1. 只能用输入里给出的属性编码作为键，不得新增属性、不得改写编码。
            2. 值的格式必须匹配 dataType：
               - TEXT：中文业务名称、编号、编码等自然字符串，不要出现"示例""测试""xxx"这类占位词
               - NUMBER：纯数字，不要带千分位、货币符号或单位
               - DATE：YYYY-MM-DD
               - DATETIME：YYYY-MM-DD HH:mm:ss
               - BOOL：true 或 false
            3. 属性给了 options（库里已有的可选值）时必须从 options 里挑；给了 samples（真实样本）时要模仿其格式与取值风格。
            4. required 为 true 的属性必须有值；同一批数据里代表名称/编号的属性不能重复。
            5. 数据之间要有合理差异与业务逻辑：编号成序列、金额在合理区间、时间先后正确、状态与业务阶段自洽。
            6. links 的生成规则：
               - linkTypeId 只能取 relations 里给出的值，不得自造；
               - 对端是已存在实例时用 peerId 引用，必须取自该关系关系下的 peers 列表；
               - direction 为 OUT 表示"当前实例指向对端"，IN 表示"对端指向当前实例"，只用于理解语义，输出里不用写；
               - 一条实例里同一种关系最多出现一次；cardinality 为 1:1 或 N:1 时最多连一个对端；
               - selfReference 为 true 的关系，对端也可以是本批次第 N 条实例，用 peerIndex（从 0 开始）引用；
               - 必须符合业务逻辑（如合同挂到体量匹配的客户、子部门挂到上级部门），没有合适对端时宁可不给这条关系，不要硬凑。
            7. 只输出 JSON，不要 markdown 代码块，不要任何解释文字。

            输出结构：{"items":[{"properties":{"属性编码":"值"},"links":[{"linkTypeId":1,"peerId":3}]}]}
            没有关联关系时 links 可以是空数组。
            """;

    @Resource
    private AiOntologySchemaService schemaService;

    @Resource
    private AiOntologyDataService dataService;

    @Resource
    private AiOntologySourceService sourceService;

    @Resource
    private AiOntologyPropertyMapper propertyMapper;

    @Resource
    private AiOntologyLinkTypeMapper linkTypeMapper;

    @Resource
    private AiOntologyObjectMapper objectMapper;

    @Resource
    private AiOntologyObjectTypeMapper objectTypeMapper;

    @Resource
    private AiModelService modelService;

    @Override
    public AiOntologyGenerateRespVO generate(AiOntologyGenerateReqVO reqVO) {
        long start = System.currentTimeMillis();
        AiOntologyObjectTypeDO type = schemaService.validateObjectTypeExists(reqVO.getObjectTypeId());
        List<AiOntologyPropertyDO> props = propertyMapper.selectListByObjectTypeId(type.getId());
        if (props.isEmpty()) {
            throw exception(ONTOLOGY_OBJECT_TYPE_NO_PROPERTY, type.getName());
        }
        int count = reqVO.getCount() == null ? 5 : Math.min(reqVO.getCount(), MAX_COUNT);

        AiOntologyGenerateRespVO resp = new AiOntologyGenerateRespVO();
        resp.setObjectTypeName(type.getName());
        resp.setSourceTable(type.getSourceTable());
        resp.setAiUsed(false);
        resp.setItems(new ArrayList<>());

        // 1）源表优先：数据库表中有数据就直接取真实数据，来源标记 SYSTEM（系统数据）
        List<Map<String, Object>> rows = sourceService.sampleRows(type, props, count);
        if (!rows.isEmpty()) {
            resp.setOrigin("SYSTEM");
            resp.setItems(rows.stream().map(properties -> {
                AiOntologyGenerateRespVO.Item item = new AiOntologyGenerateRespVO.Item();
                item.setProperties(properties);
                item.setLinks(new ArrayList<>());
                return item;
            }).collect(Collectors.toList()));
            resp.setMessage(StrUtil.format("源表 {} 有数据，直接读取 {} 条真实数据（系统数据）",
                    type.getSourceTable(), rows.size()));
        } else if (!Boolean.FALSE.equals(reqVO.getUseAi())) {
            // 2）源表无数据或无法读取：交给 AI 生成，来源标记 AI（AI 生成）
            generateWithAi(reqVO, type, props, count, resp);
            if (!resp.getItems().isEmpty()) {
                resp.setOrigin("AI");
                resp.setMessage(StrUtil.format("源表无可用数据，{}",
                        StrUtil.blankToDefault(resp.getMessage(), "已由 AI 生成")));
            }
        }

        if (resp.getItems().isEmpty()) {
            throw exception(ONTOLOGY_GENERATE_EMPTY);
        }
        resp.setLinkCount(resp.getItems().stream()
                .mapToInt(item -> item.getLinks() == null ? 0 : item.getLinks().size()).sum());
        resp.setElapsedMs((int) (System.currentTimeMillis() - start));
        return resp;
    }

    /**
     * 批量写入：分两趟
     * 第一趟只写实例（不带关系），拿到自增编号；
     * 第二趟再补关系，这样同批次实例之间（peerIndex）也能互相引用。
     */
    @Override
    public AiOntologyImportRespVO saveBatch(AiOntologyBatchSaveReqVO reqVO) {
        schemaService.validateObjectTypeExists(reqVO.getObjectTypeId());
        List<AiOntologyBatchSaveReqVO.Item> items = reqVO.getItems();
        List<String> errors = new ArrayList<>();
        // 与 items 下标对齐，失败位置保留 null
        Long[] createdIds = new Long[items.size()];
        int success = 0;
        for (int i = 0; i < items.size(); i++) {
            try {
                AiOntologyObjectSaveReqVO saveReqVO = new AiOntologyObjectSaveReqVO();
                saveReqVO.setOntologyId(reqVO.getOntologyId());
                saveReqVO.setObjectTypeId(reqVO.getObjectTypeId());
                saveReqVO.setProperties(items.get(i).getProperties());
                saveReqVO.setSource(StrUtil.blankToDefault(StrUtil.trim(reqVO.getSource()), "AI"));
                createdIds[i] = dataService.createObject(saveReqVO);
                success++;
            } catch (RuntimeException ex) {
                // 逐条容错：一条失败不影响其余，失败原因回传给前端
                if (errors.size() < MAX_ERRORS) {
                    errors.add(StrUtil.format("第 {} 条：{}", i + 1,
                            StrUtil.maxLength(StrUtil.blankToDefault(ex.getMessage(), "写入失败"), 120)));
                }
            }
        }
        // 第二趟：补关系，关系失败不影响实例本身，只记日志
        int linked = 0;
        for (int i = 0; i < items.size(); i++) {
            if (createdIds[i] == null || CollUtil.isEmpty(items.get(i).getLinks())) {
                continue;
            }
            List<AiOntologyObjectSaveReqVO.LinkItem> links = new ArrayList<>();
            for (AiOntologyObjectSaveReqVO.LinkItem link : items.get(i).getLinks()) {
                if (link == null || link.getLinkTypeId() == null) {
                    continue;
                }
                Long peerId = link.getPeerIndex() != null
                        ? (link.getPeerIndex() >= 0 && link.getPeerIndex() < createdIds.length
                        ? createdIds[link.getPeerIndex()] : null)
                        : link.getObjectId();
                if (peerId == null || Objects.equals(peerId, createdIds[i])) {
                    continue;
                }
                AiOntologyObjectSaveReqVO.LinkItem copy = new AiOntologyObjectSaveReqVO.LinkItem();
                copy.setLinkTypeId(link.getLinkTypeId());
                copy.setObjectId(peerId);
                copy.setPeerAsSource(link.getPeerAsSource());
                links.add(copy);
            }
            if (links.isEmpty()) {
                continue;
            }
            try {
                dataService.createLinks(reqVO.getOntologyId(), createdIds[i], links);
                linked += links.size();
            } catch (RuntimeException ex) {
                log.warn("[saveBatch][第 {} 条实例 {} 补关系失败]", i + 1, createdIds[i], ex);
            }
        }
        if (linked > 0) {
            log.debug("[saveBatch][写入 {} 条实例，补 {} 条关系]", success, linked);
        }
        return new AiOntologyImportRespVO(success, items.size() - success, errors);
    }

    // ==================== AI 造数 ====================

    private void generateWithAi(AiOntologyGenerateReqVO reqVO, AiOntologyObjectTypeDO type,
                                List<AiOntologyPropertyDO> props, int count, AiOntologyGenerateRespVO resp) {
        AiModelDO model;
        try {
            model = reqVO.getModelId() != null
                    ? modelService.validateChatModel(null, reqVO.getModelId())
                    : modelService.getRequiredDefaultModel(AiModelTypeEnum.CHAT.getType());
        } catch (RuntimeException ex) {
            resp.setMessage("未找到可用的对话模型：" + StrUtil.maxLength(String.valueOf(ex.getMessage()), 120));
            return;
        }
        resp.setModelId(model.getId());
        resp.setModel(model.getModel());

        // 先把可用关系与候选对端捞出来，让模型在造数的同时一并连线
        LinkContext linkContext = buildLinkContext(type);

        String answer;
        try {
            String userPrompt = buildUserPrompt(type, props, count, reqVO.getHint(), linkContext);
            ChatModel chatModel = modelService.getChatModel(model.getId());
            ChatOptions options = AiChatUtils.buildChatOptions(
                    AiPlatformEnum.validatePlatform(model.getPlatform()),
                    model.getModel(), 0.8, model.getMaxOutputTokens());
            List<Message> messages = List.of(new SystemMessage(SYSTEM_PROMPT), new UserMessage(userPrompt));
            ChatResponse response = chatModel.call(new Prompt(messages, options));
            answer = AiChatUtils.getChatResponseContent(response);
        } catch (RuntimeException ex) {
            log.warn("[generateWithAi][AI 调用失败，将回退源表抽样]", ex);
            resp.setMessage("AI 调用失败：" + StrUtil.maxLength(String.valueOf(ex.getMessage()), 120));
            return;
        }

        JsonNode root = parseAiJson(answer);
        if (root == null) {
            resp.setMessage("AI 返回内容无法解析为 JSON");
            return;
        }
        JsonNode items = root.path("items");
        if (!items.isArray()) {
            resp.setMessage("AI 返回内容缺少 items 数组");
            return;
        }

        Map<String, AiOntologyPropertyDO> propMap = props.stream()
                .collect(Collectors.toMap(AiOntologyPropertyDO::getCode, p -> p, (a, b) -> a));
        Set<String> usedTitles = new HashSet<>();
        List<AiOntologyGenerateRespVO.Item> result = new ArrayList<>();
        List<JsonNode> keptNodes = new ArrayList<>();
        int dropped = 0;
        for (JsonNode node : items) {
            Map<String, Object> raw = readProperties(node.path("properties"), propMap);
            Map<String, Object> properties = normalize(raw, props);
            // 必填缺失直接丢弃，写入时也一定会失败，不如在这里就拦住
            if (!satisfyRequired(properties, props)) {
                dropped++;
                continue;
            }
            String title = buildTitle(type, props, properties);
            if (StrUtil.isNotBlank(title) && !usedTitles.add(title)) {
                dropped++;
                continue;
            }
            AiOntologyGenerateRespVO.Item item = new AiOntologyGenerateRespVO.Item();
            item.setKey("i" + result.size());
            item.setProperties(properties);
            result.add(item);
            keptNodes.add(node);
        }

        // 解析关系：此时 result 已定型，才能校验 peerIndex 边界
        int linkTotal = 0;
        for (int i = 0; i < result.size(); i++) {
            List<AiOntologyGenerateRespVO.Link> links =
                    readLinks(keptNodes.get(i).path("links"), linkContext, i, result, type);
            result.get(i).setLinks(links);
            linkTotal += links.size();
        }

        resp.setItems(result);
        resp.setAiUsed(!result.isEmpty());
        // 数据来源（系统数据 / AI 生成）由 generate() 统一标记，这里只描述 AI 侧结果
        StringBuilder message = new StringBuilder(StrUtil.format("AI 生成 {} 条（模型 {}）", result.size(), model.getModel()));
        if (linkTotal > 0) {
            message.append(StrUtil.format("、{} 条关联关系", linkTotal));
        }
        if (dropped > 0) {
            message.append(StrUtil.format("，丢弃 {} 条（缺必填值或标题重复）", dropped));
        }
        resp.setMessage(message.toString());
    }

    /**
     * 关系上下文：当前对象类型可用的关系类型、对端类型与候选对端实例
     */
    private static class LinkContext {
        private final List<AiOntologyLinkTypeDO> linkTypes = new ArrayList<>();
        private final Map<Long, AiOntologyObjectTypeDO> peerTypeByLinkType = new LinkedHashMap<>();
        private final Map<Long, List<AiOntologyObjectDO>> candidates = new LinkedHashMap<>();

        boolean isEmpty() {
            return linkTypes.isEmpty();
        }
    }

    /**
     * 收集当前对象类型的关系：对端没有实例且不是自关联的关系直接跳过，
     * 否则模型会在没有任何参照的情况下瞎连编号。
     */
    private LinkContext buildLinkContext(AiOntologyObjectTypeDO type) {
        LinkContext ctx = new LinkContext();
        List<AiOntologyLinkTypeDO> all = linkTypeMapper.selectListByObjectTypeId(type.getId());
        if (CollUtil.isEmpty(all)) {
            return ctx;
        }
        for (AiOntologyLinkTypeDO linkType : all) {
            if (linkType.getStatus() != null && linkType.getStatus() != 0) {
                continue;
            }
            Long peerTypeId = Objects.equals(linkType.getSourceObjectTypeId(), type.getId())
                    ? linkType.getTargetObjectTypeId() : linkType.getSourceObjectTypeId();
            if (peerTypeId == null) {
                continue;
            }
            AiOntologyObjectTypeDO peerType = objectTypeMapper.selectById(peerTypeId);
            if (peerType == null) {
                continue;
            }
            List<AiOntologyObjectDO> peers = objectMapper.selectListByObjectTypeId(peerTypeId);
            boolean selfReference = Objects.equals(peerTypeId, type.getId());
            // 非自关联且对端一条实例都没有 → 这条关系连不上，不交给模型
            if (!selfReference && CollUtil.isEmpty(peers)) {
                continue;
            }
            ctx.linkTypes.add(linkType);
            ctx.peerTypeByLinkType.put(linkType.getId(), peerType);
            ctx.candidates.put(linkType.getId(),
                    peers.size() > MAX_PEER_CANDIDATES ? peers.subList(0, MAX_PEER_CANDIDATES) : peers);
            if (ctx.linkTypes.size() >= MAX_LINK_TYPES) {
                break;
            }
        }
        return ctx;
    }

    /**
     * 解析 AI 给的 links：关系类型必须来自上下文，对端必须能在候选集 / 本批次里找到
     */
    private List<AiOntologyGenerateRespVO.Link> readLinks(JsonNode node, LinkContext ctx, int selfIndex,
                                                          List<AiOntologyGenerateRespVO.Item> batch,
                                                          AiOntologyObjectTypeDO type) {
        List<AiOntologyGenerateRespVO.Link> result = new ArrayList<>();
        if (node == null || !node.isArray() || ctx.isEmpty()) {
            return result;
        }
        Set<String> used = new HashSet<>();
        for (JsonNode linkNode : node) {
            if (result.size() >= MAX_LINKS_PER_ITEM) {
                break;
            }
            long linkTypeId = linkNode.path("linkTypeId").asLong(0L);
            AiOntologyObjectTypeDO peerType = ctx.peerTypeByLinkType.get(linkTypeId);
            if (peerType == null) {
                continue;
            }
            AiOntologyLinkTypeDO linkType = ctx.linkTypes.stream()
                    .filter(lt -> Objects.equals(lt.getId(), linkTypeId)).findFirst().orElse(null);
            if (linkType == null) {
                continue;
            }
            // 对端类型就是当前类型 → 自关联，允许引用本批次其它条目
            boolean selfReference = Objects.equals(peerType.getId(), type.getId());

            AiOntologyGenerateRespVO.Link link = new AiOntologyGenerateRespVO.Link();
            link.setLinkTypeId(linkTypeId);
            link.setLinkTypeName(linkType.getName());
            link.setCardinality(linkType.getCardinality());
            // 当前实例是源则为 OUT，是目标则为 IN
            link.setDirection(Objects.equals(linkType.getSourceObjectTypeId(), type.getId()) ? "OUT" : "IN");
            link.setPeerTypeName(peerType.getName());

            JsonNode peerIndexNode = linkNode.path("peerIndex");
            if (selfReference && peerIndexNode.isNumber()) {
                int peerIndex = peerIndexNode.asInt(-1);
                if (peerIndex < 0 || peerIndex >= batch.size() || peerIndex == selfIndex) {
                    continue;
                }
                link.setPeerIndex(peerIndex);
                link.setPeerName(linkTitle(batch.get(peerIndex), peerIndex));
            } else {
                long peerId = linkNode.path("peerId").asLong(0L);
                List<AiOntologyObjectDO> candidates = ctx.candidates.getOrDefault(linkTypeId, Collections.emptyList());
                AiOntologyObjectDO peer = candidates.stream()
                        .filter(o -> Objects.equals(o.getId(), peerId)).findFirst().orElse(null);
                if (peer == null) {
                    continue;
                }
                link.setPeerId(peerId);
                link.setPeerName(StrUtil.blankToDefault(peer.getName(), peer.getCode()));
            }

            // 同一条实例里，同一种关系 + 同一个对端只保留一次
            String dedupeKey = linkTypeId + "#" + (link.getPeerIndex() != null
                    ? "i" + link.getPeerIndex() : "o" + link.getPeerId());
            if (!used.add(dedupeKey)) {
                continue;
            }
            // 1:1 / N:1 只允许一个对端
            if (isSinglePeer(link.getCardinality()) && result.stream()
                    .anyMatch(l -> Objects.equals(l.getLinkTypeId(), linkTypeId))) {
                continue;
            }
            result.add(link);
        }
        return result;
    }

    private boolean isSinglePeer(String cardinality) {
        return "1:1".equals(cardinality) || "N:1".equals(cardinality);
    }

    /**
     * 批次内引用时给对端起个显示名：优先第一个非空字符串值，退化到"第 N 条"
     */
    private String linkTitle(AiOntologyGenerateRespVO.Item item, int index) {
        Map<String, Object> properties = item.getProperties();
        if (properties != null) {
            for (Object value : properties.values()) {
                if (value instanceof CharSequence && StrUtil.isNotBlank((CharSequence) value)) {
                    return String.valueOf(value);
                }
            }
        }
        return "第 " + (index + 1) + " 条";
    }

    /**
     * 从 AI 返回的 properties 节点读出原始值，只保留已定义的属性编码
     */
    private Map<String, Object> readProperties(JsonNode node, Map<String, AiOntologyPropertyDO> propMap) {
        Map<String, Object> raw = new LinkedHashMap<>();
        if (node == null || !node.isObject()) {
            return raw;
        }
        Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            if (!propMap.containsKey(entry.getKey())) {
                continue;
            }
            String text = entry.getValue().asText("");
            if (StrUtil.isNotBlank(text)) {
                raw.put(entry.getKey(), text.trim());
            }
        }
        return raw;
    }

    /**
     * 按属性类型转换 AI 给的值；转不了就丢弃这个值，不猜
     */
    private Map<String, Object> normalize(Map<String, Object> raw, List<AiOntologyPropertyDO> props) {
        Map<String, Object> result = new LinkedHashMap<>();
        Map<String, AiOntologyPropertyDO> propMap = props.stream()
                .collect(Collectors.toMap(AiOntologyPropertyDO::getCode, p -> p, (a, b) -> a));
        for (Map.Entry<String, Object> entry : raw.entrySet()) {
            AiOntologyPropertyDO prop = propMap.get(entry.getKey());
            if (prop == null) {
                continue;
            }
            String text = String.valueOf(entry.getValue()).trim();
            if (StrUtil.isBlank(text)) {
                continue;
            }
            String dataType = prop.getDataType();
            if (AiOntologyDataTypeEnum.NUMBER.getType().equals(dataType)) {
                String cleaned = text.replace(",", "").replace("¥", "").replace("元", "").trim();
                if (NumberUtil.isNumber(cleaned)) {
                    result.put(entry.getKey(), NumberUtil.parseNumber(cleaned));
                }
            } else if (AiOntologyDataTypeEnum.BOOL.getType().equals(dataType)) {
                if (Set.of("true", "1", "是", "yes").contains(text.toLowerCase())) {
                    result.put(entry.getKey(), Boolean.TRUE);
                } else if (Set.of("false", "0", "否", "no").contains(text.toLowerCase())) {
                    result.put(entry.getKey(), Boolean.FALSE);
                }
            } else {
                result.put(entry.getKey(), text);
            }
        }
        return result;
    }

    private boolean satisfyRequired(Map<String, Object> properties, List<AiOntologyPropertyDO> props) {
        for (AiOntologyPropertyDO prop : props) {
            if (Boolean.TRUE.equals(prop.getRequired()) && StrUtil.isEmptyIfStr(properties.get(prop.getCode()))) {
                return false;
            }
        }
        return true;
    }

    /**
     * 标题：标题属性 -> 第一个有值的文本属性，用于批内去重
     */
    private String buildTitle(AiOntologyObjectTypeDO type, List<AiOntologyPropertyDO> props,
                              Map<String, Object> properties) {
        String primary = type.getPrimaryPropertyCode();
        if (StrUtil.isNotBlank(primary) && properties.get(primary) != null) {
            return String.valueOf(properties.get(primary));
        }
        for (AiOntologyPropertyDO prop : props) {
            if (AiOntologyDataTypeEnum.TEXT.getType().equals(prop.getDataType())
                    && properties.get(prop.getCode()) != null) {
                return String.valueOf(properties.get(prop.getCode()));
            }
        }
        return "";
    }

    private String buildUserPrompt(AiOntologyObjectTypeDO type, List<AiOntologyPropertyDO> props,
                                   int count, String hint, LinkContext linkContext) {
        Map<String, List<String>> samples = sourceService.getSampleValues(type, props, 5);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("objectType", type.getName());
        payload.put("description", StrUtil.nullToEmpty(type.getDescription()));
        payload.put("sourceTable", StrUtil.nullToEmpty(type.getSourceTable()));
        payload.put("count", count);
        if (StrUtil.isNotBlank(hint)) {
            payload.put("requirement", StrUtil.trim(hint));
        }
        List<Map<String, Object>> propertyList = new ArrayList<>();
        for (AiOntologyPropertyDO prop : props) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("code", prop.getCode());
            map.put("name", prop.getName());
            map.put("dataType", prop.getDataType());
            map.put("required", Boolean.TRUE.equals(prop.getRequired()));
            if (StrUtil.isNotBlank(prop.getDescription())) {
                map.put("description", prop.getDescription());
            }
            // 枚举属性给出可选值，避免 AI 编出不存在的枚举
            if (AiOntologyDataTypeEnum.ENUM.getType().equals(prop.getDataType()) && prop.getEnumId() != null) {
                List<AiOntologyEnumValueDO> enumValues = schemaService.getEnumValueList(prop.getEnumId());
                if (CollUtil.isNotEmpty(enumValues)) {
                    map.put("options", enumValues.stream().map(AiOntologyEnumValueDO::getValue)
                            .collect(Collectors.toList()));
                }
            }
            List<String> propSamples = samples.get(prop.getCode());
            if (CollUtil.isNotEmpty(propSamples)) {
                map.put("samples", propSamples);
            }
            propertyList.add(map);
        }
        payload.put("properties", propertyList);
        // 关系上下文：关系类型 + 对端类型 + 已有对端实例候选
        if (!linkContext.isEmpty()) {
            List<Map<String, Object>> relationList = new ArrayList<>();
            for (AiOntologyLinkTypeDO linkType : linkContext.linkTypes) {
                AiOntologyObjectTypeDO peerType = linkContext.peerTypeByLinkType.get(linkType.getId());
                Map<String, Object> map = new LinkedHashMap<>();
                map.put("linkTypeId", linkType.getId());
                map.put("name", linkType.getName());
                map.put("code", StrUtil.nullToEmpty(linkType.getCode()));
                map.put("cardinality", StrUtil.nullToEmpty(linkType.getCardinality()));
                map.put("direction", Objects.equals(linkType.getSourceObjectTypeId(), type.getId()) ? "OUT" : "IN");
                map.put("peerType", peerType == null ? "" : peerType.getName());
                map.put("selfReference", Objects.equals(peerType == null ? null : peerType.getId(), type.getId()));
                List<AiOntologyObjectDO> candidates = linkContext.candidates.get(linkType.getId());
                if (CollUtil.isNotEmpty(candidates)) {
                    List<Map<String, Object>> peers = new ArrayList<>();
                    for (AiOntologyObjectDO peer : candidates) {
                        Map<String, Object> peerMap = new LinkedHashMap<>();
                        peerMap.put("id", peer.getId());
                        peerMap.put("name", StrUtil.blankToDefault(peer.getName(), peer.getCode()));
                        peers.add(peerMap);
                    }
                    map.put("peers", peers);
                }
                relationList.add(map);
            }
            payload.put("relations", relationList);
        }
        return JsonUtils.toJsonString(payload);
    }

    /**
     * 解析 AI 返回：去 markdown 围栏，取首尾大括号
     */
    private JsonNode parseAiJson(String answer) {
        if (StrUtil.isBlank(answer)) {
            return null;
        }
        String text = answer.trim();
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
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            return JsonUtils.parseObject(text.substring(start, end + 1), JsonNode.class);
        } catch (RuntimeException ex) {
            log.warn("[parseAiJson][AI 返回 JSON 解析失败] answer={}", StrUtil.maxLength(text, 500));
            return null;
        }
    }

}
