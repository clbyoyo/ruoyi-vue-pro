package cn.iocoder.yudao.module.taxrefund.dal.dataobject;

import java.time.LocalDate;
import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 出口退税-SLA 违约与责任追溯 DO
 */
@TableName("tr_sla_breach")
@Data
public class TrSlaBreachDO extends TenantBaseDO {

    @TableId
    private Long id;
    /** 报关单主表编号 */
    private Long declarationId;
    /** 报关单号 */
    private String declarationNo;
    /** 清单任务编号 */
    private Long checklistItemId;
    /** 清单项编码 */
    private String itemCode;
    /** 清单项名称 */
    private String itemName;
    /** 责任部门 */
    private String deptName;
    /** 责任岗位 */
    private String postName;
    /** SLA 说明 */
    private String slaDesc;
    /** 起算日期 */
    private LocalDate anchorDate;
    /** 截止日期 */
    private LocalDate deadlineDate;
    /** 实际完成日期 */
    private LocalDate actualDate;
    /** 逾期天数 */
    private Integer delayDays;
    /** 是否影响申报/退税 */
    private Boolean impactFlag;
    /** 整改状态：PENDING/RECTIFIED/CLOSED */
    private String rectifyStatus;
    /** 处理结果 */
    private String handleResult;
    /** 考核月份 yyyy-MM */
    private String reviewMonth;
    /** 备注 */
    private String remark;
}
