package cn.iocoder.yudao.module.taxrefund.dal.dataobject;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 出口退税-报关单一票主表 DO
 */
@TableName("tr_declaration")
@Data
public class TrDeclarationDO extends TenantBaseDO {

    @TableId
    private Long id;
    /** 报关单号 */
    private String declarationNo;
    /** 外销合同号 */
    private String contractNo;
    /** PI 号 */
    private String piNo;
    /** 客户名称 */
    private String customerName;
    /** 业务员 */
    private String salesperson;
    /** 出口国家 */
    private String country;
    /** 监管方式：0110 一般贸易 / 9810 跨境电商 */
    private String supervisionMode;
    /** 贸易方式：FOB/CIF/EXW */
    private String tradeMode;
    /** 是否一达通/平台代理（Y 时需代理证） */
    private Boolean agentFlag;
    /** 主要商品名称 */
    private String goodsName;
    /** 数量 */
    private BigDecimal quantity;
    /** 数量单位 */
    private String unit;
    /** 金额 */
    private BigDecimal amount;
    /** 币别 */
    private String currency;
    /** N1 合同签订日期 */
    private LocalDate contractDate;
    /** N2 工厂开票日期 */
    private LocalDate factoryInvoiceDate;
    /** 出口日期 */
    private LocalDate exportDate;
    /** N3 报关放行日期 */
    private LocalDate releaseDate;
    /** 开船/提单日期 */
    private LocalDate vesselDate;
    /** 提运单号 */
    private String blNo;
    /** 一达通代理证号 */
    private String eportAgentCertNo;
    /** N4 收汇到账日期 */
    private LocalDate receiptDate;
    /** N7 退税申报日期 */
    private LocalDate declareDate;
    /** 预计退税额 */
    private BigDecimal estimatedRefundAmount;
    /** 齐套状态：WAITING 待齐套 / READY 可申报 / BLOCKED 缺料阻断 */
    private String kitStatus;
    /** 最近齐套校验时间 */
    private LocalDateTime kitCheckedTime;
    /** 齐套校验摘要 */
    private String kitSummary;
    /** 退税申报状态：UNSUBMITTED / READY / SUBMITTED */
    private String refundStatus;
    /** 所属申报批次 */
    private Long refundBatchId;
    /** 归档状态：NONE / PENDING / ARCHIVED */
    private String archiveStatus;
    /** 备注 */
    private String remark;
}
