package cn.iocoder.yudao.module.ai1.dal.dataobject.ontology;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI 本体 - 监督规则版本快照 DO
 *
 * @author yudao
 */
@TableName("ai1_ontology_rule_version")
@Data
public class AiOntologyRuleVersionDO extends TenantBaseDO {

    @TableId
    private Long id;
    private Long ontologyId;
    /** 版本序号（从 1 递增） */
    private Integer versionNo;
    /** 版本名称 */
    private String name;
    /** 版本说明 */
    private String description;
    /** 规则数量 */
    private Integer ruleCount;
    /** 规则集 JSON 快照 */
    private String snapshot;
    /** 发布人 */
    private String publisher;
    /** 发布时间 */
    private LocalDateTime publishTime;
}
