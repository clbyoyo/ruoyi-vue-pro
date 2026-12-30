package cn.iocoder.yudao.module.ai1.dal.mysql.ontology;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyQaLogDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface AiOntologyQaLogMapper extends BaseMapperX<AiOntologyQaLogDO> {

    default List<AiOntologyQaLogDO> selectListByOntologyId(Long ontologyId, Long userId, Integer limit) {
        return selectList(new LambdaQueryWrapperX<AiOntologyQaLogDO>()
                .eq(AiOntologyQaLogDO::getOntologyId, ontologyId)
                .eqIfPresent(AiOntologyQaLogDO::getUserId, userId)
                .orderByDesc(AiOntologyQaLogDO::getId)
                .last("LIMIT " + (limit == null || limit <= 0 ? 10 : Math.min(limit, 50))));
    }

}
