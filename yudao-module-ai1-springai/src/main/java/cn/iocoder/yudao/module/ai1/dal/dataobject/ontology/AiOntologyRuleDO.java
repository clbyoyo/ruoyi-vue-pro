package cn.iocoder.yudao.module.ai1.dal.dataobject.ontology;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI 本体 - 监督规则 DO
 *
 * @author yudao
 */
@TableName("ai1_ontology_rule")
@Data
public class AiOntologyRuleDO extends TenantBaseDO {

    @TableId
    private Long id;
    private Long ontologyId;
    private String name;
    private String ruleType;
    private Long objectTypeId;
    /** 配置化算子表达式 JSON */
    private String expression;
    private String level;
    private Boolean enabled;
    private String description;
    /** 规则编号 */
    private String ruleCode;
    /** 分类 */
    private String category;
    /** 法规依据 */
    private String legalBasis;
    /** 风险等级 */
    private String riskLevel;
    /** 处置建议 */
    private String suggestion;
    /** 命中线索数 */
    private Integer hitCount;
    /** 上次执行时间 */
    private LocalDateTime lastRunTime;
    private Integer sort;
}
