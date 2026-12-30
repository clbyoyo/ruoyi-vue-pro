package cn.iocoder.yudao.module.ai1.dal.dataobject.ontology;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI 本体 - 场景数据映射配置 DO
 *
 * @author yudao
 */
@TableName("ai1_ontology_mapping")
@Data
public class AiOntologyMappingDO extends TenantBaseDO {

    @TableId
    private Long id;
    private Long ontologyId;
    private Long objectTypeId;
    private String name;
    /** TABLE / API / FILE */
    private String sourceType;
    /** 来源配置 JSON（展示用） */
    private String sourceConfig;
    /** 字段映射 JSON：{code, name, properties:{propertyCode: column}} */
    private String fieldMapping;
    /** FULL / INCREMENTAL */
    private String syncMode;
    private LocalDateTime lastSyncTime;
    private Long datasourceId;
    private String sourceTable;
    private String codeField;
    private String nameField;
    private String watermarkField;
    private String watermarkValue;
    /** 关系映射 JSON：[{linkTypeCode, column, targetProperty}] */
    private String relationConfig;
    private Integer enabled;
    private String lastStatus;
    private String lastMessage;
}
