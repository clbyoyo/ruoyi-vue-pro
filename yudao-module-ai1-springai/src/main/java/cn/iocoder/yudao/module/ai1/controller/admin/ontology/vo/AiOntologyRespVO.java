package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

@Schema(description = "管理后台 - 本体 Response VO")
@Data
public class AiOntologyRespVO {

    @Schema(description = "编号", example = "1")
    private Long id;

    @Schema(description = "本体名称", example = "企业运营")
    private String name;

    @Schema(description = "本体编码", example = "enterprise_ops")
    private String code;

    @Schema(description = "业务域", example = "运营管理")
    private String domain;

    @Schema(description = "描述")
    private String description;

    @Schema(description = "图标")
    private String icon;

    @Schema(description = "主题色")
    private String color;

    @Schema(description = "负责人")
    private Long ownerUserId;

    @Schema(description = "状态", example = "0")
    private Integer status;

    @Schema(description = "备注")
    private String remark;

    @Schema(description = "对象类型数量", example = "7")
    private Long objectTypeCount;

    @Schema(description = "关系类型数量", example = "8")
    private Long linkTypeCount;

    @Schema(description = "实例数量", example = "1280")
    private Long objectCount;

    @Schema(description = "实例关系数量", example = "3200")
    private Long linkCount;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

}
