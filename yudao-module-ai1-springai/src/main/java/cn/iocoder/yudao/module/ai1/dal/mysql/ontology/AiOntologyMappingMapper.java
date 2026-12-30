package cn.iocoder.yudao.module.ai1.dal.mysql.ontology;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyMappingDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface AiOntologyMappingMapper extends BaseMapperX<AiOntologyMappingDO> {

    default List<AiOntologyMappingDO> selectListByOntologyId(Long ontologyId) {
        return selectList(new LambdaQueryWrapperX<AiOntologyMappingDO>()
                .eq(AiOntologyMappingDO::getOntologyId, ontologyId)
                .orderByDesc(AiOntologyMappingDO::getId));
    }
}
