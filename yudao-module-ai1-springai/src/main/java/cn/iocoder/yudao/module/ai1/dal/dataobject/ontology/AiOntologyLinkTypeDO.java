package cn.iocoder.yudao.module.ai1.dal.dataobject.ontology;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * AI 本体-关系类型 DO
 *
 * @author yudao
 */
@TableName(value = "ai1_ontology_link_type", autoResultMap = true)
@Data
public class AiOntologyLinkTypeDO extends TenantBaseDO {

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
     * 关系名称
     */
    private String name;
    /**
     * 关系编码
     */
    private String code;
    /**
     * 源对象类型
     */
    private Long sourceObjectTypeId;
    /**
     * 目标对象类型
     */
    private Long targetObjectTypeId;
    /**
     * 基数：1:1 / 1:N / N:1 / N:N
     */
    private String cardinality;
    /**
     * 描述
     */
    private String description;
    /**
     * 排序
     */
    private Integer sort;
    /**
     * 状态：0 启用；1 停用
     */
    private Integer status;
}
