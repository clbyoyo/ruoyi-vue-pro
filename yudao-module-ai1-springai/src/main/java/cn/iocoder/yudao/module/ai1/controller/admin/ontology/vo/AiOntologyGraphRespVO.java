package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Schema(description = "管理后台 - 本体图谱 Response VO")
@Data
public class AiOntologyGraphRespVO {

    @Schema(description = "节点")
    private List<Node> nodes;

    @Schema(description = "边")
    private List<Edge> edges;

    @Schema(description = "节点总数（未截断）", example = "1280")
    private Long totalNodes;

    @Schema(description = "是否被截断", example = "false")
    private Boolean truncated;

    @Schema(description = "节点")
    @Data
    public static class Node {

        @Schema(description = "实例编号", example = "1")
        private Long id;

        @Schema(description = "显示名", example = "华东制造集团")
        private String label;

        @Schema(description = "对象类型编号", example = "1")
        private Long typeId;

        @Schema(description = "对象类型名称", example = "客户")
        private String typeName;

        @Schema(description = "对象类型编码", example = "customer")
        private String typeCode;

        @Schema(description = "颜色", example = "#409eff")
        private String color;

        @Schema(description = "属性")
        private Map<String, Object> properties;

    }

    @Schema(description = "边")
    @Data
    public static class Edge {

        @Schema(description = "关系编号", example = "1")
        private Long id;

        @Schema(description = "源节点", example = "1")
        private Long source;

        @Schema(description = "目标节点", example = "3")
        private Long target;

        @Schema(description = "关系名称", example = "签订合同")
        private String label;

        @Schema(description = "关系类型编号", example = "1")
        private Long linkTypeId;

        @Schema(description = "基数", example = "1:N")
        private String cardinality;

    }

}
