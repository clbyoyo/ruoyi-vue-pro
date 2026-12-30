package cn.iocoder.yudao.module.ai1.dal.dataobject.ontology;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * AI 本体-实例 DO
 *
 * @author yudao
 */
@TableName(value = "ai1_ontology_object", autoResultMap = true)
@Data
public class AiOntologyObjectDO extends TenantBaseDO {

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
     * 实例名称（取标题属性）
     */
    private String name;
    /**
     * 业务主键
     */
    private String code;
    /**
     * 属性值 JSON
     */
    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> properties;
    /**
     * 来源：MANUAL / IMPORT / API
     */
    private String source;
    /**
     * 最近同步时间
     */
    private LocalDateTime syncTime;
    /**
     * 状态：0 正常；1 停用
     */
    private Integer status;
}
