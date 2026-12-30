package cn.iocoder.yudao.module.ai1.dal.mysql.ontology;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyRuleRunDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface AiOntologyRuleRunMapper extends BaseMapperX<AiOntologyRuleRunDO> {

    default List<AiOntologyRuleRunDO> selectListByOntologyId(Long ontologyId, String ruleCode, int limit) {
        LambdaQueryWrapperX<AiOntologyRuleRunDO> q = new LambdaQueryWrapperX<AiOntologyRuleRunDO>()
                .eq(AiOntologyRuleRunDO::getOntologyId, ontologyId);
        if (ruleCode != null && !ruleCode.isEmpty()) {
            q.eq(AiOntologyRuleRunDO::getRuleCode, ruleCode);
        }
        return selectList(q.orderByDesc(AiOntologyRuleRunDO::getId).last("LIMIT " + Math.max(1, Math.min(limit, 200))));
    }
}
