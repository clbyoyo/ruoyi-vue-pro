package cn.iocoder.yudao.module.ai1.controller.admin.ontology;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.*;
import cn.iocoder.yudao.module.ai1.service.ontology.AiOntologyDataService;
import cn.iocoder.yudao.module.ai1.service.ontology.AiOntologyGenerateService;
import cn.iocoder.yudao.module.ai1.service.ontology.AiOntologySourceService;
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

@Tag(name = "管理后台 - AI 本体数据")
@RestController
@RequestMapping("/ai1/ontology/data")
@Validated
public class AiOntologyDataController {

    @Resource
    private AiOntologyDataService dataService;

    @Resource
    private AiOntologySourceService sourceService;

    @Resource
    private AiOntologyGenerateService generateService;

    @GetMapping("/object/page")
    @Operation(summary = "获得实例分页")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:data:query')")
    public CommonResult<PageResult<AiOntologyObjectRespVO>> getObjectPage(@Valid AiOntologyObjectPageReqVO reqVO) {
        return success(dataService.getObjectPage(reqVO));
    }

    @GetMapping("/object/get")
    @Operation(summary = "获得实例详情（含关联关系）")
    @Parameter(name = "id", description = "编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:data:query')")
    public CommonResult<AiOntologyObjectRespVO> getObject(@RequestParam("id") Long id) {
        return success(dataService.getObject(id));
    }

    @GetMapping("/object/360")
    @Operation(summary = "获得实例的 360 视图（属性分组 + 关联对象分组）")
    @Parameter(name = "id", description = "编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:data:query')")
    public CommonResult<AiOntologyObject360RespVO> getObject360(@RequestParam("id") Long id) {
        return success(dataService.getObject360(id));
    }

    @GetMapping("/object/simple-list")
    @Operation(summary = "获得实例精简列表，用于关系选择")
    @Parameter(name = "objectTypeId", description = "对象类型编号", required = true)
    @PreAuthorize("@ss.hasPermission('ai1:ontology:data:query')")
    public CommonResult<List<AiOntologyObjectRespVO>> getObjectSimpleList(@RequestParam("objectTypeId") Long objectTypeId,
                                                                         @RequestParam(value = "keyword", required = false) String keyword) {
        return success(dataService.getObjectSimpleList(objectTypeId, keyword));
    }

    @PostMapping("/object/create")
    @Operation(summary = "创建实例")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:data:create')")
    public CommonResult<Long> createObject(@RequestBody @Valid AiOntologyObjectSaveReqVO createReqVO) {
        return success(dataService.createObject(createReqVO));
    }

    @PutMapping("/object/update")
    @Operation(summary = "更新实例")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:data:update')")
    public CommonResult<Boolean> updateObject(@RequestBody @Valid AiOntologyObjectSaveReqVO updateReqVO) {
        dataService.updateObject(updateReqVO);
        return success(true);
    }

    @DeleteMapping("/object/delete")
    @Operation(summary = "删除实例")
    @Parameter(name = "id", description = "编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:data:delete')")
    public CommonResult<Boolean> deleteObject(@RequestParam("id") Long id) {
        dataService.deleteObject(id);
        return success(true);
    }

    @DeleteMapping("/link/delete")
    @Operation(summary = "删除实例关系")
    @Parameter(name = "id", description = "关系编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:data:update')")
    public CommonResult<Boolean> deleteLink(@RequestParam("id") Long id) {
        dataService.deleteLink(id);
        return success(true);
    }

    @GetMapping("/graph")
    @Operation(summary = "获得图谱数据")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:data:query')")
    public CommonResult<AiOntologyGraphRespVO> getGraph(@RequestParam("ontologyId") Long ontologyId,
                                                        @RequestParam(value = "objectTypeIds", required = false) List<Long> objectTypeIds,
                                                        @RequestParam(value = "limit", required = false) Integer limit) {
        return success(dataService.getGraph(ontologyId, objectTypeIds, limit));
    }

    @PostMapping("/object/import")
    @Operation(summary = "CSV 导入实例")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:data:import')")
    public CommonResult<AiOntologyImportRespVO> importObjects(@RequestBody @Valid AiOntologyImportReqVO reqVO) {
        return success(dataService.importObjects(reqVO));
    }

    @GetMapping("/property/options")
    @Operation(summary = "获得属性可选值（来自对象类型对应的数据库字段）")
    @Parameter(name = "objectTypeId", description = "对象类型编号", required = true)
    @Parameter(name = "propertyCodes", description = "需要的属性编码，不传表示全部")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:data:query')")
    public CommonResult<Map<String, List<String>>> getPropertyOptions(
            @RequestParam("objectTypeId") Long objectTypeId,
            @RequestParam(value = "propertyCodes", required = false) List<String> propertyCodes) {
        return success(sourceService.getPropertyOptions(objectTypeId, propertyCodes));
    }

    @PostMapping("/object/generate")
    @Operation(summary = "AI 生成实例草案（不落库）")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:data:create')")
    public CommonResult<AiOntologyGenerateRespVO> generateObjects(@RequestBody @Valid AiOntologyGenerateReqVO reqVO) {
        return success(generateService.generate(reqVO));
    }

    @PostMapping("/object/generate/save")
    @Operation(summary = "批量写入已确认的实例草案")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:data:create')")
    public CommonResult<AiOntologyImportRespVO> saveGeneratedObjects(@RequestBody @Valid AiOntologyBatchSaveReqVO reqVO) {
        return success(generateService.saveBatch(reqVO));
    }

}
