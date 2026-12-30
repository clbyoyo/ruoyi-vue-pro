package cn.iocoder.yudao.module.taxrefund.dal.dataobject;

import java.time.LocalDate;
import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 出口退税-公司级备案资料 DO
 */
@TableName("tr_filing_material")
@Data
public class TrFilingMaterialDO extends TenantBaseDO {

    @TableId
    private Long id;
    /** 企业名称 */
    private String enterpriseName;
    /** 资料类型：BUSINESS_LICENSE/CUSTOMS_FILING/IC_CARD/BANK_ACCOUNT/TAXPAYER_QUALIFICATION/LEASE_CONTRACT/LEASE_INVOICE/UTILITY_INVOICE/PAYROLL */
    private String materialType;
    /** 资料名称 */
    private String materialName;
    /** 证件/资料编号 */
    private String docNo;
    /** 出具单位 */
    private String issuer;
    /** 签发日期 */
    private LocalDate issueDate;
    /** 有效期起 */
    private LocalDate validFrom;
    /** 有效期止 */
    private LocalDate validTo;
    /** 复核年度 */
    private String reviewYear;
    /** 复核状态：VALID/TO_REVIEW/EXPIRED */
    private String reviewStatus;
    /** 复核人 */
    private String reviewer;
    /** 复核日期 */
    private LocalDate reviewDate;
    /** 文件地址 */
    private String fileUrl;
    /** 备注 */
    private String remark;
}
