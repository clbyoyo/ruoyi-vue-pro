package cn.iocoder.yudao.module.ai1.dal.dataobject.ontology;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;

import java.util.Map;

/**
 * AI 本体-实例关系 DO
 *
 * @author yudao
 */
@TableName(value = "ai1_ontology_link", autoResultMap = true)
@Data
public class AiOntologyLinkDO extends TenantBaseDO {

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
     * 关系类型编号
     */
    private Long linkTypeId;
    /**
     * 源实例编号
     */
    private Long sourceObjectId;
    /**
     * 目标实例编号
     */
    private Long targetObjectId;
    /**
     * 关系属性 JSON
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> properties;
}
