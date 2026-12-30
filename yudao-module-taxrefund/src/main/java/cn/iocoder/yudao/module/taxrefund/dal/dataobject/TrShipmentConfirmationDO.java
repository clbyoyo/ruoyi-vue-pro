package cn.iocoder.yudao.module.taxrefund.dal.dataobject;

import java.math.BigDecimal;
import java.time.LocalDate;
import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 出口退税-装运数据确认单 DO
 */
@TableName("tr_shipment_confirmation")
@Data
public class TrShipmentConfirmationDO extends TenantBaseDO {

    @TableId
    private Long id;
    /** 报关单主表编号 */
    private Long declarationId;
    /** 报关单号 */
    private String declarationNo;
    /** 订单号 */
    private String orderNo;
    /** 集装箱号 */
    private String containerNo;
    /** 封条号 */
    private String sealNo;
    /** 装柜日期 */
    private LocalDate loadingDate;
    /** 装柜照片地址（JSON 数组） */
    private String loadingPhotos;
    /** 装柜清单地址 */
    private String loadingListUrl;
    /** 实际装柜数量 */
    private BigDecimal actualQty;
    /** 实际装柜金额 */
    private BigDecimal actualAmount;
    /** 币别 */
    private String currency;
    /** 实际商品名称 */
    private String goodsName;
    /** 实际收货人 */
    private String consignee;
    /** 确认人 */
    private String confirmedBy;
    /** 一致性比对：PENDING/CONSISTENT/INCONSISTENT */
    private String compareStatus;
    /** 差异明细 */
    private String diffDetail;
    /** 备注 */
    private String remark;
}
