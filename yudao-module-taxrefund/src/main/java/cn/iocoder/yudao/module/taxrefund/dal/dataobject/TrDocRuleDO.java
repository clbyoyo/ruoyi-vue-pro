package cn.iocoder.yudao.module.taxrefund.dal.dataobject;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 出口退税-文件命名与留存规则 DO
 */
@TableName("tr_doc_rule")
@Data
public class TrDocRuleDO extends TenantBaseDO {

    @TableId
    private Long id;
    /** 规则类型：NAME 命名规则 / RETENTION 留存规则 */
    private String ruleType;
    /** 规则名称 */
    private String ruleName;
    /** 适用单证类别（RETENTION 时使用，ALL 表示全部） */
    private String docCategory;
    /** 命名格式，如 {declarationNo}-{salesperson}-{country}-{customerName}-{date} */
    private String pattern;
    /** 校验正则（可选，不使用格式模板时直接校验文件名） */
    private String regex;
    /** 留存年限 */
    private Integer retentionYears;
    /** 制度依据 */
    private String basis;
    /** 是否启用 */
    private Boolean enabled;
    /** 备注 */
    private String remark;
}
