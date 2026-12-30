package cn.iocoder.yudao.module.ai1.dal.mysql.modeling;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.modeling.AiModelingModelDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface AiModelingModelMapper extends BaseMapperX<AiModelingModelDO> {

    default List<AiModelingModelDO> selectListByCondition(String keyword, String status) {
        return selectList(new LambdaQueryWrapperX<AiModelingModelDO>()
                .and(keyword != null && !keyword.isBlank(), w -> w
                        .like(AiModelingModelDO::getName, keyword)
                        .or()
                        .like(AiModelingModelDO::getCode, keyword))
                .eqIfPresent(AiModelingModelDO::getStatus, status)
                .orderByDesc(AiModelingModelDO::getId));
    }

    default AiModelingModelDO selectByCode(String code) {
        return selectOne(new LambdaQueryWrapperX<AiModelingModelDO>()
                .eq(AiModelingModelDO::getCode, code)
                .last("LIMIT 1"));
    }

    default List<AiModelingModelDO> selectPublishedList() {
        return selectList(new LambdaQueryWrapperX<AiModelingModelDO>()
                .eq(AiModelingModelDO::getStatus, "PUBLISHED")
                .orderByDesc(AiModelingModelDO::getUpdateTime));
    }
}
