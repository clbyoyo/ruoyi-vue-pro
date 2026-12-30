package cn.iocoder.yudao.module.ai1.controller.admin.ontology;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyVersionDiffRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyVersionRespVO;
import cn.iocoder.yudao.module.ai1.service.ontology.AiOntologyVersionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@Tag(name = "管理后台 - AI 本体版本")
@RestController
@RequestMapping("/ai1/ontology/version")
@Validated
public class AiOntologyVersionController {

    @Resource
    private AiOntologyVersionService versionService;

    @PostMapping("/create")
    @Operation(summary = "创建版本快照（冻结当前 Schema）")
    @Parameter(name = "ontologyId", description = "本体编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:version:create')")
    public CommonResult<AiOntologyVersionRespVO> createSnapshot(@RequestParam("ontologyId") Long ontologyId) {
        return success(versionService.createSnapshot(ontologyId));
    }

    @GetMapping("/list")
    @Operation(summary = "获得版本列表")
    @Parameter(name = "ontologyId", description = "本体编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:query')")
    public CommonResult<List<AiOntologyVersionRespVO>> getVersionList(@RequestParam("ontologyId") Long ontologyId) {
        return success(versionService.getVersionList(ontologyId));
    }

    @GetMapping("/get")
    @Operation(summary = "获得版本详情（含快照）")
    @Parameter(name = "id", description = "编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:query')")
    public CommonResult<AiOntologyVersionRespVO> getVersion(@RequestParam("id") Long id) {
        return success(versionService.getVersion(id));
    }

    @GetMapping("/compare")
    @Operation(summary = "版本对比")
    @Parameter(name = "versionId", description = "目标版本编号", required = true)
    @Parameter(name = "baseVersionId", description = "基线版本编号，不传则对比上一版本")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:query')")
    public CommonResult<AiOntologyVersionDiffRespVO> compare(@RequestParam("versionId") Long versionId,
                                                             @RequestParam(value = "baseVersionId", required = false) Long baseVersionId) {
        return success(versionService.compare(versionId, baseVersionId));
    }

    @PostMapping("/publish")
    @Operation(summary = "发布版本")
    @Parameter(name = "id", description = "编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:version:publish')")
    public CommonResult<Boolean> publish(@RequestParam("id") Long id) {
        versionService.publish(id);
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除版本")
    @Parameter(name = "id", description = "编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:version:delete')")
    public CommonResult<Boolean> deleteVersion(@RequestParam("id") Long id) {
        versionService.deleteVersion(id);
        return success(true);
    }

}
