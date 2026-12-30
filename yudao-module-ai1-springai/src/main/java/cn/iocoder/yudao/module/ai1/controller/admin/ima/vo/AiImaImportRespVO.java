package cn.iocoder.yudao.module.ai1.controller.admin.ima.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Schema(description = "管理后台 - 引入 IMA 知识库 Response VO")
@Data
public class AiImaImportRespVO {

    @Schema(description = "新增引入数量", example = "2")
    private Integer importedCount = 0;

    @Schema(description = "已存在跳过数量", example = "1")
    private Integer skippedCount = 0;

    @Schema(description = "新增引入的本地知识库编号")
    private List<Long> knowledgeIds = new ArrayList<>();

}
