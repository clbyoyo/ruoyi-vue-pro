package cn.iocoder.yudao.module.ai1.dal.mysql.ontology;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyCqDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface AiOntologyCqMapper extends BaseMapperX<AiOntologyCqDO> {

    default List<AiOntologyCqDO> selectListByOntologyId(Long ontologyId) {
        return selectList(new LambdaQueryWrapperX<AiOntologyCqDO>()
                .eq(AiOntologyCqDO::getOntologyId, ontologyId)
                .orderByAsc(AiOntologyCqDO::getSort));
    }

    default AiOntologyCqDO selectByCode(Long ontologyId, String cqCode) {
        return selectOne(new LambdaQueryWrapperX<AiOntologyCqDO>()
                .eq(AiOntologyCqDO::getOntologyId, ontologyId)
                .eq(AiOntologyCqDO::getCqCode, cqCode)
                .last("LIMIT 1"));
    }
}
