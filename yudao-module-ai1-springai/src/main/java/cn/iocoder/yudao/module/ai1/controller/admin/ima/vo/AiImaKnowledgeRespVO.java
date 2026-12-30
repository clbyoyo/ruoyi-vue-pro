package cn.iocoder.yudao.module.ai1.controller.admin.ima.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Schema(description = "管理后台 - IMA 知识库（远端/已引入） Response VO")
@Data
public class AiImaKnowledgeRespVO {

    @Schema(description = "ima 知识库 ID", example = "kb_xxx")
    private String id;

    @Schema(description = "知识库名称")
    private String name;

    @Schema(description = "知识库描述")
    private String description;

    @Schema(description = "封面图地址")
    private String coverUrl;

    @Schema(description = "是否已引入到知识库配置", example = "false")
    private Boolean imported;

    @Schema(description = "引入后的本地知识库编号（已引入时有值）")
    private Long knowledgeId;

}
