package cn.iocoder.yudao.module.ai1.dal.dataobject.ontology;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * AI 本体-枚举 DO
 *
 * @author yudao
 */
@TableName(value = "ai1_ontology_enum", autoResultMap = true)
@Data
public class AiOntologyEnumDO extends TenantBaseDO {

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
     * 枚举名称
     */
    private String name;
    /**
     * 枚举编码
     */
    private String code;
    /**
     * 说明
     */
    private String description;
}
