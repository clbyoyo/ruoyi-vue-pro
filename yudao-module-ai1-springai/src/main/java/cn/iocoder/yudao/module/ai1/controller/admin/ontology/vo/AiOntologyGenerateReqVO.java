package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Schema(description = "管理后台 - 本体实例 AI 生成 Request VO")
@Data
public class AiOntologyGenerateReqVO {

    @Schema(description = "本体编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    @NotNull(message = "本体编号不能为空")
    private Long ontologyId;

    @Schema(description = "对象类型编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    @NotNull(message = "对象类型编号不能为空")
    private Long objectTypeId;

    @Schema(description = "生成条数", example = "5")
    @Min(value = 1, message = "生成条数至少为 1")
    @Max(value = 20, message = "单次最多生成 20 条")
    private Integer count = 5;

    @Schema(description = "补充要求，例如：金额在 10 万到 100 万之间、时间为 2026 年度", example = "合同金额 10 万以上")
    private String hint;

    @Schema(description = "指定模型编号，为空则用默认对话模型", example = "1")
    private Long modelId;

    @Schema(description = "是否启用 AI，false 表示直接从源表抽样真实数据", example = "true")
    private Boolean useAi = true;

}
