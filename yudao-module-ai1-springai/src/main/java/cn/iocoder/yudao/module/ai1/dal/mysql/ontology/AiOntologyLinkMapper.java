package cn.iocoder.yudao.module.ai1.dal.mysql.ontology;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyLinkDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface AiOntologyLinkMapper extends BaseMapperX<AiOntologyLinkDO> {

    default List<AiOntologyLinkDO> selectListByOntologyId(Long ontologyId) {
        return selectList(AiOntologyLinkDO::getOntologyId, ontologyId);
    }

    default List<AiOntologyLinkDO> selectListByLinkTypeId(Long linkTypeId) {
        return selectList(AiOntologyLinkDO::getLinkTypeId, linkTypeId);
    }

    default List<AiOntologyLinkDO> selectListByObjectId(Long objectId) {
        return selectList(new LambdaQueryWrapperX<AiOntologyLinkDO>()
                .and(w -> w.eq(AiOntologyLinkDO::getSourceObjectId, objectId)
                        .or().eq(AiOntologyLinkDO::getTargetObjectId, objectId)));
    }

    default AiOntologyLinkDO selectByTriple(Long linkTypeId, Long sourceObjectId, Long targetObjectId) {
        return selectOne(new LambdaQueryWrapperX<AiOntologyLinkDO>()
                .eq(AiOntologyLinkDO::getLinkTypeId, linkTypeId)
                .eq(AiOntologyLinkDO::getSourceObjectId, sourceObjectId)
                .eq(AiOntologyLinkDO::getTargetObjectId, targetObjectId));
    }

    default int deleteByObjectId(Long objectId) {
        return delete(new LambdaQueryWrapperX<AiOntologyLinkDO>()
                .and(w -> w.eq(AiOntologyLinkDO::getSourceObjectId, objectId)
                        .or().eq(AiOntologyLinkDO::getTargetObjectId, objectId)));
    }

    default int deleteByOntologyId(Long ontologyId) {
        return delete(AiOntologyLinkDO::getOntologyId, ontologyId);
    }

}
