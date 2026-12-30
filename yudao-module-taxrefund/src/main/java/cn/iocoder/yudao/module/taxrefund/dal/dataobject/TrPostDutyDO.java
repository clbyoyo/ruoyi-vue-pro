package cn.iocoder.yudao.module.taxrefund.dal.dataobject;

import java.time.LocalDate;
import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 出口退税-岗位责任映射 DO
 */
@TableName("tr_post_duty")
@Data
public class TrPostDutyDO extends TenantBaseDO {

    @TableId
    private Long id;
    /** 部门编码 */
    private String deptCode;
    /** 部门名称 */
    private String deptName;
    /** 岗位编码 */
    private String postCode;
    /** 岗位名称 */
    private String postName;
    /** 责任人 */
    private String userName;
    /** 负责单证类别（逗号分隔，如 CONTRACT,INPUT_INVOICE） */
    private String dutyScope;
    /** 生效日期 */
    private LocalDate effectiveFrom;
    /** 失效日期 */
    private LocalDate effectiveTo;
    /** 是否启用 */
    private Boolean enabled;
    /** 备注 */
    private String remark;
}
