package cn.iocoder.yudao.module.ai1.dal.mysql.modeling;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.ai1.dal.dataobject.modeling.AiModelingPermDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.Collection;
import java.util.List;

@Mapper
public interface AiModelingPermMapper extends BaseMapperX<AiModelingPermDO> {

    default List<AiModelingPermDO> selectByRoleId(Long roleId) {
        return selectList(new LambdaQueryWrapperX<AiModelingPermDO>()
                .eq(AiModelingPermDO::getRoleId, roleId)
                .orderByAsc(AiModelingPermDO::getResourceType)
                .orderByAsc(AiModelingPermDO::getResourceKey));
    }

    default List<AiModelingPermDO> selectByRoleIds(Collection<Long> roleIds) {
        if (roleIds == null || roleIds.isEmpty()) {
            return List.of();
        }
        return selectList(new LambdaQueryWrapperX<AiModelingPermDO>()
                .in(AiModelingPermDO::getRoleId, roleIds));
    }

    default void deleteByRoleId(Long roleId) {
        delete(new LambdaQueryWrapperX<AiModelingPermDO>()
                .eq(AiModelingPermDO::getRoleId, roleId));
    }
}
