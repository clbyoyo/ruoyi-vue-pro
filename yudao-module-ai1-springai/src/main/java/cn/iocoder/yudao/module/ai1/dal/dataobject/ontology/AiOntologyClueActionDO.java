package cn.iocoder.yudao.module.ai1.dal.dataobject.ontology;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * AI 本体 - 线索处置动作流水 DO
 *
 * @author yudao
 */
@TableName("ai1_ontology_clue_action")
@Data
public class AiOntologyClueActionDO extends TenantBaseDO {

    @TableId
    private Long id;
    /** 本体编号 */
    private Long ontologyId;
    /** 线索编号 */
    private Long clueId;
    /** 动作编码 DISTRIBUTE / START / VERIFY / DISPOSE / CLOSE / ARCHIVE */
    private String action;
    /** 动作名称 */
    private String actionLabel;
    /** 变更前状态 */
    private String fromStatus;
    /** 变更后状态 */
    private String toStatus;
    /** 意见 / 说明 */
    private String opinion;
    /** 附件名称 / 地址 */
    private String attachment;
    /** 操作人编号 */
    private Long operatorId;
    /** 操作人账号 */
    private String operator;
    /** 操作人姓名 */
    private String operatorName;
}
