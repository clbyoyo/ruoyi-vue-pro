package cn.iocoder.yudao.module.ai1.dal.mysql.ontology;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyDO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyPageReqVO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface AiOntologyMapper extends BaseMapperX<AiOntologyDO> {

    default PageResult<AiOntologyDO> selectPage(AiOntologyPageReqVO reqVO) {
        return selectPage(reqVO, new LambdaQueryWrapperX<AiOntologyDO>()
                .likeIfPresent(AiOntologyDO::getName, reqVO.getName())
                .eqIfPresent(AiOntologyDO::getCode, reqVO.getCode())
                .eqIfPresent(AiOntologyDO::getStatus, reqVO.getStatus())
                .orderByAsc(AiOntologyDO::getId));
    }

    default List<AiOntologyDO> selectListAll() {
        return selectList(new LambdaQueryWrapperX<AiOntologyDO>()
                .orderByAsc(AiOntologyDO::getId));
    }

    default AiOntologyDO selectByCode(String code) {
        return selectOne(AiOntologyDO::getCode, code);
    }

}
