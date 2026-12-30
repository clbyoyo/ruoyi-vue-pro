package cn.iocoder.yudao.module.taxrefund.dal.dataobject;

import java.time.LocalDate;
import java.time.LocalDateTime;
import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 出口退税-每票单证清单任务 DO
 */
@TableName("tr_checklist_item")
@Data
public class TrChecklistItemDO extends TenantBaseDO {

    @TableId
    private Long id;
    /** 报关单主表编号 */
    private Long declarationId;
    /** 报关单号 */
    private String declarationNo;
    /** 模板编码 */
    private String templateCode;
    /** 清单项编码 */
    private String itemCode;
    /** 清单项名称 */
    private String itemName;
    /** 单证类别 */
    private String docCategory;
    /** 必填类型：REQUIRED/CONDITIONAL/OPTIONAL */
    private String requiredType;
    /** 责任部门 */
    private String deptName;
    /** 责任岗位 */
    private String postName;
    /** SLA 起算节点：CONTRACT/FACTORY_INVOICE/RELEASE/VESSEL/RECEIPT/MONTH_5/DECLARE */
    private String anchorEvent;
    /** 起算日期（节点日期） */
    private LocalDate anchorDate;
    /** SLA 截止日期 */
    private LocalDate deadlineDate;
    /** 时限类型：WORKDAY/NATURAL_DAY/MONTH_DAY */
    private String limitType;
    /** 时限数值 */
    private Integer limitValue;
    /** SLA 说明 */
    private String slaDesc;
    /** 提交状态：PENDING 待提交 / SUBMITTED 已提交 / OVERDUE 逾期 / WAIVED 免交 */
    private String submitStatus;
    /** 提交时间 */
    private LocalDateTime submitTime;
    /** 提交人 */
    private String submitBy;
    /** 单证编号（发票号/单号等） */
    private String docNo;
    /** 文件地址 */
    private String fileUrl;
    /** 文件名 */
    private String fileName;
    /** 文件命名是否符合规则 */
    private Boolean nameRuleOk;
    /** 逾期天数 */
    private Integer delayDays;
    /** 备注 */
    private String remark;
}
