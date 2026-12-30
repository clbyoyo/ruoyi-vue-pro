package cn.iocoder.yudao.module.ai1.controller.admin.ima.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Schema(description = "管理后台 - IMA 知识库授权保存 Request VO")
@Data
public class AiImaConfigSaveReqVO {

    @Schema(description = "ima OpenAPI Client ID（在 https://ima.qq.com/agent-interface 获取）", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "Client ID 不能为空")
    private String clientId;

    @Schema(description = "ima OpenAPI API Key（在 https://ima.qq.com/agent-interface 获取）", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank(message = "API Key 不能为空")
    private String apiKey;

}
