package cn.iocoder.yudao.module.ai1.dal.dataobject.ontology;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI 本体 - 招采监督违规线索 DO
 *
 * @author yudao
 */
@TableName("ai1_ontology_clue")
@Data
public class AiOntologyClueDO extends TenantBaseDO {

    @TableId
    private Long id;
    /** 本体编号 */
    private Long ontologyId;
    /** 命中规则编号 */
    private Long ruleId;
    /** 规则编码 R01..R20 */
    private String ruleCode;
    /** 规则名称 */
    private String ruleName;
    /** 规则分类 */
    private String category;
    /** 风险等级 高/中/低 */
    private String riskLevel;
    /** 法规依据 */
    private String legalBasis;
    /** 处置建议 */
    private String suggestion;
    /** 关联项目实例编号 */
    private Long projectId;
    /** 项目编号 */
    private String projectNo;
    /** 项目名称 */
    private String projectName;
    /** 命中对象 ID 列表（JSON 数组） */
    private String objectIds;
    /** 命中对象名称列表（JSON 数组） */
    private String objectNames;
    /** 证据链 JSON */
    private String evidence;
    /** 去重指纹 */
    private String fingerprint;
    /** 核查状态 PENDING / CONFIRMED / DISMISSED */
    private String checkStatus;
    /** 核查人 */
    private String checkUser;
    /** 核查时间 */
    private LocalDateTime checkTime;
    /** 核查备注 */
    private String checkRemark;
    /** 线索编号 */
    private String clueNo;
    /** 线索分级 高/中/低 */
    private String severity;
    /** 承办人账号 */
    private String assignee;
    /** 承办人姓名 */
    private String assigneeName;
    /** 承办部门编号 */
    private Long assigneeDeptId;
    /** 承办部门名称 */
    private String assigneeDept;
    /** 办理时限 */
    private LocalDateTime dueTime;
    /** 线索来源 RULE / MANUAL */
    private String source;
    /** 处置方式 */
    private String disposalType;
    /** 归档时间 */
    private LocalDateTime archiveTime;
}
