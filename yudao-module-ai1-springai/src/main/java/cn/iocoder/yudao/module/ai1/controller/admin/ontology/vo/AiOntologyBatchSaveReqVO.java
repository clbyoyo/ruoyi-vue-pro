package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Schema(description = "管理后台 - 本体实例批量写入 Request VO")
@Data
public class AiOntologyBatchSaveReqVO {

    @Schema(description = "本体编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    @NotNull(message = "本体编号不能为空")
    private Long ontologyId;

    @Schema(description = "对象类型编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    @NotNull(message = "对象类型编号不能为空")
    private Long objectTypeId;

    @Schema(description = "实例列表，每项含属性值与关联关系", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotEmpty(message = "没有待写入的实例数据")
    private List<Item> items;

    @Schema(description = "数据来源标记：SYSTEM 系统数据 / AI AI 生成，默认 AI", example = "AI")
    private String source;

    @Schema(description = "批量写入的单条实例")
    @Data
    public static class Item {

        @Schema(description = "属性值，键为属性编码")
        private Map<String, Object> properties;

        @Schema(description = "关联关系，objectId 与 peerIndex 二选一")
        private List<AiOntologyObjectSaveReqVO.LinkItem> links;

    }

}
