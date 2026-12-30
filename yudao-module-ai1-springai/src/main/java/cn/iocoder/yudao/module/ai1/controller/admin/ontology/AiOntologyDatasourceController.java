package cn.iocoder.yudao.module.ai1.controller.admin.ontology;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.ai1.service.ontology.AiOntologyDatasourceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 本体管理 - 数据管理（多类型 JDBC 连接配置）接口
 *
 * @author yudao
 */
@Tag(name = "管理后台 - AI 本体数据源配置")
@RestController
@RequestMapping("/ai1/ontology/datasource")
@Validated
public class AiOntologyDatasourceController {

    @Resource
    private AiOntologyDatasourceService datasourceService;

    @GetMapping("/types")
    @Operation(summary = "获得支持的数据库类型与驱动模板")
    public CommonResult<List<Map<String, Object>>> types() {
        return success(datasourceService.types());
    }

    @GetMapping("/list")
    @Operation(summary = "获得数据源配置列表")
    public CommonResult<List<Map<String, Object>>> list() {
        return success(datasourceService.list());
    }

    @GetMapping("/get")
    @Operation(summary = "获得数据源配置详情")
    @Parameter(name = "id", description = "编号", required = true)
    public CommonResult<Map<String, Object>> get(@RequestParam("id") Long id) {
        return success(datasourceService.get(id));
    }

    @PostMapping("/save")
    @Operation(summary = "新增或更新数据源配置")
    public CommonResult<Map<String, Object>> save(@RequestBody Map<String, Object> req) {
        return success(datasourceService.save(req));
    }

    @PostMapping("/delete")
    @Operation(summary = "删除数据源配置")
    @Parameter(name = "id", description = "编号", required = true)
    public CommonResult<Boolean> delete(@RequestParam("id") Long id) {
        return success(datasourceService.delete(id));
    }

    @PostMapping("/test")
    @Operation(summary = "测试 JDBC 连接（可按 id 或表单参数）")
    public CommonResult<Map<String, Object>> test(@RequestBody(required = false) Map<String, Object> req) {
        return success(datasourceService.test(req == null ? Map.of() : req));
    }

    @GetMapping("/tables")
    @Operation(summary = "获得数据源中的表与视图")
    public CommonResult<List<Map<String, Object>>> tables(@RequestParam("id") Long id) {
        return success(datasourceService.tables(id));
    }

    @GetMapping("/columns")
    @Operation(summary = "获得指定表的字段")
    public CommonResult<List<Map<String, Object>>> columns(@RequestParam("id") Long id,
                                                          @RequestParam("table") String table) {
        return success(datasourceService.columns(id, table));
    }

    @GetMapping("/preview")
    @Operation(summary = "预览指定表前 N 行（只读）")
    public CommonResult<Map<String, Object>> preview(@RequestParam("id") Long id,
                                                     @RequestParam("table") String table,
                                                     @RequestParam(value = "limit", required = false, defaultValue = "10") Integer limit) {
        return success(datasourceService.preview(id, table, limit == null ? 10 : limit));
    }

    /** 参数校验失败直接返回可读提示，不落到全局「系统异常」 */
    @ExceptionHandler(IllegalArgumentException.class)
    public CommonResult<Map<String, Object>> handleIllegalArgument(IllegalArgumentException e) {
        return CommonResult.error(400, e.getMessage());
    }
}
