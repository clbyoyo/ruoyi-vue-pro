package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

@Schema(description = "管理后台 - 本体草案 Response VO")
@Data
public class AiOntologyDraftRespVO {

    @Schema(description = "对象类型草案")
    private List<AiOntologyDraftObjectTypeVO> objectTypes;

    @Schema(description = "关系类型草案")
    private List<AiOntologyDraftLinkTypeVO> linkTypes;

    @Schema(description = "提示信息，如跳过的系统字段、AI 回退原因")
    private List<String> warnings;

    @Schema(description = "是否实际调用了 AI 模型", example = "true")
    private Boolean aiUsed;

    @Schema(description = "AI 调用情况说明", example = "已调用 deepseek-v4-flash 完成语义增强")
    private String aiMessage;

    @Schema(description = "使用的模型编号")
    private Long modelId;

    @Schema(description = "使用的模型标识", example = "deepseek-v4-flash")
    private String model;

    @Schema(description = "耗时，单位：毫秒", example = "8200")
    private Long elapsedMs;

}
