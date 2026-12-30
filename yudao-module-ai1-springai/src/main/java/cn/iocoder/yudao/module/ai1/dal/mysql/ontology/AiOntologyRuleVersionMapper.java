package cn.iocoder.yudao.module.ai1.dal.mysql.ontology;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyRuleVersionDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface AiOntologyRuleVersionMapper extends BaseMapperX<AiOntologyRuleVersionDO> {

    default List<AiOntologyRuleVersionDO> selectListByOntologyId(Long ontologyId) {
        return selectList(new LambdaQueryWrapperX<AiOntologyRuleVersionDO>()
                .eq(AiOntologyRuleVersionDO::getOntologyId, ontologyId)
                .orderByDesc(AiOntologyRuleVersionDO::getVersionNo));
    }
}
