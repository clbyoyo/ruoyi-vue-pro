package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Schema(description = "管理后台 - 本体分页 Request VO")
@Data
@EqualsAndHashCode(callSuper = true)
public class AiOntologyPageReqVO extends PageParam {

    @Schema(description = "本体名称", example = "企业运营")
    private String name;

    @Schema(description = "本体编码", example = "enterprise_ops")
    private String code;

    @Schema(description = "状态", example = "0")
    private Integer status;

}
