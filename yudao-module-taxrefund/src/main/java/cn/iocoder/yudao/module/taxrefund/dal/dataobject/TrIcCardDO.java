package cn.iocoder.yudao.module.taxrefund.dal.dataobject;

import java.time.LocalDate;
import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 出口退税-电子口岸 IC 卡 DO
 */
@TableName("tr_ic_card")
@Data
public class TrIcCardDO extends TenantBaseDO {

    @TableId
    private Long id;
    /** 企业名称 */
    private String enterpriseName;
    /** 卡类型：LEGAL 法人卡 / OPERATOR 操作员卡 */
    private String cardType;
    /** 卡号 */
    private String cardNo;
    /** 持卡人 */
    private String holder;
    /** 有效期至 */
    private LocalDate validTo;
    /** 状态：NORMAL/EXPIRED/REVOKED */
    private String status;
    /** 附件 */
    private String fileUrl;
    /** 备注 */
    private String remark;
}
