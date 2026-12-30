package cn.iocoder.yudao.module.ai1.dal.mysql.ontology;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyObjectTypeDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface AiOntologyObjectTypeMapper extends BaseMapperX<AiOntologyObjectTypeDO> {

    default List<AiOntologyObjectTypeDO> selectListByOntologyId(Long ontologyId) {
        return selectList(new LambdaQueryWrapperX<AiOntologyObjectTypeDO>()
                .eq(AiOntologyObjectTypeDO::getOntologyId, ontologyId)
                .orderByAsc(AiOntologyObjectTypeDO::getSort)
                .orderByAsc(AiOntologyObjectTypeDO::getId));
    }

    default AiOntologyObjectTypeDO selectByCode(Long ontologyId, String code) {
        return selectOne(new LambdaQueryWrapperX<AiOntologyObjectTypeDO>()
                .eq(AiOntologyObjectTypeDO::getOntologyId, ontologyId)
                .eq(AiOntologyObjectTypeDO::getCode, code));
    }

    default Long selectCountByOntologyId(Long ontologyId) {
        return selectCount(AiOntologyObjectTypeDO::getOntologyId, ontologyId);
    }

}
