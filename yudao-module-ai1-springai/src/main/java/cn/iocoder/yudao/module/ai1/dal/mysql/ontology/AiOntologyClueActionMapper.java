package cn.iocoder.yudao.module.ai1.dal.mysql.ontology;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyClueActionDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface AiOntologyClueActionMapper extends BaseMapperX<AiOntologyClueActionDO> {

    default List<AiOntologyClueActionDO> selectListByClueId(Long clueId) {
        return selectList(new LambdaQueryWrapperX<AiOntologyClueActionDO>()
                .eq(AiOntologyClueActionDO::getClueId, clueId)
                .orderByAsc(AiOntologyClueActionDO::getId));
    }

    @org.apache.ibatis.annotations.Delete("DELETE FROM ai1_ontology_clue_action WHERE clue_id = #{clueId}")
    int deletePhysicalByClueId(@Param("clueId") Long clueId);

    @org.apache.ibatis.annotations.Delete("DELETE FROM ai1_ontology_clue_action WHERE ontology_id = #{ontologyId}")
    int deletePhysicalByOntologyId(@Param("ontologyId") Long ontologyId);
}
