package cn.iocoder.yudao.module.ai1.dal.dataobject.ontology;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * AI 本体 DO
 *
 * @author yudao
 */
@TableName(value = "ai1_ontology", autoResultMap = true)
@Data
public class AiOntologyDO extends TenantBaseDO {

    /**
     * 编号
     */
    @TableId
    private Long id;
    /**
     * 本体名称
     */
    private String name;
    /**
     * 本体编码
     */
    private String code;
    /**
     * 业务域
     */
    private String domain;
    /**
     * 描述
     */
    private String description;
    /**
     * 图标
     */
    private String icon;
    /**
     * 主题色
     */
    private String color;
    /**
     * 负责人
     */
    private Long ownerUserId;
    /**
     * 状态：0 启用；1 停用
     */
    private Integer status;
    /**
     * 备注
     */
    private String remark;
}
