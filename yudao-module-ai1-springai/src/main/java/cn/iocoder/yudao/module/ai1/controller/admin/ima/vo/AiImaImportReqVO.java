package cn.iocoder.yudao.module.ai1.controller.admin.ima.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;

@Schema(description = "管理后台 - 引入 IMA 知识库 Request VO")
@Data
public class AiImaImportReqVO {

    @Schema(description = "ima 知识库 ID 列表", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotEmpty(message = "请选择要引入的 IMA 知识库")
    private List<String> ids;

}
