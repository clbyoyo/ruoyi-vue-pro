package cn.iocoder.yudao.module.ai1.controller.admin.ima.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Schema(description = "管理后台 - IMA 知识库授权测试 Response VO")
@Data
public class AiImaTestRespVO {

    @Schema(description = "是否验证成功", example = "true")
    private Boolean ok;

    @Schema(description = "可见知识库数量", example = "3")
    private Integer knowledgeCount;

    @Schema(description = "提示信息")
    private String message;

}
