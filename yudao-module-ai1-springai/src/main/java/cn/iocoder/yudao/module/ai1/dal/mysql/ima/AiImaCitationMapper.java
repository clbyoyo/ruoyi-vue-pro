package cn.iocoder.yudao.module.ai1.dal.mysql.ima;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ima.AiImaCitationDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

/**
 * AI IMA 引用快照 Mapper
 */
@Mapper
public interface AiImaCitationMapper extends BaseMapperX<AiImaCitationDO> {

    default AiImaCitationDO selectByKnowledgeAndMedia(Long knowledgeId, String externalMediaId) {
        return selectOne(new LambdaQueryWrapperX<AiImaCitationDO>()
                .eq(AiImaCitationDO::getKnowledgeId, knowledgeId)
                .eq(AiImaCitationDO::getExternalMediaId, externalMediaId)
                .last("LIMIT 1"));
    }

    default List<AiImaCitationDO> selectByKnowledgeId(Long knowledgeId) {
        return selectList(new LambdaQueryWrapperX<AiImaCitationDO>()
                .eq(AiImaCitationDO::getKnowledgeId, knowledgeId));
    }

    default int deleteByKnowledgeId(Long knowledgeId) {
        return delete(new LambdaQueryWrapperX<AiImaCitationDO>()
                .eq(AiImaCitationDO::getKnowledgeId, knowledgeId));
    }

}
