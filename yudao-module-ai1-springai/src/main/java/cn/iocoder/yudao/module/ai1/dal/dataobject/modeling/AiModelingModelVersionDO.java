package cn.iocoder.yudao.module.ai1.dal.dataobject.modeling;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 可视化建模模型发布版本快照 DO
 *
 * @author yudao
 */
@TableName("ai1_modeling_model_version")
@Data
public class AiModelingModelVersionDO extends TenantBaseDO {

    @TableId
    private Long id;
    private Long modelId;
    private Integer version;
    /** 发布时的画布 IR */
    private String graphJson;
    /** 发布时编译生成的 SQL */
    private String sqlText;
    /** 绑定参数 JSON 数组 */
    private String paramsJson;
    private String dialect;
    private String remark;
    private String publisher;
    private LocalDateTime createTime;
}
