package cn.iocoder.yudao.module.ai1.dal.dataobject.ontology;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * AI 本体 - 能力问题（Competency Question）DO
 *
 * @author yudao
 */
@TableName("ai1_ontology_cq")
@Data
public class AiOntologyCqDO extends TenantBaseDO {

    @TableId
    private Long id;
    private Long ontologyId;
    private String cqCode;
    private String question;
    private String category;
    /** 回答处理器标识 */
    private String handler;
    /** 关联监督规则 */
    private String relatedRule;
    private Integer sort;
}
