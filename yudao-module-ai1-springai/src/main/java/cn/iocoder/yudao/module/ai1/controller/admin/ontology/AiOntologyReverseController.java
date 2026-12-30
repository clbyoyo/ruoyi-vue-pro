package cn.iocoder.yudao.module.ai1.controller.admin.ontology;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyColumnRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyDraftApplyReqVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyDraftRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyReverseReqVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyTableRespVO;
import cn.iocoder.yudao.module.ai1.service.ontology.AiOntologyReverseService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * AI 辅助建模：由数据库表反向生成本体
 *
 * @author yudao
 */
@Tag(name = "管理后台 - AI 辅助建模")
@RestController
@RequestMapping("/ai1/ontology/reverse")
@Validated
public class AiOntologyReverseController {

    @Resource
    private AiOntologyReverseService reverseService;

    @GetMapping("/table/list")
    @Operation(summary = "获得可选的数据库表列表")
    @Parameter(name = "datasourceId", description = "数据管理中的数据源配置编号；为空读系统主库")
    @Parameter(name = "keyword", description = "表名或表注释关键字")
    @Parameter(name = "includeSystem", description = "是否包含框架/中间件表")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:query')")
    public CommonResult<List<AiOntologyTableRespVO>> getTableList(
            @RequestParam(value = "datasourceId", required = false) Long datasourceId,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "includeSystem", required = false) Boolean includeSystem) {
        return success(reverseService.getTableList(datasourceId, keyword, includeSystem));
    }

    @GetMapping("/table/columns")
    @Operation(summary = "获得指定表的字段列表")
    @Parameter(name = "datasourceId", description = "数据管理中的数据源配置编号；为空读系统主库")
    @Parameter(name = "tableName", description = "表名", required = true)
    @PreAuthorize("@ss.hasPermission('ai1:ontology:query')")
    public CommonResult<List<AiOntologyColumnRespVO>> getColumnList(
            @RequestParam(value = "datasourceId", required = false) Long datasourceId,
            @RequestParam("tableName") String tableName) {
        return success(reverseService.getColumnList(datasourceId, tableName));
    }

    @PostMapping("/preview")
    @Operation(summary = "生成本体草案（规则推断 + AI 语义增强，不落库）")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:query')")
    public CommonResult<AiOntologyDraftRespVO> preview(@Valid @RequestBody AiOntologyReverseReqVO reqVO) {
        return success(reverseService.preview(reqVO));
    }

    @PostMapping("/apply")
    @Operation(summary = "应用本体草案，创建本体与建模元素")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:update')")
    public CommonResult<Long> applyDraft(@Valid @RequestBody AiOntologyDraftApplyReqVO reqVO) {
        return success(reverseService.applyDraft(reqVO));
    }

    /** 数据源编号无效 / 元数据读取失败时返回可读提示，不落到全局「系统异常」 */
    @ExceptionHandler(RuntimeException.class)
    public CommonResult<Map<String, Object>> handleBadRequest(RuntimeException e) {
        return CommonResult.error(400, e.getMessage());
    }

}
