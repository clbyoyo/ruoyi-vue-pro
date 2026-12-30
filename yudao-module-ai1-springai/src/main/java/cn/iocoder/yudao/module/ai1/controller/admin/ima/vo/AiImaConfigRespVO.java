package cn.iocoder.yudao.module.ai1.controller.admin.ima.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

@Schema(description = "管理后台 - IMA 知识库授权配置 Response VO")
@Data
public class AiImaConfigRespVO {

    @Schema(description = "是否已授权", example = "true")
    private Boolean authorized;

    @Schema(description = "ima OpenAPI Client ID", example = "client_xxx")
    private String clientId;

    @Schema(description = "脱敏后的 API Key", example = "abcd****wxyz")
    private String apiKeyMasked;

    @Schema(description = "最近一次验证成功时间")
    private LocalDateTime lastCheckTime;

}
