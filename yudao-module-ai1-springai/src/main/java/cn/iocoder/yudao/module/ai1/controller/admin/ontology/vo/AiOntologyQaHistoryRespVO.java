package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

@Schema(description = "管理后台 - 本体问答历史 Response VO")
@Data
public class AiOntologyQaHistoryRespVO {

    @Schema(description = "编号")
    private Long id;

    @Schema(description = "问题")
    private String question;

    @Schema(description = "回答")
    private String answer;

    @Schema(description = "耗时（毫秒）")
    private Long latencyMs;

    @Schema(description = "提问时间")
    private LocalDateTime createTime;

}
