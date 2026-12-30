package cn.iocoder.yudao.module.ai1.service.ima;

import cn.iocoder.yudao.module.ai1.controller.admin.ima.vo.*;
import cn.iocoder.yudao.module.ai1.controller.admin.knowledge.vo.chunk.AiKnowledgeChunkSearchRespVO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ima.AiImaCitationDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.knowledge.AiKnowledgeDO;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * AI IMA 知识库 Service：授权配置、远端知识库浏览/引入、云端检索与引用快照
 */
public interface AiImaService {

    AiImaConfigRespVO getConfig(Long userId);

    AiImaConfigRespVO saveConfig(AiImaConfigSaveReqVO reqVO, Long userId);

    void removeConfig(Long userId);

    AiImaTestRespVO testConfig(String clientId, String apiKey, Long userId);

    List<AiImaKnowledgeRespVO> listKnowledgeBases(Long userId, String query);

    AiImaImportRespVO importKnowledgeBases(List<String> ids, Long userId);

    /**
     * 检索 IMA 知识库，命中条目写入引用快照并返回与本地检索一致的结构
     */
    AiKnowledgeChunkSearchRespVO searchKnowledge(AiKnowledgeDO knowledge, String query, int topK,
                                                 AiKnowledgeDO.SearchConfig effectiveConfig);

    /**
     * 批量查询引用快照：key 为快照 id（非合成 chunkId）
     */
    Map<Long, AiImaCitationDO> getCitationMap(Collection<Long> citationIds);

    void deleteCitationsByKnowledgeId(Long knowledgeId);

}
