package cn.iocoder.yudao.module.ai1.controller.admin.ontology;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyQaHistoryRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyQaReqVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyQaRespVO;
import cn.iocoder.yudao.module.ai1.service.ontology.AiOntologyQaService;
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

@Tag(name = "管理后台 - AI 本体智能问答")
@RestController
@RequestMapping("/ai1/ontology/qa")
@Validated
public class AiOntologyQaController {

    @Resource
    private AiOntologyQaService qaService;

    @PostMapping("/ask")
    @Operation(summary = "自然语言问答（本体查询 + 溯源）")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:qa:ask')")
    public CommonResult<AiOntologyQaRespVO> ask(@RequestBody @Valid AiOntologyQaReqVO reqVO) {
        return success(qaService.ask(reqVO));
    }

    @GetMapping("/history")
    @Operation(summary = "获得最近问答记录")
    @Parameter(name = "ontologyId", description = "本体编号", required = true)
    @Parameter(name = "limit", description = "条数，默认 10")
    @Parameter(name = "onlyMine", description = "是否只看自己的提问")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:query')")
    public CommonResult<List<AiOntologyQaHistoryRespVO>> getHistory(
            @RequestParam("ontologyId") Long ontologyId,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "onlyMine", required = false) Boolean onlyMine) {
        return success(qaService.getHistory(ontologyId, limit, onlyMine));
    }

}
