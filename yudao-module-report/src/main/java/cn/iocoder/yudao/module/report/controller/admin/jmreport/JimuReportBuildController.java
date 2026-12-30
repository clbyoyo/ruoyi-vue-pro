package cn.iocoder.yudao.module.report.controller.admin.jmreport;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.report.service.jmreport.JimuReportBuildService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId;

/**
 * 管理后台 - 积木报表构建接口
 *
 * 供宽表管理「构建报表」与 AI 工具调用：把宽表 / SQL 转成标准积木报表（可直接在积木设计器与预览页打开）
 *
 * @author yudao
 */
@Tag(name = "管理后台 - 积木报表构建")
@RestController
@RequestMapping("/report/jimu")
@Validated
public class JimuReportBuildController {

    @Resource
    private JimuReportBuildService buildService;

    @PostMapping("/build-from-model")
    @Operation(summary = "基于宽表构建积木报表", description = "发布模型已输出实体表时直接以实体表作为数据集基础表，否则用宽表编译 SQL 与字段创建数据集并生成积木报表（标题 + 表头 + 数据行）")
    public CommonResult<Map<String, Object>> buildFromModel(@RequestBody(required = false) Map<String, Object> req) {
        return success(buildService.buildFromModel(req == null ? Map.of() : req, getLoginUserId()));
    }

    @PostMapping("/build-from-sql")
    @Operation(summary = "基于 SQL 构建积木报表", description = "按只读 SQL 的字段创建 SQL 数据集并生成积木报表")
    public CommonResult<Map<String, Object>> buildFromSql(@RequestBody(required = false) Map<String, Object> req) {
        return success(buildService.buildFromSql(req == null ? Map.of() : req, getLoginUserId()));
    }

    @GetMapping("/code-exists")
    @Operation(summary = "报表编码是否已存在")
    @Parameter(name = "code", description = "报表编码", required = true)
    public CommonResult<Boolean> codeExists(@RequestParam("code") String code) {
        return success(buildService.isCodeExists(code));
    }

    @GetMapping("/list")
    @Operation(summary = "积木报表列表")
    @Parameter(name = "keyword", description = "名称或编码关键字", required = false)
    public CommonResult<List<Map<String, Object>>> list(@RequestParam(value = "keyword", required = false) String keyword) {
        return success(buildService.listReports(keyword));
    }

    @GetMapping("/get")
    @Operation(summary = "积木报表详情（含数据集与字段）")
    @Parameter(name = "id", description = "报表编号", required = true)
    public CommonResult<Map<String, Object>> get(@RequestParam("id") String id) {
        return success(buildService.getReport(id));
    }

    @PostMapping("/delete")
    @Operation(summary = "删除积木报表（含数据集与字段）")
    @Parameter(name = "id", description = "报表编号", required = true)
    public CommonResult<Boolean> delete(@RequestParam("id") String id) {
        buildService.deleteReport(id);
        return success(true);
    }

}
