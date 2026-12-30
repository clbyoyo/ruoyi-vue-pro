package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyPropertyDO;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

@Schema(description = "管理后台 - 本体对象类型 Response VO")
@Data
public class AiOntologyObjectTypeRespVO {

    @Schema(description = "编号", example = "1")
    private Long id;

    @Schema(description = "本体编号", example = "1")
    private Long ontologyId;

    @Schema(description = "对象类型名称", example = "客户")
    private String name;

    @Schema(description = "对象类型编码", example = "customer")
    private String code;

    @Schema(description = "描述")
    private String description;

    @Schema(description = "图标")
    private String icon;

    @Schema(description = "颜色")
    private String color;

    @Schema(description = "标题属性编码")
    private String primaryPropertyCode;

    @Schema(description = "来源表名，为空表示手工建的对象类型", example = "system_users")
    private String sourceTable;

    @Schema(description = "排序", example = "0")
    private Integer sort;

    @Schema(description = "状态", example = "0")
    private Integer status;

    @Schema(description = "实例数量", example = "12")
    private Long objectCount;

    @Schema(description = "属性列表")
    private List<AiOntologyPropertyDO> properties;

}
