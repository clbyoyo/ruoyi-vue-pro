package cn.iocoder.yudao.module.ai1.dal.mysql.ontology;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyVersionDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface AiOntologyVersionMapper extends BaseMapperX<AiOntologyVersionDO> {

    default List<AiOntologyVersionDO> selectListByOntologyId(Long ontologyId) {
        return selectList(new LambdaQueryWrapperX<AiOntologyVersionDO>()
                .eq(AiOntologyVersionDO::getOntologyId, ontologyId)
                .orderByDesc(AiOntologyVersionDO::getId));
    }

    default AiOntologyVersionDO selectLatest(Long ontologyId) {
        return selectOne(new LambdaQueryWrapperX<AiOntologyVersionDO>()
                .eq(AiOntologyVersionDO::getOntologyId, ontologyId)
                .orderByDesc(AiOntologyVersionDO::getId)
                .last("LIMIT 1"));
    }

    default Long selectCountByOntologyId(Long ontologyId) {
        return selectCount(new LambdaQueryWrapperX<AiOntologyVersionDO>()
                .eq(AiOntologyVersionDO::getOntologyId, ontologyId));
    }

    default int deleteByOntologyId(Long ontologyId) {
        return delete(AiOntologyVersionDO::getOntologyId, ontologyId);
    }

}
