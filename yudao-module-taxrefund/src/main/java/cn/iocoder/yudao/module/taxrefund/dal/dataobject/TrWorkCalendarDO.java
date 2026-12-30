package cn.iocoder.yudao.module.taxrefund.dal.dataobject;

import java.time.LocalDate;
import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 出口退税-工作日历 DO
 */
@TableName("tr_work_calendar")
@Data
public class TrWorkCalendarDO extends TenantBaseDO {

    @TableId
    private Long id;
    /** 日期 */
    private LocalDate calDate;
    /** 类型：HOLIDAY 法定节假日 / WORKDAY 调休补班 */
    private String dayType;
    /** 说明 */
    private String remark;
}
