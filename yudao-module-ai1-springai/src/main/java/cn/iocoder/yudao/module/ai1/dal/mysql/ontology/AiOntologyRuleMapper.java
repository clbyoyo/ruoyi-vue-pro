package cn.iocoder.yudao.module.ai1.dal.mysql.ontology;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyRuleDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface AiOntologyRuleMapper extends BaseMapperX<AiOntologyRuleDO> {

    default List<AiOntologyRuleDO> selectListByOntologyId(Long ontologyId) {
        return selectList(new LambdaQueryWrapperX<AiOntologyRuleDO>()
                .eq(AiOntologyRuleDO::getOntologyId, ontologyId)
                .orderByAsc(AiOntologyRuleDO::getSort));
    }

    default AiOntologyRuleDO selectByCode(Long ontologyId, String ruleCode) {
        return selectOne(new LambdaQueryWrapperX<AiOntologyRuleDO>()
                .eq(AiOntologyRuleDO::getOntologyId, ontologyId)
                .eq(AiOntologyRuleDO::getRuleCode, ruleCode)
                .last("LIMIT 1"));
    }
}
