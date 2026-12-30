package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Schema(description = "管理后台 - 本体实例保存 Request VO")
@Data
public class AiOntologyObjectSaveReqVO {

    @Schema(description = "编号，新增时为空", example = "1")
    private Long id;

    @Schema(description = "本体编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    @NotNull(message = "本体编号不能为空")
    private Long ontologyId;

    @Schema(description = "对象类型编号", requiredMode = Schema.RequiredMode.REQUIRED, example = "1")
    @NotNull(message = "对象类型编号不能为空")
    private Long objectTypeId;

    @Schema(description = "业务主键", example = "C-001")
    private String code;

    @Schema(description = "属性值，键为属性编码")
    private Map<String, Object> properties;

    @Schema(description = "关联关系，键为关系类型编号")
    private List<LinkItem> links;

    @Schema(description = "来源标记：MANUAL 手工 / IMPORT 导入 / AI AI 生成 / SYSTEM 系统数据，为空按手工处理", example = "AI")
    private String source;

    @Schema(description = "实例关系项")
    @Data
    public static class LinkItem {

        @Schema(description = "关系类型编号", example = "1")
        private Long linkTypeId;

        @Schema(description = "对端实例编号，与 peerIndex 二选一", example = "3")
        private Long objectId;

        @Schema(description = "对端指向同批次第几条（0 基），用于批量写入时相互引用，优先于 objectId", example = "1")
        private Integer peerIndex;

        @Schema(description = "对端是否为源实例：true 表示当前实例是目标，对端是源", example = "false")
        private Boolean peerAsSource;

    }

}
