package cn.iocoder.yudao.module.ai1.controller.admin.ontology;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyCheckRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyPageReqVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyRespVO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyDO;
import cn.iocoder.yudao.module.ai1.service.ontology.AiOntologyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@Tag(name = "管理后台 - AI 本体")
@RestController
@RequestMapping("/ai1/ontology")
@Validated
public class AiOntologyController {

    @Resource
    private AiOntologyService ontologyService;

    @GetMapping("/list")
    @Operation(summary = "获得本体列表（含统计）")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:query')")
    public CommonResult<List<AiOntologyRespVO>> getOntologyList() {
        return success(ontologyService.getOntologyList());
    }

    @GetMapping("/page")
    @Operation(summary = "获得本体分页")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:query')")
    public CommonResult<PageResult<AiOntologyDO>> getOntologyPage(@Valid AiOntologyPageReqVO reqVO) {
        return success(ontologyService.getOntologyPage(reqVO));
    }

    @GetMapping("/get")
    @Operation(summary = "获得本体详情（含统计）")
    @Parameter(name = "id", description = "编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:query')")
    public CommonResult<AiOntologyRespVO> getOntology(@RequestParam("id") Long id) {
        return success(ontologyService.getOntologyInfo(id));
    }

    @PostMapping("/create")
    @Operation(summary = "创建本体")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:create')")
    public CommonResult<Long> createOntology(@RequestBody AiOntologyDO createReqVO) {
        return success(ontologyService.createOntology(createReqVO));
    }

    @PutMapping("/update")
    @Operation(summary = "更新本体")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:update')")
    public CommonResult<Boolean> updateOntology(@RequestBody AiOntologyDO updateReqVO) {
        ontologyService.updateOntology(updateReqVO);
        return success(true);
    }

    @DeleteMapping("/delete")
    @Operation(summary = "删除本体", description = "级联删除对象类型、属性、关系类型、实例与关系")
    @Parameter(name = "id", description = "编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:delete')")
    public CommonResult<Boolean> deleteOntology(@RequestParam("id") Long id) {
        ontologyService.deleteOntology(id);
        return success(true);
    }

    @GetMapping("/check")
    @Operation(summary = "校验本体模型")
    @Parameter(name = "id", description = "本体编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:query')")
    public CommonResult<AiOntologyCheckRespVO> checkOntology(@RequestParam("id") Long id) {
        return success(ontologyService.checkOntology(id));
    }

}
