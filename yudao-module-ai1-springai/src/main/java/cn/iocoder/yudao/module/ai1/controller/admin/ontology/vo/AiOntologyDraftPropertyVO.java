package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Schema(description = "管理后台 - 本体草案属性 VO")
@Data
public class AiOntologyDraftPropertyVO {

    @Schema(description = "来源字段名", example = "customer_name")
    private String columnName;

    @Schema(description = "属性名称", example = "客户名称")
    private String name;

    @Schema(description = "属性编码", example = "customer_name")
    private String code;

    @Schema(description = "数据类型", example = "TEXT")
    private String dataType;

    @Schema(description = "是否必填")
    private Boolean required;

    @Schema(description = "是否唯一")
    private Boolean uniqueFlag;

    @Schema(description = "说明")
    private String description;

    @Schema(description = "是否参与检索")
    private Boolean searchable;

    @Schema(description = "是否勾选生成（AI 或规则标记为主键/时间戳等低价值字段时为 false）", example = "true")
    private Boolean selected;

    @Schema(description = "是否为系统字段（审计、租户等）")
    private Boolean systemField;

}
