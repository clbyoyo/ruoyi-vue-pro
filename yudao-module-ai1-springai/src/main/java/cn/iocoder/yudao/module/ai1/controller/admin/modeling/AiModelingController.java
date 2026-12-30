package cn.iocoder.yudao.module.ai1.controller.admin.modeling;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.ai1.service.modeling.AiModelingAiService;
import cn.iocoder.yudao.module.ai1.service.modeling.AiModelingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId;

/**
 * 可视化建模（DragModeler 风格画布）接口
 *
 * @author yudao
 */
@Tag(name = "管理后台 - AI1 可视化建模")
@RestController
@RequestMapping("/ai1/modeling")
@Validated
public class AiModelingController {

    @Resource
    private AiModelingService modelingService;
    @Resource
    private AiModelingAiService aiModelingAiService;

    // ==================== 模型 ====================

    @GetMapping("/model/list")
    @Operation(summary = "模型列表")
    public CommonResult<List<Map<String, Object>>> listModels(@RequestParam(value = "keyword", required = false) String keyword,
                                                              @RequestParam(value = "status", required = false) String status) {
        return success(modelingService.listModels(keyword, status));
    }

    @GetMapping("/model/get")
    @Operation(summary = "模型详情（含画布 IR）")
    public CommonResult<Map<String, Object>> getModel(@RequestParam("id") Long id) {
        return success(modelingService.getModel(id));
    }

    @PostMapping("/model/save")
    @Operation(summary = "保存模型（新建或更新草稿）")
    public CommonResult<Map<String, Object>> saveModel(@RequestBody Map<String, Object> req) {
        return success(modelingService.saveModel(req == null ? Map.of() : req));
    }

    @PostMapping("/model/update-category")
    @Operation(summary = "更新模型分类（业务分类 / 主题分类，字典值支持在数据字典自定义）")
    public CommonResult<Map<String, Object>> updateModelCategory(@RequestBody Map<String, Object> req) {
        Map<String, Object> body = req == null ? Map.of() : req;
        Object idObj = body.get("id");
        Long id = idObj == null ? null : Long.valueOf(String.valueOf(idObj));
        return success(modelingService.updateModelCategory(id,
                body.get("bizCategory") == null ? null : String.valueOf(body.get("bizCategory")),
                body.get("topicCategory") == null ? null : String.valueOf(body.get("topicCategory"))));
    }

    @PostMapping("/model/ai-create")
    @Operation(summary = "AI 建模：按所选数据表、模型思路、模型依据与知识库生成画布，并调用建模画布 MCP 创建模型草稿")
    public CommonResult<Map<String, Object>> aiCreateModel(@RequestBody(required = false) Map<String, Object> req) {
        return success(aiModelingAiService.aiCreateModel(req == null ? Map.of() : req, getLoginUserId()));
    }

    @PostMapping("/model/ai-optimize")
    @Operation(summary = "AI 优化画布：对 AI 建模生成的画布进行性能与结构优化，返回优化后的画布 IR（不直接保存）")
    public CommonResult<Map<String, Object>> aiOptimizeModel(@RequestBody(required = false) Map<String, Object> req) {
        return success(aiModelingAiService.aiOptimizeModel(req == null ? Map.of() : req, getLoginUserId()));
    }

    @PostMapping("/model/ai-report-draft")
    @Operation(summary = "AI 生成报表草稿：按宽表字段与需求生成报表配置草稿（不落库），供宽表管理构建报表使用")
    public CommonResult<Map<String, Object>> aiReportDraft(@RequestBody(required = false) Map<String, Object> req) {
        return success(aiModelingAiService.generateReportDraft(req == null ? Map.of() : req, getLoginUserId()));
    }

    @PostMapping("/model/delete")
    @Operation(summary = "删除模型")
    public CommonResult<Boolean> deleteModel(@RequestParam("id") Long id) {
        return success(modelingService.deleteModel(id));
    }

    @PostMapping("/model/copy")
    @Operation(summary = "复制模型为新草稿")
    public CommonResult<Map<String, Object>> copyModel(@RequestParam("id") Long id) {
        return success(modelingService.copyModel(id));
    }

    @PostMapping("/model/publish")
    @Operation(summary = "校验并发布模型（发布后画布只读）")
    public CommonResult<Map<String, Object>> publishModel(@RequestBody(required = false) Map<String, Object> req) {
        Map<String, Object> body = req == null ? Map.of() : req;
        Object id = body.get("id");
        Long modelId = null;
        if (id instanceof Number) {
            modelId = ((Number) id).longValue();
        } else if (id != null && !String.valueOf(id).trim().isEmpty()) {
            try {
                modelId = Long.parseLong(String.valueOf(id).trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("模型编号格式不正确");
            }
        }
        String remark = body.get("remark") == null ? null : String.valueOf(body.get("remark"));
        return success(modelingService.publishModel(modelId, remark));
    }

    @PostMapping("/model/unpublish")
    @Operation(summary = "取消发布模型（回到草稿可编辑，存在下游引用时拦截）")
    public CommonResult<Map<String, Object>> unpublishModel(@RequestBody(required = false) Map<String, Object> req) {
        Map<String, Object> body = req == null ? Map.of() : req;
        return success(modelingService.unpublishModel(parseModelId(body.get("id"))));
    }

    private Long parseModelId(Object id) {
        if (id instanceof Number) {
            return ((Number) id).longValue();
        }
        if (id != null && !String.valueOf(id).trim().isEmpty()) {
            try {
                return Long.parseLong(String.valueOf(id).trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("模型编号格式不正确");
            }
        }
        throw new IllegalArgumentException("模型编号不能为空");
    }

    @GetMapping("/model/published-list")
    @Operation(summary = "已发布模型清单（可供下游模型引用）")
    public CommonResult<List<Map<String, Object>>> publishedModels() {
        return success(modelingService.listPublishedModels());
    }

    @GetMapping("/model/versions")
    @Operation(summary = "模型发布版本历史")
    public CommonResult<List<Map<String, Object>>> modelVersions(@RequestParam("id") Long id) {
        return success(modelingService.listModelVersions(id));
    }

    @PostMapping("/model/rollback")
    @Operation(summary = "回滚历史版本为草稿")
    public CommonResult<Map<String, Object>> rollbackModel(@RequestBody(required = false) Map<String, Object> req) {
        Map<String, Object> body = req == null ? Map.of() : req;
        Long id = toLong(body.get("id"), "模型编号格式不正确");
        Integer version = null;
        Object v = body.get("version");
        if (v instanceof Number) {
            version = ((Number) v).intValue();
        } else if (v != null && !String.valueOf(v).trim().isEmpty()) {
            try {
                version = Integer.parseInt(String.valueOf(v).trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("版本号格式不正确");
            }
        }
        return success(modelingService.rollbackModelVersion(id, version));
    }

    // ==================== 资源权限 ====================

    @GetMapping("/perm/get")
    @Operation(summary = "查询角色资源权限")
    public CommonResult<Map<String, Object>> getPermissions(@RequestParam("roleId") Long roleId) {
        return success(modelingService.getPermissions(roleId));
    }

    @PostMapping("/perm/save")
    @Operation(summary = "覆盖式保存角色资源权限")
    public CommonResult<Map<String, Object>> savePermissions(@RequestBody(required = false) Map<String, Object> req) {
        return success(modelingService.savePermissions(req == null ? Map.of() : req));
    }

    @GetMapping("/perm/resources")
    @Operation(summary = "权限页角色与五类资源清单")
    public CommonResult<Map<String, Object>> permResources(
            @RequestParam(value = "refresh", required = false, defaultValue = "false") boolean refresh) {
        return success(modelingService.permResources(refresh));
    }

    @GetMapping("/perm/row-columns")
    @Operation(summary = "Excel 注册表 / 已发布模型的行级条件可选字段")
    public CommonResult<Map<String, Object>> permRowColumns(
            @RequestParam("resourceType") String resourceType,
            @RequestParam("resourceKey") String resourceKey) {
        return success(modelingService.permRowColumns(resourceType, resourceKey));
    }

    private Long toLong(Object o, String errMsg) {
        if (o instanceof Number) {
            return ((Number) o).longValue();
        }
        if (o == null || String.valueOf(o).trim().isEmpty()) {
            throw new IllegalArgumentException(errMsg);
        }
        try {
            return Long.parseLong(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(errMsg);
        }
    }

    @GetMapping("/model/columns")
    @Operation(summary = "已发布模型的输出字段")
    public CommonResult<Map<String, Object>> modelColumns(@RequestParam("id") Long id) {
        return success(modelingService.modelColumns(id));
    }

    // ==================== 校验 / 编译 / 预览 / 血缘 / 白皮书 ====================

    @PostMapping("/validate")
    @Operation(summary = "校验画布 IR")
    public CommonResult<Map<String, Object>> validate(@RequestBody(required = false) Map<String, Object> req) {
        Map<String, Object> graph = req == null ? null : castMap(req.get("graph"));
        return success(modelingService.validateGraph(graph));
    }

    @PostMapping("/compile")
    @Operation(summary = "编译为 SQL（查看 SQL）")
    public CommonResult<Map<String, Object>> compile(@RequestBody Map<String, Object> req) {
        return success(modelingService.compileModel(req == null ? Map.of() : req));
    }

    @PostMapping("/preview")
    @Operation(summary = "编译并执行数据预览（只读）")
    public CommonResult<Map<String, Object>> preview(@RequestBody Map<String, Object> req) {
        return success(modelingService.previewModel(req == null ? Map.of() : req));
    }

    @PostMapping("/preview/cancel")
    @Operation(summary = "停止当前数据预览任务（强制取消正在执行的查询）")
    public CommonResult<Map<String, Object>> cancelPreview(@RequestBody(required = false) Map<String, Object> req) {
        return success(modelingService.cancelPreview(req == null ? Map.of() : req));
    }

    @PostMapping("/lineage")
    @Operation(summary = "血缘分析")
    public CommonResult<Map<String, Object>> lineage(@RequestBody Map<String, Object> req) {
        return success(modelingService.lineageModel(req == null ? Map.of() : req));
    }

    @GetMapping("/whitepaper")
    @Operation(summary = "生成模型白皮书")
    public CommonResult<Map<String, Object>> whitepaper(@RequestParam("id") Long id) {
        return success(modelingService.whitepaper(id));
    }

    // ==================== 注册数据源 ====================

    @GetMapping("/source/list")
    @Operation(summary = "注册数据源列表（Excel / REST）")
    public CommonResult<List<Map<String, Object>>> listSources(@RequestParam(value = "type", required = false) String type) {
        return success(modelingService.listSources(type));
    }

    @PostMapping("/source/save")
    @Operation(summary = "保存注册数据源")
    public CommonResult<Map<String, Object>> saveSource(@RequestBody Map<String, Object> req) {
        return success(modelingService.saveSource(req == null ? Map.of() : req));
    }

    @PostMapping("/source/delete")
    @Operation(summary = "删除注册数据源")
    public CommonResult<Boolean> deleteSource(@RequestParam("id") Long id) {
        return success(modelingService.deleteSource(id));
    }

    @PostMapping("/source/rest/test")
    @Operation(summary = "测试 RESTful 接口并解析字段")
    public CommonResult<Map<String, Object>> testRest(@RequestBody Map<String, Object> req) {
        return success(modelingService.testRest(req == null ? Map.of() : req));
    }

    @PostMapping("/source/excel/parse")
    @Operation(summary = "解析上传的 Excel / CSV 文件（支持多行表头、合并单元格拆分与跳过行）")
    public CommonResult<Map<String, Object>> parseExcel(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "headerStartRow", required = false, defaultValue = "1") Integer headerStartRow,
            @RequestParam(value = "headerEndRow", required = false, defaultValue = "1") Integer headerEndRow,
            @RequestParam(value = "skipRows", required = false, defaultValue = "") String skipRows,
            @RequestParam(value = "sheetName", required = false, defaultValue = "") String sheetName) {
        return success(modelingService.parseExcel(file, headerStartRow, headerEndRow, skipRows, sheetName));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> castMap(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : null;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public CommonResult<Map<String, Object>> handleIllegalArgument(IllegalArgumentException e) {
        return CommonResult.error(400, e.getMessage());
    }

    @ExceptionHandler(IllegalStateException.class)
    public CommonResult<Map<String, Object>> handleIllegalState(IllegalStateException e) {
        return CommonResult.error(500, e.getMessage());
    }
}
