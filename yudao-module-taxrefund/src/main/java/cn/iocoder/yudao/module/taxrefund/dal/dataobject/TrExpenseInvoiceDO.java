package cn.iocoder.yudao.module.taxrefund.dal.dataobject;

import java.math.BigDecimal;
import java.time.LocalDate;
import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 出口退税-费用发票及付款凭证 DO
 */
@TableName("tr_expense_invoice")
@Data
public class TrExpenseInvoiceDO extends TenantBaseDO {

    @TableId
    private Long id;
    /** 报关单主表编号 */
    private Long declarationId;
    /** 报关单号 */
    private String declarationNo;
    /** 费用类型 */
    private String expenseType;
    /** 结算方式：SINGLE 单票 / MONTHLY 月结 */
    private String settlementType;
    /** 月结对账单号 */
    private String statementNo;
    /** 供应商名称 */
    private String supplierName;
    /** 发票号码 */
    private String invoiceNo;
    /** 票种：SPECIAL/GENERAL/TAX_FREE_AGENT */
    private String invoiceType;
    /** 税点 */
    private BigDecimal taxRate;
    /** 是否免税 */
    private Boolean taxFree;
    /** 发票备注栏原文 */
    private String remarks;
    /** 国际段金额 */
    private BigDecimal intlAmount;
    /** 国内段金额 */
    private BigDecimal domesticAmount;
    /** 是否分列国内国际段 */
    private Boolean splitFlag;
    /** 发票金额 */
    private BigDecimal amount;
    /** 付款凭证号 */
    private String payVoucherNo;
    /** 付款日期 */
    private LocalDate payDate;
    /** 合规状态：PENDING/COMPLIANT/NON_COMPLIANT */
    private String complianceStatus;
    /** 机检结果明细 */
    private String checkResult;
    /** 备注 */
    private String remark;
}
