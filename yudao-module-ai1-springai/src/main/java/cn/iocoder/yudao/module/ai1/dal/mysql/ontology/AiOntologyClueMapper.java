package cn.iocoder.yudao.module.ai1.dal.mysql.ontology;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyClueDO;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface AiOntologyClueMapper extends BaseMapperX<AiOntologyClueDO> {

    default List<AiOntologyClueDO> selectListByOntologyId(Long ontologyId) {
        return selectList(new LambdaQueryWrapperX<AiOntologyClueDO>()
                .eq(AiOntologyClueDO::getOntologyId, ontologyId)
                .orderByDesc(AiOntologyClueDO::getId));
    }

    default AiOntologyClueDO selectByFingerprint(Long ontologyId, String fingerprint) {
        return selectOne(new LambdaQueryWrapperX<AiOntologyClueDO>()
                .eq(AiOntologyClueDO::getOntologyId, ontologyId)
                .eq(AiOntologyClueDO::getFingerprint, fingerprint)
                .last("LIMIT 1"));
    }

    default Long countByRule(Long ontologyId, String ruleCode) {
        return selectCount(new LambdaQueryWrapperX<AiOntologyClueDO>()
                .eq(AiOntologyClueDO::getOntologyId, ontologyId)
                .eq(AiOntologyClueDO::getRuleCode, ruleCode));
    }

    /**
     * 物理删除某规则的全部线索。
     * 线索表存在 uk_fp(tenant_id, ontology_id, fingerprint) 唯一键，若用逻辑删，
     * 之后重跑同规则会因指纹唯一键冲突而无法重新落库。
     */
    @Delete("DELETE FROM ai1_ontology_clue WHERE ontology_id = #{ontologyId} AND rule_code = #{ruleCode}")
    int deletePhysicalByRule(@Param("ontologyId") Long ontologyId, @Param("ruleCode") String ruleCode);
}
