package cn.iocoder.yudao.module.ai1.dal.dataobject.ontology;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * AI 本体-属性 DO
 *
 * @author yudao
 */
@TableName(value = "ai1_ontology_property", autoResultMap = true)
@Data
public class AiOntologyPropertyDO extends TenantBaseDO {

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
     * 对象类型编号
     */
    private Long objectTypeId;
    /**
     * 属性名称
     */
    private String name;
    /**
     * 属性编码
     */
    private String code;
    /**
     * 来源字段名
     *
     * 反向建模时记录；为空表示该属性没有对应的数据库字段。
     */
    private String sourceColumn;
    /**
     * 数据类型
     * <p>
     * 枚举 {@link cn.iocoder.yudao.module.ai1.enums.ontology.AiOntologyDataTypeEnum}
     */
    private String dataType;
    /**
     * 是否必填
     */
    private Boolean required;
    /**
     * 是否唯一
     */
    private Boolean uniqueFlag;
    /**
     * 枚举编号
     */
    private Long enumId;
    /**
     * 引用对象类型编号
     */
    private Long refObjectTypeId;
    /**
     * 默认值
     */
    private String defaultValue;
    /**
     * 说明
     */
    private String description;
    /**
     * 是否参与检索
     */
    private Boolean searchable;
    /**
     * 排序
     */
    private Integer sort;
    /**
     * 状态：0 启用；1 停用
     */
    private Integer status;
}
