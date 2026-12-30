package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Schema(description = "管理后台 - 本体草案关系类型 VO")
@Data
public class AiOntologyDraftLinkTypeVO {

    @Schema(description = "关系名称", example = "所属客户")
    private String name;

    @Schema(description = "关系编码", example = "customer_of_contract")
    private String code;

    @Schema(description = "源对象类型对应的表名", example = "contract")
    private String sourceTable;

    @Schema(description = "目标对象类型对应的表名", example = "customer")
    private String targetTable;

    @Schema(description = "推断依据字段（源表侧）", example = "customer_id")
    private String sourceColumn;

    @Schema(description = "推断依据字段（目标表侧）", example = "id")
    private String targetColumn;

    @Schema(description = "基数：1:1 / 1:N / N:1 / N:N", example = "N:1")
    private String cardinality;

    @Schema(description = "描述")
    private String description;

    @Schema(description = "推断来源：FK 真实外键 / NAME 命名推断 / AI 模型推断", example = "FK")
    private String origin;

    @Schema(description = "是否勾选生成", example = "true")
    private Boolean selected;

}
