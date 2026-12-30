package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Schema(description = "管理后台 - 本体智能问答 Request VO")
@Data
public class AiOntologyQaReqVO {

    @Schema(description = "本体编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    @NotNull(message = "本体编号不能为空")
    private Long ontologyId;

    @Schema(description = "自然语言问题", requiredMode = Schema.RequiredMode.REQUIRED,
            example = "信用等级为 AAA 的客户有哪些")
    @NotBlank(message = "问题不能为空")
    private String question;

    @Schema(description = "指定对话模型编号，不传使用默认模型", example = "1")
    private Long modelId;

    @Schema(description = "返回条数上限，默认 10，最大 50", example = "10")
    private Integer limit;

}
