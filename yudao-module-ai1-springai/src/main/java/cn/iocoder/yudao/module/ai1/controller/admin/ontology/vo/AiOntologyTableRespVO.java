package cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

@Schema(description = "管理后台 - 可选数据库表 Response VO")
@Data
public class AiOntologyTableRespVO {

    @Schema(description = "表名", example = "system_users")
    private String tableName;

    @Schema(description = "表注释（中文名）", example = "用户表")
    private String tableComment;

    @Schema(description = "字段数", example = "24")
    private Integer columnCount;

    @Schema(description = "估算行数", example = "1280")
    private Long tableRows;

    @Schema(description = "主键字段")
    private List<String> primaryKeys;

    @Schema(description = "外键数量", example = "2")
    private Integer foreignKeyCount;

    @Schema(description = "是否业务表：false 表示系统/框架/中间件表，默认不展示")
    private Boolean business;

    @Schema(description = "推断不展示的原因，如：系统表前缀 system_")
    private String skipReason;

}
