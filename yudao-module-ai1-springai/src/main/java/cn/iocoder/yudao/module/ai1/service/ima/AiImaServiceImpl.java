package cn.iocoder.yudao.module.ai1.service.ima;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.convert.Convert;
import cn.hutool.core.util.ObjUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.SecureUtil;
import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;
import cn.iocoder.yudao.framework.common.enums.CommonStatusEnum;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.ai1.controller.admin.ima.vo.*;
import cn.iocoder.yudao.module.ai1.controller.admin.knowledge.vo.chunk.AiKnowledgeChunkSearchRespVO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ima.AiImaAuthDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ima.AiImaCitationDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.knowledge.AiKnowledgeDO;
import cn.iocoder.yudao.module.ai1.dal.mysql.ima.AiImaAuthMapper;
import cn.iocoder.yudao.module.ai1.dal.mysql.ima.AiImaCitationMapper;
import cn.iocoder.yudao.module.ai1.dal.mysql.knowledge.AiKnowledgeMapper;
import cn.iocoder.yudao.module.ai1.enums.knowledge.AiKnowledgeSourceEnum;
import cn.iocoder.yudao.module.ai1.util.AiKnowledgeUtils;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.util.collection.CollectionUtils.convertList;
import static cn.iocoder.yudao.module.ai1.enums.ErrorCodeConstants.*;

/**
 * AI IMA 知识库 Service 实现类
 *
 * 对接 ima 官方 OpenAPI（openapi/wiki/v1，鉴权头 ima-openapi-clientid / ima-openapi-apikey）：
 * 1. 授权配置：每个用户保存 Client ID 与加密后的 API Key，保存前实时调用接口校验
 * 2. 远端知识库：列出当前账号可见的 ima 知识库，选择后引入本地知识库配置（source_type=IMA）
 * 3. 检索与引用：检索实时转发 ima search_knowledge，命中条目写入引用快照表，会话来源栏据此展示
 *
 * @author yudao
 */
@Service
@Slf4j
public class AiImaServiceImpl implements AiImaService {

    /**
     * ima 默认服务地址；测试时可通过 yudao.ai1.ima.base-url 覆盖
     */
    @Value("${yudao.ai1.ima.base-url:https://ima.qq.com}")
    private String baseUrl;

    @Value("${mybatis-plus.encryptor.password:}")
    private String encryptKey;

    @Resource
    private AiImaAuthMapper authMapper;
    @Resource
    private AiImaCitationMapper citationMapper;
    @Resource
    private AiKnowledgeMapper knowledgeMapper;

    // ========== 授权配置 ==========

    @Override
    public AiImaConfigRespVO getConfig(Long userId) {
        AiImaAuthDO auth = authMapper.selectByUserId(userId);
        if (auth == null) {
            return new AiImaConfigRespVO().setAuthorized(false);
        }
        return new AiImaConfigRespVO().setAuthorized(true).setClientId(auth.getClientId())
                .setApiKeyMasked(mask(decrypt(auth.getApiKey()))).setLastCheckTime(auth.getLastCheckTime());
    }

    @Override
    public AiImaConfigRespVO saveConfig(AiImaConfigSaveReqVO reqVO, Long userId) {
        String clientId = StrUtil.trimToEmpty(reqVO.getClientId());
        String apiKey = StrUtil.trimToEmpty(reqVO.getApiKey());
        if (StrUtil.isBlank(clientId) || StrUtil.isBlank(apiKey)) {
            throw exception(IMA_CONFIG_INVALID, "Client ID 与 API Key 均不能为空");
        }
        // 1. 实时校验：拉取 1 个可见知识库，确认凭证有效
        try {
            post(clientId, apiKey, "search_knowledge_base", buildSearchKbBody("", 1));
        } catch (ServiceException ex) {
            throw exception(IMA_AUTH_FAILED, ex.getMessage());
        }
        // 2. 保存授权信息（API Key AES 加密），同用户仅保留一条
        AiImaAuthDO auth = authMapper.selectByUserId(userId);
        AiImaAuthDO update = new AiImaAuthDO().setUserId(userId).setClientId(clientId)
                .setApiKey(encrypt(apiKey)).setLastCheckTime(LocalDateTime.now());
        if (auth == null) {
            authMapper.insert(update);
        } else {
            update.setId(auth.getId());
            authMapper.updateById(update);
        }
        return getConfig(userId);
    }

    @Override
    public void removeConfig(Long userId) {
        AiImaAuthDO auth = authMapper.selectByUserId(userId);
        if (auth != null) {
            authMapper.deleteById(auth.getId());
        }
    }

    @Override
    public AiImaTestRespVO testConfig(String clientId, String apiKey, Long userId) {
        String useClientId = StrUtil.trimToEmpty(clientId);
        String useApiKey = StrUtil.trimToEmpty(apiKey);
        if (StrUtil.isBlank(useClientId) || StrUtil.isBlank(useApiKey)) {
            AiImaAuthDO auth = authMapper.selectByUserId(userId);
            if (auth == null) {
                return new AiImaTestRespVO().setOk(false).setMessage("尚未保存 IMA 授权信息");
            }
            useClientId = auth.getClientId();
            useApiKey = decrypt(auth.getApiKey());
        }
        try {
            Map<String, Object> data = post(useClientId, useApiKey, "search_knowledge_base", buildSearchKbBody("", 20));
            List<Map<String, Object>> list = extractList(data, "info_list", "knowledge_base_list", "list");
            return new AiImaTestRespVO().setOk(true).setKnowledgeCount(list.size())
                    .setMessage("授权校验成功，当前账号可见 " + list.size() + " 个知识库（第一页）");
        } catch (ServiceException ex) {
            return new AiImaTestRespVO().setOk(false).setMessage(ex.getMessage());
        }
    }

    // ========== 远端知识库列表、引入 ==========

    @Override
    public List<AiImaKnowledgeRespVO> listKnowledgeBases(Long userId, String query) {
        AiImaAuthDO auth = requireAuth(userId);
        Map<String, AiKnowledgeDO> localMap = new HashMap<>();
        for (AiKnowledgeDO knowledge : knowledgeMapper.selectListBySourceType(AiKnowledgeSourceEnum.IMA.getValue())) {
            if (StrUtil.isNotBlank(knowledge.getExternalId())) {
                localMap.putIfAbsent(knowledge.getExternalId(), knowledge);
            }
        }
        // 分页拉取：最多 5 页（100 条），避免过多请求
        List<AiImaKnowledgeRespVO> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String cursor = "";
        for (int page = 0; page < 5; page++) {
            Map<String, Object> data = post(auth.getClientId(), decrypt(auth.getApiKey()), "search_knowledge_base",
                    buildSearchKbBody(StrUtil.nullToEmpty(query), 20, cursor));
            List<Map<String, Object>> list = extractList(data, "info_list", "knowledge_base_list", "list");
            for (Map<String, Object> item : list) {
                String id = firstStr(item, "id", "kb_id", "knowledge_base_id");
                if (StrUtil.isBlank(id) || !seen.add(id)) {
                    continue;
                }
                AiKnowledgeDO local = localMap.get(id);
                result.add(new AiImaKnowledgeRespVO().setId(id)
                        .setName(firstStr(item, "name", "kb_name", "knowledge_base_name", "title"))
                        .setDescription(firstStr(item, "description", "desc", "summary"))
                        .setCoverUrl(firstStr(item, "cover_url", "cover", "avatar"))
                        .setImported(local != null).setKnowledgeId(local != null ? local.getId() : null));
            }
            boolean isEnd = Convert.toBool(data.get("is_end"), Boolean.TRUE);
            String nextCursor = firstStr(data, "next_cursor", "cursor");
            if (isEnd || StrUtil.isBlank(nextCursor) || nextCursor.equals(cursor)) {
                break;
            }
            cursor = nextCursor;
        }
        return result;
    }

    @Override
    public AiImaImportRespVO importKnowledgeBases(List<String> ids, Long userId) {
        List<String> distinctIds = new ArrayList<>(new LinkedHashSet<>(CollUtil.emptyIfNull(ids)));
        distinctIds.removeIf(StrUtil::isBlank);
        if (distinctIds.isEmpty()) {
            throw exception(IMA_KNOWLEDGE_ID_EMPTY);
        }
        AiImaAuthDO auth = requireAuth(userId);
        // 1. 查询远端知识库详情（1-20 个一批）
        Map<String, Map<String, Object>> detailMap = new HashMap<>();
        for (int from = 0; from < distinctIds.size(); from += 20) {
            List<String> chunk = distinctIds.subList(from, Math.min(distinctIds.size(), from + 20));
            Map<String, Object> data = post(auth.getClientId(), decrypt(auth.getApiKey()), "get_knowledge_base",
                    Collections.singletonMap("ids", chunk));
            Object infos = data.get("infos");
            if (infos instanceof Map<?, ?> map) {
                map.forEach((k, v) -> {
                    if (v instanceof Map<?, ?> item) {
                        detailMap.put(String.valueOf(k), toMap(item));
                    }
                });
            } else if (infos instanceof List<?> list) {
                for (Object v : list) {
                    if (v instanceof Map<?, ?> item) {
                        Map<String, Object> m = toMap(item);
                        String id = firstStr(m, "id", "kb_id", "knowledge_base_id");
                        if (StrUtil.isNotBlank(id)) {
                            detailMap.put(id, m);
                        }
                    }
                }
            }
        }
        // 2. 逐个引入：同租户同外部编号已存在则跳过
        List<AiKnowledgeDO> existImaList = knowledgeMapper.selectListBySourceType(AiKnowledgeSourceEnum.IMA.getValue());
        Set<String> existExternalIds = new HashSet<>(convertList(existImaList, AiKnowledgeDO::getExternalId));
        AiImaImportRespVO resp = new AiImaImportRespVO();
        for (String id : distinctIds) {
            if (existExternalIds.contains(id)) {
                resp.setSkippedCount(resp.getSkippedCount() + 1);
                continue;
            }
            Map<String, Object> detail = detailMap.getOrDefault(id, Collections.emptyMap());
            String name = firstStr(detail, "name", "kb_name", "knowledge_base_name", "title");
            if (StrUtil.isBlank(name)) {
                name = "IMA知识库-" + StrUtil.maxLength(id, 24);
            }
            String description = firstStr(detail, "description", "desc", "summary");
            String coverUrl = firstStr(detail, "cover_url", "cover", "avatar");
            AiKnowledgeDO knowledge = new AiKnowledgeDO()
                    .setName(StrUtil.maxLength(name, 100))
                    .setDescription(StrUtil.maxLength(description, 500))
                    .setAvatar(coverUrl)
                    .setSourceType(AiKnowledgeSourceEnum.IMA.getValue())
                    .setExternalId(id)
                    .setUserId(userId)
                    .setPublicStatus(false)
                    .setStatus(CommonStatusEnum.ENABLE.getStatus())
                    .setEmbeddingModelId(null)
                    .setRetrievalMode("IMA")
                    .setSearchIndexStatus(0)
                    .setSearchConfig(AiKnowledgeUtils.fillSearchConfig(null));
            knowledgeMapper.insert(knowledge);
            existExternalIds.add(id);
            resp.getKnowledgeIds().add(knowledge.getId());
            resp.setImportedCount(resp.getImportedCount() + 1);
        }
        return resp;
    }

    // ========== 检索与引用 ==========

    @Override
    public AiKnowledgeChunkSearchRespVO searchKnowledge(AiKnowledgeDO knowledge, String query, int topK,
                                                        AiKnowledgeDO.SearchConfig effectiveConfig) {
        long start = System.currentTimeMillis();
        AiImaAuthDO auth = requireAuth(knowledge.getUserId());
        if (StrUtil.isBlank(knowledge.getExternalId())) {
            throw exception(IMA_KNOWLEDGE_NOT_FOUND, knowledge.getName());
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("query", query);
        body.put("cursor", "");
        body.put("knowledge_base_id", knowledge.getExternalId());
        Map<String, Object> data;
        try {
            data = post(auth.getClientId(), decrypt(auth.getApiKey()), "search_knowledge", body);
        } catch (ServiceException ex) {
            throw exception(KNOWLEDGE_SEARCH_FAIL, ex.getMessage());
        }
        List<Map<String, Object>> list = extractList(data, "info_list", "knowledge_list", "list");
        List<AiKnowledgeChunkSearchRespVO.Item> items = new ArrayList<>();
        Set<String> seenMedia = new HashSet<>();
        int index = 0;
        for (Map<String, Object> hit : list) {
            if (items.size() >= Math.max(1, topK)) {
                break;
            }
            String mediaId = firstStr(hit, "media_id", "mediaId", "id");
            String title = firstStr(hit, "title", "media_name", "name", "doc_title");
            String content = firstStr(hit, "highlight_content", "content", "snippet", "summary", "highlight");
            if (StrUtil.isBlank(mediaId)) {
                continue;
            }
            if (!seenMedia.add(mediaId)) {
                continue;
            }
            if (StrUtil.isBlank(title)) {
                title = "IMA 条目 " + StrUtil.maxLength(mediaId, 20);
            }
            String url = firstStr(hit, "url", "web_url", "link");
            if (StrUtil.isBlank(url)) {
                Object urlInfo = hit.get("url_info");
                if (urlInfo instanceof Map<?, ?> m) {
                    url = firstStr(toMap(m), "url");
                }
            }
            if (StrUtil.isBlank(content)) {
                content = title;
            }
            double score = Math.max(0.01, 1.0 - index * 0.01);
            AiImaCitationDO citation = upsertCitation(knowledge.getId(), mediaId, title, url, content, score);
            AiKnowledgeChunkSearchRespVO.Item item = new AiKnowledgeChunkSearchRespVO.Item()
                    .setChunkId(AiImaCitationDO.toChunkId(citation.getId()))
                    .setKnowledgeId(knowledge.getId())
                    .setDocumentId(null)
                    .setDocumentName(title)
                    .setContent(content)
                    .setContentLength(content.length())
                    .setTokens(0)
                    .setSort(index)
                    .setParagraphIndex(index)
                    .setSource(10)
                    .setScore(score)
                    .setRoute("IMA")
                    .setNeighborBefore(Collections.emptyList())
                    .setNeighborAfter(Collections.emptyList())
                    .setImages(Collections.emptyList());
            items.add(item);
            index++;
        }
        long total = System.currentTimeMillis() - start;
        Map<String, Long> costMs = new LinkedHashMap<>();
        costMs.put("total", total);
        AiKnowledgeChunkSearchRespVO resp = new AiKnowledgeChunkSearchRespVO()
                .setMode("IMA").setDegraded(false).setDegradeReasons(new ArrayList<>())
                .setEffective(new AiKnowledgeChunkSearchRespVO.Effective().setRetrievalMode("IMA")
                        .setSearchConfig(effectiveConfig).setRerankModelId(null))
                .setDiagnostics(new AiKnowledgeChunkSearchRespVO.Diagnostics()
                        .setVectorCount(0).setKeywordCount(items.size()).setFusedCount(items.size())
                        .setRerankCount(0).setCostMs(costMs))
                .setList(items);
        return resp;
    }

    private AiImaCitationDO upsertCitation(Long knowledgeId, String mediaId, String title, String url,
                                           String content, Double score) {
        AiImaCitationDO existing = citationMapper.selectByKnowledgeAndMedia(knowledgeId, mediaId);
        if (existing != null) {
            AiImaCitationDO update = new AiImaCitationDO().setId(existing.getId()).setTitle(StrUtil.maxLength(title, 500))
                    .setUrl(StrUtil.maxLength(url, 1000)).setContent(content).setScore(score);
            citationMapper.updateById(update);
            return update;
        }
        AiImaCitationDO citation = new AiImaCitationDO().setKnowledgeId(knowledgeId).setExternalMediaId(mediaId)
                .setTitle(StrUtil.maxLength(title, 500)).setUrl(StrUtil.maxLength(url, 1000))
                .setContent(content).setScore(score);
        citationMapper.insert(citation);
        return citation;
    }

    @Override
    public Map<Long, AiImaCitationDO> getCitationMap(Collection<Long> citationIds) {
        if (CollUtil.isEmpty(citationIds)) {
            return Collections.emptyMap();
        }
        Map<Long, AiImaCitationDO> result = new HashMap<>();
        for (AiImaCitationDO citation : citationMapper.selectByIds(citationIds)) {
            result.put(citation.getId(), citation);
        }
        return result;
    }

    @Override
    public void deleteCitationsByKnowledgeId(Long knowledgeId) {
        citationMapper.deleteByKnowledgeId(knowledgeId);
    }

    // ========== ima OpenAPI ==========

    private AiImaAuthDO requireAuth(Long userId) {
        AiImaAuthDO auth = authMapper.selectByUserId(userId);
        if (auth == null) {
            throw exception(IMA_NOT_AUTHORIZED);
        }
        return auth;
    }

    private static Map<String, Object> buildSearchKbBody(String query, int limit) {
        return buildSearchKbBody(query, limit, "");
    }

    private static Map<String, Object> buildSearchKbBody(String query, int limit, String cursor) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("query", StrUtil.nullToEmpty(query));
        body.put("cursor", StrUtil.nullToEmpty(cursor));
        body.put("limit", limit);
        return body;
    }

    /**
     * 调用 ima OpenAPI：POST {baseUrl}/openapi/wiki/v1/{path}；返回 data 对象
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> post(String clientId, String apiKey, String path, Map<String, Object> body) {
        String url = StrUtil.removeSuffix(baseUrl, "/") + "/openapi/wiki/v1/" + path;
        HttpResponse response;
        try {
            response = HttpRequest.post(url)
                    .header("ima-openapi-clientid", clientId)
                    .header("ima-openapi-apikey", apiKey)
                    .header("ima-openapi-ctx", "yudao-ai-admin/1.0")
                    .header("Content-Type", "application/json")
                    .body(JsonUtils.toJsonString(body))
                    .timeout(20000)
                    .execute();
        } catch (Exception ex) {
            log.warn("[ima][{} 请求异常]", path, ex);
            throw exception(IMA_API_ERROR, "网络请求失败：" + ex.getMessage());
        }
        String text = response.body();
        if (!response.isOk()) {
            throw exception(IMA_API_ERROR, "HTTP " + response.getStatus() + " " + StrUtil.maxLength(StrUtil.nullToEmpty(text), 160));
        }
        Map<String, Object> root;
        try {
            root = JsonUtils.parseMap(text);
        } catch (Exception ex) {
            throw exception(IMA_API_ERROR, "响应不是合法 JSON：" + StrUtil.maxLength(StrUtil.nullToEmpty(text), 160));
        }
        if (root == null) {
            throw exception(IMA_API_ERROR, "响应为空");
        }
        Object codeVal = root.get("code") != null ? root.get("code") : root.get("retcode");
        if (codeVal != null) {
            int code = Convert.toInt(codeVal, -1);
            if (code != 0) {
                String msg = firstStr(root, "msg", "errmsg", "message");
                throw exception(IMA_API_ERROR, "[" + code + "]" + StrUtil.nullToEmpty(msg));
            }
        }
        Object data = root.get("data");
        if (data instanceof Map<?, ?> map) {
            return toMap(map);
        }
        return root;
    }

    private static Map<String, Object> toMap(Map<?, ?> map) {
        Map<String, Object> result = new LinkedHashMap<>();
        map.forEach((k, v) -> result.put(String.valueOf(k), v));
        return result;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> extractList(Map<String, Object> data, String... keys) {
        if (data == null) {
            return Collections.emptyList();
        }
        for (String key : keys) {
            Object value = data.get(key);
            if (value instanceof List<?> list) {
                List<Map<String, Object>> result = new ArrayList<>();
                for (Object item : list) {
                    if (item instanceof Map<?, ?> map) {
                        result.add(toMap(map));
                    }
                }
                return result;
            }
        }
        return Collections.emptyList();
    }

    private static String firstStr(Map<String, Object> map, String... keys) {
        if (map == null) {
            return "";
        }
        for (String key : keys) {
            Object value = map.get(key);
            if (value != null && StrUtil.isNotBlank(String.valueOf(value))) {
                return String.valueOf(value).trim();
            }
        }
        return "";
    }

    private static String mask(String value) {
        if (StrUtil.isBlank(value)) {
            return "";
        }
        if (value.length() <= 8) {
            return "****";
        }
        return value.substring(0, 4) + "****" + value.substring(value.length() - 4);
    }

    private String encrypt(String raw) {
        if (raw == null || raw.isEmpty() || StrUtil.isBlank(encryptKey)) {
            return raw;
        }
        return SecureUtil.aes(encryptKey.getBytes()).encryptBase64(raw);
    }

    private String decrypt(String stored) {
        if (stored == null || stored.isEmpty() || StrUtil.isBlank(encryptKey)) {
            return stored;
        }
        try {
            return SecureUtil.aes(encryptKey.getBytes()).decryptStr(stored);
        } catch (Exception ex) {
            return stored;
        }
    }

}
