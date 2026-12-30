package cn.iocoder.yudao.module.ai1.dal.mysql.ontology;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyEnumValueDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

@Mapper
public interface AiOntologyEnumValueMapper extends BaseMapperX<AiOntologyEnumValueDO> {

    default List<AiOntologyEnumValueDO> selectListByEnumId(Long enumId) {
        return selectList(new LambdaQueryWrapperX<AiOntologyEnumValueDO>()
                .eq(AiOntologyEnumValueDO::getEnumId, enumId)
                .orderByAsc(AiOntologyEnumValueDO::getSort)
                .orderByAsc(AiOntologyEnumValueDO::getId));
    }

    default List<AiOntologyEnumValueDO> selectListByEnumIds(Collection<Long> enumIds) {
        if (enumIds == null || enumIds.isEmpty()) {
            return java.util.Collections.emptyList();
        }
        return selectList(new LambdaQueryWrapperX<AiOntologyEnumValueDO>()
                .in(AiOntologyEnumValueDO::getEnumId, enumIds)
                .orderByAsc(AiOntologyEnumValueDO::getSort));
    }

    default int deleteByEnumId(Long enumId) {
        return delete(AiOntologyEnumValueDO::getEnumId, enumId);
    }

    default int deleteByOntologyId(Long ontologyId) {
        return delete(AiOntologyEnumValueDO::getOntologyId, ontologyId);
    }

}
