package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;

@Schema(description = "管理后台 - 由数据库表生成本体草案 Request VO")
@Data
public class AiOntologyReverseReqVO {

    @Schema(description = "数据管理中的数据源配置编号；为空时读系统主库", example = "1")
    private Long datasourceId;

    @Schema(description = "选中的表名", requiredMode = Schema.RequiredMode.REQUIRED, example = "[\"system_users\"]")
    @NotEmpty(message = "请至少选择一张表")
    private List<String> tableNames;

    @Schema(description = "是否调用 AI 做语义增强，默认 true", example = "true")
    private Boolean useAi;

    @Schema(description = "指定模型编号；为空时用默认对话模型")
    private Long modelId;

    @Schema(description = "是否保留审计/租户字段（creator、create_time、deleted、tenant_id）", example = "false")
    private Boolean includeSystemFields;

}
