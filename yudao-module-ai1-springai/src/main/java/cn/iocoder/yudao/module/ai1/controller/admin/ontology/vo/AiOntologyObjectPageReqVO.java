package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Schema(description = "管理后台 - 本体实例分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
public class AiOntologyObjectPageReqVO extends PageParam {

    @Schema(description = "本体编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    private Long ontologyId;

    @Schema(description = "对象类型编号", example = "1")
    private Long objectTypeId;

    @Schema(description = "实例名称", example = "华东")
    private String name;

    @Schema(description = "业务主键", example = "C-001")
    private String code;

    @Schema(description = "来源", example = "MANUAL")
    private String source;

}
