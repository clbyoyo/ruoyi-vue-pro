package cn.iocoder.yudao.module.ai1.dal.dataobject.ontology;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.TableField;
import lombok.Data;

/**
 * AI 本体-枚举值 DO
 *
 * @author yudao
 */
@TableName(value = "ai1_ontology_enum_value", autoResultMap = true)
@Data
public class AiOntologyEnumValueDO extends TenantBaseDO {

    /**
     * 编号
     */
    @TableId
    private Long id;
    /**
     * 本体编号
     */
    private Long ontologyId;
    /**
     * 枚举编号
     */
    private Long enumId;
    /**
     * 值
     */
    @TableField("`value`")
    private String value;
    /**
     * 显示名
     */
    private String label;
    /**
     * 排序
     */
    private Integer sort;
}
