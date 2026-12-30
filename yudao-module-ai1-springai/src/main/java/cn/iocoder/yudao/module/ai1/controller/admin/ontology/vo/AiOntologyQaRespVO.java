package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Schema(description = "管理后台 - 本体智能问答 Response VO")
@Data
public class AiOntologyQaRespVO {

    @Schema(description = "回答", example = "找到 3 个客户：华东制造集团、南方物流、北方能源")
    private String answer;

    @Schema(description = "命中的对象类型编码", example = "customer")
    private String objectTypeCode;

    @Schema(description = "命中的对象类型名称", example = "客户")
    private String objectTypeName;

    @Schema(description = "模型生成的查询 DSL（JSON）")
    private String dsl;

    @Schema(description = "DSL 是否通过校验")
    private Boolean dslValid;

    @Schema(description = "结果总数", example = "3")
    private Integer total;

    @Schema(description = "是否走了关键词兜底（AI 不可用或 DSL 校验失败）")
    private Boolean fallback;

    @Schema(description = "提示信息（降级原因等）")
    private String message;

    @Schema(description = "使用的模型", example = "deepseek-v4-pro")
    private String model;

    @Schema(description = "耗时（毫秒）", example = "2350")
    private Long elapsedMs;

    @Schema(description = "命中的对象")
    private List<QaObject> objects = new ArrayList<>();

    @Schema(description = "一跳关联到的对象")
    private List<QaRelated> related = new ArrayList<>();

    @Schema(description = "执行轨迹")
    private List<TraceStep> trace = new ArrayList<>();

    @Schema(description = "问答结果对象")
    @Data
    public static class QaObject {

        @Schema(description = "实例编号")
        private Long id;

        @Schema(description = "实例名称")
        private String name;

        @Schema(description = "业务主键")
        private String code;

        @Schema(description = "对象类型名称")
        private String typeName;

        @Schema(description = "属性摘要（最多 8 个已填属性）")
        private Map<String, Object> properties;

    }

    @Schema(description = "关联对象")
    @Data
    public static class QaRelated {

        @Schema(description = "实例编号")
        private Long id;

        @Schema(description = "实例名称")
        private String name;

        @Schema(description = "业务主键")
        private String code;

        @Schema(description = "对象类型名称")
        private String typeName;

        @Schema(description = "经由的关系类型名称")
        private String viaLinkTypeName;

        @Schema(description = "方向：OUT 由命中对象指向它，IN 由它指向命中对象")
        private String direction;

    }

    @Schema(description = "执行轨迹步骤")
    @Data
    public static class TraceStep {

        @Schema(description = "步骤名", example = "生成查询 DSL")
        private String step;

        @Schema(description = "状态：OK / SKIP / FAIL", example = "OK")
        private String status;

        @Schema(description = "说明")
        private String detail;

        @Schema(description = "该步骤耗时（毫秒）")
        private Long elapsedMs;

    }

}
