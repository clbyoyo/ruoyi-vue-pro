package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;
import java.util.Map;

@Schema(description = "管理后台 - 本体实例 AI 生成 Response VO")
@Data
public class AiOntologyGenerateRespVO {

    @Schema(description = "对象类型名称", example = "合同")
    private String objectTypeName;

    @Schema(description = "来源表名，为空表示该对象类型没有对应的数据库表", example = "ai1_agent")
    private String sourceTable;

    @Schema(description = "是否真的用上了 AI", example = "true")
    private Boolean aiUsed;

    @Schema(description = "实际数据来源：SYSTEM 系统数据（源表真实数据） / AI AI 生成", example = "SYSTEM")
    private String origin;

    @Schema(description = "模型编号", example = "1")
    private Long modelId;

    @Schema(description = "模型标识", example = "deepseek-chat")
    private String model;

    @Schema(description = "提示信息：AI 是否成功、失败原因、被丢弃的行数等")
    private String message;

    @Schema(description = "耗时（毫秒）", example = "5200")
    private Integer elapsedMs;

    @Schema(description = "生成的关联关系条数合计", example = "6")
    private Integer linkCount;

    @Schema(description = "生成的实例草案")
    private List<Item> items;

    @Schema(description = "单条实例草案")
    @Data
    public static class Item {

        @Schema(description = "批次内引用键，如 i1，供其它条目引用本体内的自关联", example = "i1")
        private String key;

        @Schema(description = "属性值，键为属性编码")
        private Map<String, Object> properties;

        @Schema(description = "该实例的关联关系草案")
        private List<Link> links;

    }

    @Schema(description = "关联关系草案")
    @Data
    public static class Link {

        @Schema(description = "关系类型编号", example = "1")
        private Long linkTypeId;

        @Schema(description = "关系类型名称", example = "所属客户")
        private String linkTypeName;

        @Schema(description = "关系基数", example = "N:1")
        private String cardinality;

        @Schema(description = "方向：OUT 表示当前实例是源，IN 表示当前实例是目标", example = "OUT")
        private String direction;

        @Schema(description = "对端已存在实例编号，与 peerIndex 二选一", example = "3")
        private Long peerId;

        @Schema(description = "对端指向本批次第几条（0 基），与 peerId 二选一", example = "1")
        private Integer peerIndex;

        @Schema(description = "对端实例名称", example = "中国移动")
        private String peerName;

        @Schema(description = "对端对象类型名称", example = "客户")
        private String peerTypeName;

    }

}
