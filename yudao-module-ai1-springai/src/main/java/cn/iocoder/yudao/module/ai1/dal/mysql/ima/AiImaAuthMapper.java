package cn.iocoder.yudao.module.ai1.dal.mysql.ima;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ima.AiImaAuthDO;
import org.apache.ibatis.annotations.Mapper;

/**
 * AI IMA 授权 Mapper
 */
@Mapper
public interface AiImaAuthMapper extends BaseMapperX<AiImaAuthDO> {

    default AiImaAuthDO selectByUserId(Long userId) {
        return selectOne(new LambdaQueryWrapperX<AiImaAuthDO>()
                .eq(AiImaAuthDO::getUserId, userId)
                .orderByDesc(AiImaAuthDO::getId)
                .last("LIMIT 1"));
    }

}
