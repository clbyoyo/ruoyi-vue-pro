package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Schema(description = "管理后台 - 本体版本对比 Response VO")
@Data
public class AiOntologyVersionDiffRespVO {

    @Schema(description = "基线版本号", example = "v1")
    private String baseVersion;

    @Schema(description = "目标版本号", example = "v2")
    private String targetVersion;

    @Schema(description = "变更摘要", example = "新增 1 个对象类型、2 个属性；删除 1 条关系类型")
    private String summary;

    @Schema(description = "对象类型变更")
    private ObjectTypeDiff objectTypes = new ObjectTypeDiff();

    @Schema(description = "关系类型变更")
    private LinkTypeDiff linkTypes = new LinkTypeDiff();

    @Schema(description = "是否存在差异")
    private Boolean changed;

    @Data
    public static class ObjectTypeDiff {

        @Schema(description = "新增对象类型")
        private List<NamedItem> added = new ArrayList<>();

        @Schema(description = "删除对象类型")
        private List<NamedItem> removed = new ArrayList<>();

        @Schema(description = "修改对象类型（属性级差异）")
        private List<ModifiedObjectType> changed = new ArrayList<>();

    }

    @Data
    public static class LinkTypeDiff {

        @Schema(description = "新增关系类型")
        private List<NamedItem> added = new ArrayList<>();

        @Schema(description = "删除关系类型")
        private List<NamedItem> removed = new ArrayList<>();

        @Schema(description = "修改关系类型")
        private List<NamedItem> changed = new ArrayList<>();

    }

    @Data
    public static class NamedItem {

        @Schema(description = "编码", example = "customer")
        private String code;

        @Schema(description = "名称", example = "客户")
        private String name;

    }

    @Data
    public static class ModifiedObjectType {

        @Schema(description = "编码", example = "customer")
        private String code;

        @Schema(description = "名称", example = "客户")
        private String name;

        @Schema(description = "新增属性")
        private List<NamedItem> propertiesAdded = new ArrayList<>();

        @Schema(description = "删除属性")
        private List<NamedItem> propertiesRemoved = new ArrayList<>();

        @Schema(description = "修改属性")
        private List<ModifiedProperty> propertiesChanged = new ArrayList<>();

    }

    @Data
    public static class ModifiedProperty {

        @Schema(description = "编码", example = "creditLevel")
        private String code;

        @Schema(description = "名称", example = "信用等级")
        private String name;

        @Schema(description = "变化描述", example = "数据类型 TEXT → ENUM；必填 否 → 是")
        private String detail;

    }

}
