package cn.iocoder.yudao.module.ai1.dal.mysql.ontology;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyExtractLogDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface AiOntologyExtractLogMapper extends BaseMapperX<AiOntologyExtractLogDO> {

    default List<AiOntologyExtractLogDO> selectListByOntologyId(Long ontologyId, Long mappingId, int limit) {
        LambdaQueryWrapperX<AiOntologyExtractLogDO> q = new LambdaQueryWrapperX<AiOntologyExtractLogDO>()
                .eq(AiOntologyExtractLogDO::getOntologyId, ontologyId);
        if (mappingId != null && mappingId > 0) {
            q.eq(AiOntologyExtractLogDO::getMappingId, mappingId);
        }
        return selectList(q.orderByDesc(AiOntologyExtractLogDO::getId).last("LIMIT " + Math.max(1, Math.min(limit, 100))));
    }
}
