package cn.iocoder.yudao.module.ai1.dal.dataobject.modeling;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 可视化建模注册数据源 DO（Excel 注册表 / RESTful 接口）
 *
 * @author yudao
 */
@TableName("ai1_modeling_source")
@Data
public class AiModelingSourceDO extends TenantBaseDO {

    @TableId
    private Long id;
    /** EXCEL / REST */
    private String sourceType;
    private String name;
    private String tableName;
    private String configJson;
    private String columnsJson;
    private String dataJson;
    private Integer rowCount;
    private Integer status;
    private String remark;
}
