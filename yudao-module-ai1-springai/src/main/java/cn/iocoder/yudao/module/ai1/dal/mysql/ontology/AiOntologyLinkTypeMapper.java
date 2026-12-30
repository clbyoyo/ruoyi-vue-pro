package cn.iocoder.yudao.module.ai1.dal.mysql.ontology;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyLinkTypeDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface AiOntologyLinkTypeMapper extends BaseMapperX<AiOntologyLinkTypeDO> {

    default List<AiOntologyLinkTypeDO> selectListByOntologyId(Long ontologyId) {
        return selectList(new LambdaQueryWrapperX<AiOntologyLinkTypeDO>()
                .eq(AiOntologyLinkTypeDO::getOntologyId, ontologyId)
                .orderByAsc(AiOntologyLinkTypeDO::getSort)
                .orderByAsc(AiOntologyLinkTypeDO::getId));
    }

    default List<AiOntologyLinkTypeDO> selectListByObjectTypeId(Long objectTypeId) {
        return selectList(new LambdaQueryWrapperX<AiOntologyLinkTypeDO>()
                .and(w -> w.eq(AiOntologyLinkTypeDO::getSourceObjectTypeId, objectTypeId)
                        .or().eq(AiOntologyLinkTypeDO::getTargetObjectTypeId, objectTypeId)));
    }

    default Long selectCountByOntologyId(Long ontologyId) {
        return selectCount(AiOntologyLinkTypeDO::getOntologyId, ontologyId);
    }

    default int deleteByOntologyId(Long ontologyId) {
        return delete(new LambdaQueryWrapperX<AiOntologyLinkTypeDO>()
                .eq(AiOntologyLinkTypeDO::getOntologyId, ontologyId));
    }

}
