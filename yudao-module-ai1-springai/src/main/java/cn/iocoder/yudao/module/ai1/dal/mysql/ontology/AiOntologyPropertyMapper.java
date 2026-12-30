package cn.iocoder.yudao.module.ai1.dal.mysql.ontology;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyPropertyDO;
import cn.hutool.core.collection.CollUtil;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.Collections;
import java.util.List;

@Mapper
public interface AiOntologyPropertyMapper extends BaseMapperX<AiOntologyPropertyDO> {

    default List<AiOntologyPropertyDO> selectListByObjectTypeId(Long objectTypeId) {
        return selectList(new LambdaQueryWrapperX<AiOntologyPropertyDO>()
                .eq(AiOntologyPropertyDO::getObjectTypeId, objectTypeId)
                .orderByAsc(AiOntologyPropertyDO::getSort)
                .orderByAsc(AiOntologyPropertyDO::getId));
    }

    default List<AiOntologyPropertyDO> selectListByObjectTypeIds(Collection<Long> objectTypeIds) {
        if (CollUtil.isEmpty(objectTypeIds)) {
            return Collections.emptyList();
        }
        return selectList(new LambdaQueryWrapperX<AiOntologyPropertyDO>()
                .in(AiOntologyPropertyDO::getObjectTypeId, objectTypeIds)
                .orderByAsc(AiOntologyPropertyDO::getSort)
                .orderByAsc(AiOntologyPropertyDO::getId));
    }

    default List<AiOntologyPropertyDO> selectListByOntologyId(Long ontologyId) {
        return selectList(new LambdaQueryWrapperX<AiOntologyPropertyDO>()
                .eq(AiOntologyPropertyDO::getOntologyId, ontologyId)
                .orderByAsc(AiOntologyPropertyDO::getSort));
    }

    default AiOntologyPropertyDO selectByCode(Long objectTypeId, String code) {
        return selectOne(new LambdaQueryWrapperX<AiOntologyPropertyDO>()
                .eq(AiOntologyPropertyDO::getObjectTypeId, objectTypeId)
                .eq(AiOntologyPropertyDO::getCode, code));
    }

    default int deleteByObjectTypeId(Long objectTypeId) {
        return delete(new LambdaQueryWrapperX<AiOntologyPropertyDO>()
                .eq(AiOntologyPropertyDO::getObjectTypeId, objectTypeId));
    }

    default int deleteByOntologyId(Long ontologyId) {
        return delete(new LambdaQueryWrapperX<AiOntologyPropertyDO>()
                .eq(AiOntologyPropertyDO::getOntologyId, ontologyId));
    }

}
