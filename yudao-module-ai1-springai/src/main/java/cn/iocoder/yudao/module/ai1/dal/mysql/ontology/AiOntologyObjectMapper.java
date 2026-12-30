package cn.iocoder.yudao.module.ai1.dal.mysql.ontology;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyObjectDO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyObjectPageReqVO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface AiOntologyObjectMapper extends BaseMapperX<AiOntologyObjectDO> {

    default PageResult<AiOntologyObjectDO> selectPage(AiOntologyObjectPageReqVO reqVO) {
        return selectPage(reqVO, new LambdaQueryWrapperX<AiOntologyObjectDO>()
                .eq(AiOntologyObjectDO::getOntologyId, reqVO.getOntologyId())
                .eqIfPresent(AiOntologyObjectDO::getObjectTypeId, reqVO.getObjectTypeId())
                .likeIfPresent(AiOntologyObjectDO::getName, reqVO.getName())
                .eqIfPresent(AiOntologyObjectDO::getCode, reqVO.getCode())
                .eqIfPresent(AiOntologyObjectDO::getSource, reqVO.getSource())
                .orderByDesc(AiOntologyObjectDO::getId));
    }

    default List<AiOntologyObjectDO> selectListByOntologyId(Long ontologyId, Integer limit) {
        return selectList(new LambdaQueryWrapperX<AiOntologyObjectDO>()
                .eq(AiOntologyObjectDO::getOntologyId, ontologyId)
                .orderByAsc(AiOntologyObjectDO::getId)
                .last("LIMIT " + limit));
    }

    default List<AiOntologyObjectDO> selectListByObjectTypeId(Long objectTypeId) {
        return selectList(new LambdaQueryWrapperX<AiOntologyObjectDO>()
                .eq(AiOntologyObjectDO::getObjectTypeId, objectTypeId)
                .orderByDesc(AiOntologyObjectDO::getId));
    }

    default Long selectCountByObjectTypeId(Long objectTypeId) {
        return selectCount(AiOntologyObjectDO::getObjectTypeId, objectTypeId);
    }

    default Long selectCountByOntologyId(Long ontologyId) {
        return selectCount(AiOntologyObjectDO::getOntologyId, ontologyId);
    }

    default int deleteByOntologyId(Long ontologyId) {
        return delete(new LambdaQueryWrapperX<AiOntologyObjectDO>()
                .eq(AiOntologyObjectDO::getOntologyId, ontologyId));
    }

}
