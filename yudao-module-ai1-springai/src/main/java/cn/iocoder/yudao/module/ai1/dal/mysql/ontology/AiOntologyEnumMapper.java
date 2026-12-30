package cn.iocoder.yudao.module.ai1.dal.mysql.ontology;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyEnumDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface AiOntologyEnumMapper extends BaseMapperX<AiOntologyEnumDO> {

    default List<AiOntologyEnumDO> selectListByOntologyId(Long ontologyId) {
        return selectList(new LambdaQueryWrapperX<AiOntologyEnumDO>()
                .eq(AiOntologyEnumDO::getOntologyId, ontologyId)
                .orderByAsc(AiOntologyEnumDO::getId));
    }

    default int deleteByOntologyId(Long ontologyId) {
        return delete(AiOntologyEnumDO::getOntologyId, ontologyId);
    }

}
