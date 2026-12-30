package cn.iocoder.yudao.module.ai1.dal.mysql.modeling;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.modeling.AiModelingModelVersionDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface AiModelingModelVersionMapper extends BaseMapperX<AiModelingModelVersionDO> {

    default List<AiModelingModelVersionDO> selectByModelId(Long modelId) {
        return selectList(new LambdaQueryWrapperX<AiModelingModelVersionDO>()
                .eq(AiModelingModelVersionDO::getModelId, modelId)
                .orderByDesc(AiModelingModelVersionDO::getVersion)
                .orderByDesc(AiModelingModelVersionDO::getId));
    }

    default AiModelingModelVersionDO selectByModelAndVersion(Long modelId, Integer version) {
        return selectOne(new LambdaQueryWrapperX<AiModelingModelVersionDO>()
                .eq(AiModelingModelVersionDO::getModelId, modelId)
                .eq(AiModelingModelVersionDO::getVersion, version)
                .last("LIMIT 1"));
    }
}
