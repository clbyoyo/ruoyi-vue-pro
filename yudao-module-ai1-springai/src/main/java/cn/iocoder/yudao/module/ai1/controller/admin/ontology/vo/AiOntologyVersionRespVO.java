package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

@Schema(description = "管理后台 - 本体版本 Response VO")
@Data
public class AiOntologyVersionRespVO {

    @Schema(description = "编号", example = "1")
    private Long id;

    @Schema(description = "本体编号", example = "1")
    private Long ontologyId;

    @Schema(description = "版本号", example = "v2")
    private String version;

    @Schema(description = "是否已发布")
    private Boolean published;

    @Schema(description = "发布人", example = "1")
    private String publisher;

    @Schema(description = "发布时间")
    private LocalDateTime publishTime;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @Schema(description = "对象类型数", example = "5")
    private Integer objectTypeCount;

    @Schema(description = "属性数", example = "42")
    private Integer propertyCount;

    @Schema(description = "关系类型数", example = "4")
    private Integer linkTypeCount;

    @Schema(description = "实例数", example = "120")
    private Integer objectCount;

    @Schema(description = "关系数", example = "230")
    private Integer linkCount;

    @Schema(description = "变更摘要（相对上一版本）", example = "新增 2 个对象类型、3 个属性")
    private String changeSummary;

    @Schema(description = "变更明细（JSON 字符串，便于前端二次渲染）")
    private String changeLog;

    @Schema(description = "Schema 全量快照（仅详情接口返回）")
    private String snapshot;

}
