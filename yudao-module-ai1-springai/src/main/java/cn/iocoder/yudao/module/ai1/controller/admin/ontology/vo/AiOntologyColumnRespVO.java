package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Schema(description = "管理后台 - 数据库表字段 Response VO")
@Data
public class AiOntologyColumnRespVO {

    @Schema(description = "字段名", example = "customer_name")
    private String columnName;

    @Schema(description = "字段注释", example = "客户名称")
    private String columnComment;

    @Schema(description = "数据类型", example = "varchar")
    private String dataType;

    @Schema(description = "完整列类型", example = "varchar(64)")
    private String columnType;

    @Schema(description = "是否可空")
    private Boolean nullable;

    @Schema(description = "是否主键")
    private Boolean primaryKey;

    @Schema(description = "是否唯一索引")
    private Boolean uniqueFlag;

    @Schema(description = "是否自增")
    private Boolean autoIncrement;

    @Schema(description = "外键引用的表名")
    private String referencedTable;

    @Schema(description = "外键引用的字段名")
    private String referencedColumn;

    @Schema(description = "是否审计/租户字段：creator、create_time、deleted、tenant_id 等，默认不生成属性")
    private Boolean systemField;

    @Schema(description = "映射到的本体数据类型：TEXT/NUMBER/DATE/DATETIME/BOOL", example = "TEXT")
    private String mappedDataType;

}
