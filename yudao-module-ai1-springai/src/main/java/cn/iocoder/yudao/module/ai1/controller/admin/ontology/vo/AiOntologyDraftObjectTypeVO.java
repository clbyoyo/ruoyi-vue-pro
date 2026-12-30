package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

@Schema(description = "管理后台 - 本体草案对象类型 VO")
@Data
public class AiOntologyDraftObjectTypeVO {

    @Schema(description = "来源表名", example = "system_users")
    private String tableName;

    @Schema(description = "来源表注释", example = "用户表")
    private String tableComment;

    @Schema(description = "对象类型名称", example = "用户")
    private String name;

    @Schema(description = "对象类型编码", example = "users")
    private String code;

    @Schema(description = "描述")
    private String description;

    @Schema(description = "图标")
    private String icon;

    @Schema(description = "颜色")
    private String color;

    @Schema(description = "标题属性编码")
    private String primaryPropertyCode;

    @Schema(description = "是否勾选生成", example = "true")
    private Boolean selected;

    @Schema(description = "属性列表")
    private List<AiOntologyDraftPropertyVO> properties;

}
