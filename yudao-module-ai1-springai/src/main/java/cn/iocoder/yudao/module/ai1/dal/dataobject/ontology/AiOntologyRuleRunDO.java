package cn.iocoder.yudao.module.ai1.dal.dataobject.ontology;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI 本体 - 监督规则运行记录 DO
 *
 * @author yudao
 */
@TableName("ai1_ontology_rule_run")
@Data
public class AiOntologyRuleRunDO extends TenantBaseDO {

    @TableId
    private Long id;
    private Long ontologyId;
    /** 一次执行的批次号 */
    private String batchNo;
    private String ruleCode;
    private String ruleName;
    /** 触发方式 MANUAL / SCHEDULE / SINGLE */
    private String triggerType;
    /** SUCCESS / FAILED */
    private String status;
    private Integer hitCount;
    private Integer createdCount;
    private Long durationMs;
    private String errorMsg;
    private LocalDateTime startTime;
    private LocalDateTime endTime;
}
