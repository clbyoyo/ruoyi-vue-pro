package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Schema(description = "管理后台 - 本体实例 Response VO")
@Data
public class AiOntologyObjectRespVO {

    @Schema(description = "编号", example = "1")
    private Long id;

    @Schema(description = "本体编号", example = "1")
    private Long ontologyId;

    @Schema(description = "对象类型编号", example = "1")
    private Long objectTypeId;

    @Schema(description = "对象类型名称", example = "客户")
    private String typeName;

    @Schema(description = "实例名称", example = "华东制造集团")
    private String name;

    @Schema(description = "业务主键", example = "C-001")
    private String code;

    @Schema(description = "属性值")
    private Map<String, Object> properties;

    @Schema(description = "来源", example = "MANUAL")
    private String source;

    @Schema(description = "状态", example = "0")
    private Integer status;

    @Schema(description = "最近同步时间")
    private LocalDateTime syncTime;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @Schema(description = "关联关系")
    private List<LinkVO> links;

    @Schema(description = "实例关系")
    @Data
    public static class LinkVO {

        @Schema(description = "关系编号", example = "1")
        private Long id;

        @Schema(description = "关系类型编号", example = "1")
        private Long linkTypeId;

        @Schema(description = "关系类型名称", example = "签订合同")
        private String linkTypeName;

        @Schema(description = "基数", example = "1:N")
        private String cardinality;

        @Schema(description = "方向：OUT 表示对端是目标，IN 表示对端是源", example = "OUT")
        private String direction;

        @Schema(description = "对端实例编号", example = "3")
        private Long peerId;

        @Schema(description = "对端实例名称", example = "2026 年度框架协议")
        private String peerName;

        @Schema(description = "对端类型名称", example = "合同")
        private String peerTypeName;

    }

}
