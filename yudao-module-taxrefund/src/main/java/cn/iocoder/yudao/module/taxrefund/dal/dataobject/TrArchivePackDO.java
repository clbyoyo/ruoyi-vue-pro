package cn.iocoder.yudao.module.taxrefund.dal.dataobject;

import java.time.LocalDate;
import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 出口退税-一票一档 DO
 */
@TableName("tr_archive_pack")
@Data
public class TrArchivePackDO extends TenantBaseDO {

    @TableId
    private Long id;
    /** 档案号：报关单号+业务员+国家 */
    private String archiveNo;
    /** 报关单主表编号 */
    private Long declarationId;
    /** 报关单号 */
    private String declarationNo;
    /** 业务员 */
    private String salesperson;
    /** 国家 */
    private String country;
    /** 客户名称 */
    private String customerName;
    /** 出口日期 */
    private LocalDate exportDate;
    /** 电子主档（共享盘）地址 */
    private String electronicPrimaryUrl;
    /** 电子副本（本地/移动硬盘）地址 */
    private String electronicBackupUrl;
    /** 电子副本是否齐备 */
    private Boolean electronicBackupFlag;
    /** 纸质原件是否齐备 */
    private Boolean paperFlag;
    /** 纸质档案柜号 */
    private String cabinetNo;
    /** 档案盒号 */
    private String boxNo;
    /** 归档日期 */
    private LocalDate archiveDate;
    /** 留存年限 */
    private Integer retentionYears;
    /** 留存到期日 */
    private LocalDate retentionEndDate;
    /** 归档状态：PENDING/ARCHIVED/REVIEW_DUE */
    private String archiveStatus;
    /** 备注 */
    private String remark;
}
