package cn.iocoder.yudao.module.ai1.dal.mysql.modeling;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.modeling.AiModelingSourceDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface AiModelingSourceMapper extends BaseMapperX<AiModelingSourceDO> {

    default List<AiModelingSourceDO> selectListByType(String type) {
        return selectList(new LambdaQueryWrapperX<AiModelingSourceDO>()
                .eqIfPresent(AiModelingSourceDO::getSourceType, type)
                .eq(AiModelingSourceDO::getStatus, 0)
                .orderByDesc(AiModelingSourceDO::getId));
    }
}
