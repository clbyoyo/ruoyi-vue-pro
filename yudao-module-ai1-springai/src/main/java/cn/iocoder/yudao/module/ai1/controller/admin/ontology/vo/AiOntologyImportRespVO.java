package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Schema(description = "管理后台 - 本体实例导入 Response VO")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AiOntologyImportRespVO {

    @Schema(description = "成功条数", example = "10")
    private Integer successCount;

    @Schema(description = "失败条数", example = "2")
    private Integer failCount;

    @Schema(description = "错误明细")
    private List<String> errors;

}
