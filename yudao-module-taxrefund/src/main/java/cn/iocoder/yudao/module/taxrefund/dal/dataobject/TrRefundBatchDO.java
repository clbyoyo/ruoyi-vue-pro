package cn.iocoder.yudao.module.taxrefund.dal.dataobject;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 出口退税-退税申报批次 DO
 */
@TableName("tr_refund_batch")
@Data
public class TrRefundBatchDO extends TenantBaseDO {

    @TableId
    private Long id;
    /** 批次号 */
    private String batchNo;
    /** 申报月份 yyyy-MM */
    private String batchMonth;
    /** 包含报关单 id 列表（逗号分隔） */
    private String declarationIds;
    /** 申报票数 */
    private Integer declarationCount;
    /** 预计退税合计 */
    private BigDecimal totalRefundAmount;
    /** 状态：SUBMITTED */
    private String status;
    /** 申报人 */
    private String submittedBy;
    /** 申报时间 */
    private LocalDateTime submitTime;
    /** 备注 */
    private String remark;
}
