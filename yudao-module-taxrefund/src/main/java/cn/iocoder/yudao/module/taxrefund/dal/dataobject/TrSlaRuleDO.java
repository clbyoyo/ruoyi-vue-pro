package cn.iocoder.yudao.module.taxrefund.dal.dataobject;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 出口退税-SLA 时限规则库 DO
 */
@TableName("tr_sla_rule")
@Data
public class TrSlaRuleDO extends TenantBaseDO {

    @TableId
    private Long id;
    /** 规则编码 */
    private String ruleCode;
    /** 规则名称 */
    private String ruleName;
    /** 起算节点 */
    private String anchorEvent;
    /** 责任部门 */
    private String deptName;
    /** 责任岗位 */
    private String postName;
    /** 时限类型：WORKDAY/NATURAL_DAY/MONTH_DAY */
    private String limitType;
    /** 时限数值 */
    private Integer limitValue;
    /** 自然日（MONTH_DAY 时表示每月第几天） */
    private Integer monthDay;
    /** 超期升级至 */
    private String escalateTo;
    /** 是否启用 */
    private Boolean enabled;
    /** 备注 */
    private String remark;
}
