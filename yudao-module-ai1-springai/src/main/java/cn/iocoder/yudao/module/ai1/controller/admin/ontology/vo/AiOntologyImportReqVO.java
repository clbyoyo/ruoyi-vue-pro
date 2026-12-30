package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Schema(description = "管理后台 - 本体实例导入 Request VO")
@Data
public class AiOntologyImportReqVO {

    @Schema(description = "本体编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    @NotNull(message = "本体编号不能为空")
    private Long ontologyId;

    @Schema(description = "对象类型编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    @NotNull(message = "对象类型编号不能为空")
    private Long objectTypeId;

    @Schema(description = "CSV 内容，首行为属性编码", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "导入内容不能为空")
    private String content;

    @Schema(description = "是否覆盖同业务主键的实例", example = "false")
    private Boolean overwrite;

}
