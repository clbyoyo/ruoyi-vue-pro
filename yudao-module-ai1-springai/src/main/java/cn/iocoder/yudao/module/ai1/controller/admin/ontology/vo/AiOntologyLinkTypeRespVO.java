package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Schema(description = "管理后台 - 本体关系类型 Response VO")
@Data
public class AiOntologyLinkTypeRespVO {

    @Schema(description = "编号", example = "1")
    private Long id;

    @Schema(description = "本体编号", example = "1")
    private Long ontologyId;

    @Schema(description = "关系名称", example = "签订合同")
    private String name;

    @Schema(description = "关系编码", example = "customer_contract")
    private String code;

    @Schema(description = "源对象类型", example = "1")
    private Long sourceObjectTypeId;

    @Schema(description = "目标对象类型", example = "3")
    private Long targetObjectTypeId;

    @Schema(description = "基数", example = "1:N")
    private String cardinality;

    @Schema(description = "描述")
    private String description;

    @Schema(description = "排序", example = "0")
    private Integer sort;

    @Schema(description = "状态", example = "0")
    private Integer status;

    @Schema(description = "源对象类型名称", example = "客户")
    private String sourceTypeName;

    @Schema(description = "目标对象类型名称", example = "合同")
    private String targetTypeName;

    @Schema(description = "实例关系数量", example = "32")
    private Long linkCount;

}
