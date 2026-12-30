package cn.iocoder.yudao.module.taxrefund.dal.dataobject;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 出口退税-档案文件 DO
 */
@TableName("tr_archive_file")
@Data
public class TrArchiveFileDO extends TenantBaseDO {

    @TableId
    private Long id;
    /** 档案主表编号 */
    private Long archiveId;
    /** 报关单号 */
    private String declarationNo;
    /** 文件类型 */
    private String fileType;
    /** 文件名 */
    private String fileName;
    /** 命名是否符合规则 */
    private Boolean nameRuleOk;
    /** 文件地址 */
    private String fileUrl;
    /** 存储方式：PRIMARY 电子主档 / BACKUP 电子副本 / PAPER 纸质 */
    private String storageMode;
    /** 纸质存放位置 */
    private String physicalLocation;
    /** 备注 */
    private String remark;
}
