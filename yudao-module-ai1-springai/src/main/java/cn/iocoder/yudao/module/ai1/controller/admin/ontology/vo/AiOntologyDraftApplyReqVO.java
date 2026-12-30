package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

@Schema(description = "管理后台 - 应用本体草案 Request VO")
@Data
public class AiOntologyDraftApplyReqVO {

    @Schema(description = "目标本体编号；为空时新建本体", example = "2")
    private Long ontologyId;

    @Schema(description = "新建本体的名称，ontologyId 为空时必填", example = "系统管理")
    private String ontologyName;

    @Schema(description = "新建本体的编码", example = "system_domain")
    private String ontologyCode;

    @Schema(description = "新建本体的业务域", example = "系统管理")
    private String domain;

    @Schema(description = "新建本体的描述")
    private String description;

    @Schema(description = "对象类型草案（只处理 selected=true 的）")
    private List<AiOntologyDraftObjectTypeVO> objectTypes;

    @Schema(description = "关系类型草案（只处理 selected=true 的）")
    private List<AiOntologyDraftLinkTypeVO> linkTypes;

}
