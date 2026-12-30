package cn.iocoder.yudao.module.ai1.dal.dataobject.modeling;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 可视化建模资源权限 DO（按角色勾选五类资源）
 *
 * @author yudao
 */
@TableName("ai1_modeling_perm")
@Data
public class AiModelingPermDO extends TenantBaseDO {

    @TableId
    private Long id;
    private Long roleId;
    /** datasource / table / excel / rest / model */
    private String resourceType;
    /** 资源标识：数据源 id、table:数据源id:表名、excel/rest:注册源 id、model:模型 id */
    private String resourceKey;
    private String resourceName;
    /**
     * 行级过滤条件（resourceType=table / excel / model 使用），JSON：{"logic":"AND|OR","conditions":[{"field":"列","op":"=","value":"值或变量"}]}
     * 为空表示不限行；多个角色之间取并集（OR）
     */
    private String rowFilter;
    private LocalDateTime createTime;
}
