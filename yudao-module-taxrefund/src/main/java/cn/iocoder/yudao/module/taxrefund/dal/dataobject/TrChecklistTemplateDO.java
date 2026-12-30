package cn.iocoder.yudao.module.taxrefund.dal.dataobject;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 出口退税-单证清单模板 DO
 */
@TableName("tr_checklist_template")
@Data
public class TrChecklistTemplateDO extends TenantBaseDO {

    @TableId
    private Long id;
    /** 模板编码 */
    private String templateCode;
    /** 模板名称 */
    private String templateName;
    /** 适用监管方式 */
    private String supervisionMode;
    /** 清单项编码 */
    private String itemCode;
    /** 清单项名称 */
    private String itemName;
    /** 单证类别 */
    private String docCategory;
    /** 必填类型：REQUIRED/CONDITIONAL/OPTIONAL */
    private String requiredType;
    /** 条件表达式（如 agentFlag=true 或 supervisionMode=0110） */
    private String conditionExpr;
    /** 责任部门 */
    private String deptName;
    /** 责任岗位 */
    private String postName;
    /** SLA 起算节点 */
    private String anchorEvent;
    /** 时限类型：WORKDAY/NATURAL_DAY/MONTH_DAY */
    private String limitType;
    /** 时限数值 */
    private Integer limitValue;
    /** SLA 说明 */
    private String slaDesc;
    /** 排序 */
    private Integer sort;
    /** 是否启用 */
    private Boolean enabled;
    /** 备注 */
    private String remark;
}
