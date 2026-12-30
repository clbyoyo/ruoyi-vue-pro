package cn.iocoder.yudao.module.ai1.dal.dataobject.ontology;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * AI 本体 - 场景数据抽取日志 DO（含质量报告）
 *
 * @author yudao
 */
@TableName("ai1_ontology_extract_log")
@Data
public class AiOntologyExtractLogDO extends TenantBaseDO {

    @TableId
    private Long id;
    private Long ontologyId;
    private Long mappingId;
    private Long datasourceId;
    /** FULL / INCREMENTAL / DRY_RUN */
    private String mode;
    /** SUCCESS / FAILED */
    private String status;
    private Integer totalRows;
    private Integer inserted;
    private Integer updated;
    private Integer skipped;
    private Integer failed;
    private Long durationMs;
    /** 质量报告 JSON */
    private String quality;
    private String message;
}
