package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Schema(description = "管理后台 - 本体模型校验 Response VO")
@Data
public class AiOntologyCheckRespVO {

    @Schema(description = "问题列表")
    private List<Item> issues;

    @Schema(description = "错误数", example = "0")
    private Integer errorCount;

    @Schema(description = "警告数", example = "2")
    private Integer warnCount;

    @Schema(description = "提示数", example = "1")
    private Integer infoCount;

    @Schema(description = "校验项")
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Item {

        @Schema(description = "级别：ERROR / WARN / INFO", example = "WARN")
        private String level;

        @Schema(description = "标题", example = "孤立对象类型")
        private String title;

        @Schema(description = "说明")
        private String detail;

        @Schema(description = "关联对象类型编号", example = "5")
        private Long objectTypeId;

    }

}
