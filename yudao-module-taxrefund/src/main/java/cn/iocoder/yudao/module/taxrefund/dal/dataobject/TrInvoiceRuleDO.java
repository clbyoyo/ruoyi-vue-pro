package cn.iocoder.yudao.module.taxrefund.dal.dataobject;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 出口退税-费用发票开票合规规则 DO
 */
@TableName("tr_invoice_rule")
@Data
public class TrInvoiceRuleDO extends TenantBaseDO {

    @TableId
    private Long id;
    /** 规则名称 */
    private String ruleName;
    /** 费用类型：INLAND_TRUCK/SEA_AIR_FREIGHT/DOMESTIC_PORT/INTL_FREIGHT/CUSTOMS_FEE/AGENT_FEE/OTHER */
    private String expenseType;
    /** 允许票种（逗号分隔：SPECIAL,GENERAL,TAX_FREE_AGENT） */
    private String invoiceTypes;
    /** 允许税点（逗号分隔，如 9,3,1 或 FREE） */
    private String taxRates;
    /** 是否免税票 */
    private Boolean taxFree;
    /** 备注需含报关单号 */
    private Boolean requireDeclarationNo;
    /** 备注需含提运单号 */
    private Boolean requireBlNo;
    /** 备注需含运输工具/起运地/目的地/物品 */
    private Boolean requireTransportInfo;
    /** 需分列国际段与国内段金额 */
    private Boolean requireSplit;
    /** 备注正则校验（可选） */
    private String remarkRegex;
    /** 是否启用 */
    private Boolean enabled;
    /** 备注 */
    private String remark;
}
