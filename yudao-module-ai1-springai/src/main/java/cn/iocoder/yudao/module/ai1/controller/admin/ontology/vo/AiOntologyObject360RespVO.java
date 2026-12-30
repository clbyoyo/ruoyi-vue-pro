package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Schema(description = "管理后台 - 本体实例 360 视图 Response VO")
@Data
public class AiOntologyObject360RespVO {

    // ==================== 对象本体信息 ====================

    @Schema(description = "实例编号", example = "1")
    private Long id;

    @Schema(description = "本体编号", example = "1")
    private Long ontologyId;

    @Schema(description = "对象类型编号", example = "1")
    private Long objectTypeId;

    @Schema(description = "对象类型名称", example = "客户")
    private String typeName;

    @Schema(description = "对象类型编码", example = "customer")
    private String typeCode;

    @Schema(description = "对象类型图标")
    private String typeIcon;

    @Schema(description = "对象类型配色")
    private String typeColor;

    @Schema(description = "实例名称", example = "华东制造集团")
    private String name;

    @Schema(description = "业务主键", example = "C-001")
    private String code;

    @Schema(description = "来源：MANUAL/IMPORT/AI/SYSTEM（SAMPLE 为历史值）", example = "MANUAL")
    private String source;

    @Schema(description = "状态", example = "0")
    private Integer status;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @Schema(description = "最近同步时间")
    private LocalDateTime syncTime;

    // ==================== 统计 ====================

    @Schema(description = "属性总数", example = "8")
    private Integer totalProperties;

    @Schema(description = "已填写属性数", example = "6")
    private Integer filledProperties;

    @Schema(description = "属性填报完整度（百分比）", example = "75")
    private Integer completeness;

    @Schema(description = "关联关系总数", example = "5")
    private Integer linkCount;

    // ==================== 明细 ====================

    @Schema(description = "属性分组（基本信息 / 业务属性 / 时间信息 / 关联引用）")
    private List<PropertyGroup> propertyGroups;

    @Schema(description = "关联对象分组（按关系类型）")
    private List<LinkGroup> linkGroups;

    @Schema(description = "属性分组")
    @Data
    public static class PropertyGroup {

        @Schema(description = "分组名称", example = "基本信息")
        private String groupName;

        @Schema(description = "分组内属性")
        private List<PropertyItem> properties;

    }

    @Schema(description = "属性项")
    @Data
    public static class PropertyItem {

        @Schema(description = "属性编码", example = "creditLevel")
        private String code;

        @Schema(description = "属性名称", example = "信用等级")
        private String name;

        @Schema(description = "数据类型", example = "ENUM")
        private String dataType;

        @Schema(description = "是否必填")
        private Boolean required;

        @Schema(description = "是否已填写")
        private Boolean filled;

        @Schema(description = "原始值")
        private Object value;

        @Schema(description = "展示值（枚举已翻译、引用已换名称）", example = "AAA")
        private String displayValue;

        @Schema(description = "枚举编号")
        private Long enumId;

        @Schema(description = "引用对象类型编号")
        private Long refObjectTypeId;

        @Schema(description = "引用对象类型名称", example = "联系人")
        private String refObjectTypeName;

    }

    @Schema(description = "关系分组")
    @Data
    public static class LinkGroup {

        @Schema(description = "关系类型编号", example = "1")
        private Long linkTypeId;

        @Schema(description = "关系类型名称", example = "签订合同")
        private String linkTypeName;

        @Schema(description = "关系类型编码", example = "signContract")
        private String linkTypeCode;

        @Schema(description = "基数", example = "1:N")
        private String cardinality;

        @Schema(description = "方向：OUT 本对象为源 / IN 本对象为目标 / MIXED 双向都有", example = "OUT")
        private String direction;

        @Schema(description = "该关系下的对象数", example = "3")
        private Integer count;

        @Schema(description = "关联对象")
        private List<LinkItem> items;

    }

    @Schema(description = "关联对象")
    @Data
    public static class LinkItem {

        @Schema(description = "关系编号", example = "1")
        private Long linkId;

        @Schema(description = "对端实例编号", example = "3")
        private Long peerId;

        @Schema(description = "对端实例名称", example = "2026 年度框架协议")
        private String peerName;

        @Schema(description = "对端业务主键")
        private String peerCode;

        @Schema(description = "对端类型名称", example = "合同")
        private String peerTypeName;

        @Schema(description = "对端类型图标")
        private String peerTypeIcon;

        @Schema(description = "对端类型配色")
        private String peerTypeColor;

        @Schema(description = "方向：OUT 表示对端是目标，IN 表示对端是源", example = "OUT")
        private String direction;

    }

}
