package cn.iocoder.yudao.module.ai1.dal.dataobject.ontology;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * AI 本体-对象类型 DO
 *
 * @author yudao
 */
@TableName(value = "ai1_ontology_object_type", autoResultMap = true)
@Data
public class AiOntologyObjectTypeDO extends TenantBaseDO {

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
     * 对象类型名称
     */
    private String name;
    /**
     * 对象类型编码
     */
    private String code;
    /**
     * 描述
     */
    private String description;
    /**
     * 图标
     */
    private String icon;
    /**
     * 颜色
     */
    private String color;
    /**
     * 标题属性编码
     */
    private String primaryPropertyCode;
    /**
     * 来源表名
     *
     * 反向建模时记录；为空表示该对象类型是手工建的，没有对应的数据库表，
     * 因此无法提供「按源字段取值」与「按源表造数」能力。
     */
    private String sourceTable;
    /**
     * 排序
     */
    private Integer sort;
    /**
     * 状态：0 启用；1 停用
     */
    private Integer status;
}
