package cn.iocoder.yudao.module.ai1.controller.admin.ima;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.ai1.controller.admin.ima.vo.*;
import cn.iocoder.yudao.module.ai1.service.ima.AiImaService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId;

/**
 * 管理后台 - AI IMA 知识库授权对接
 */
@Tag(name = "管理后台 - AI IMA 知识库")
@RestController
@RequestMapping("/ai1/ima")
@Validated
public class AiImaController {

    @Resource
    private AiImaService imaService;

    @GetMapping("/config")
    @Operation(summary = "获取 IMA 授权配置", description = "返回是否已授权、Client ID 与脱敏后的 API Key")
    public CommonResult<AiImaConfigRespVO> getConfig() {
        return success(imaService.getConfig(getLoginUserId()));
    }

    @PostMapping("/config")
    @Operation(summary = "保存 IMA 授权配置", description = "保存前实时校验 Client ID 与 API Key 是否可用")
    public CommonResult<AiImaConfigRespVO> saveConfig(@RequestBody @Valid AiImaConfigSaveReqVO reqVO) {
        return success(imaService.saveConfig(reqVO, getLoginUserId()));
    }

    @DeleteMapping("/config")
    @Operation(summary = "解除 IMA 授权")
    public CommonResult<Boolean> removeConfig() {
        imaService.removeConfig(getLoginUserId());
        return success(true);
    }

    @PostMapping("/test")
    @Operation(summary = "测试 IMA 授权", description = "不传凭证时使用已保存的授权信息")
    public CommonResult<AiImaTestRespVO> testConfig(@RequestBody(required = false) AiImaConfigSaveReqVO reqVO) {
        return success(imaService.testConfig(reqVO != null ? reqVO.getClientId() : null,
                reqVO != null ? reqVO.getApiKey() : null, getLoginUserId()));
    }

    @GetMapping("/knowledge-bases")
    @Operation(summary = "获取当前账号可见的 IMA 知识库列表")
    @Parameter(name = "query", description = "知识库名称关键词", example = "法规")
    public CommonResult<List<AiImaKnowledgeRespVO>> listKnowledgeBases(
            @RequestParam(value = "query", required = false) String query) {
        return success(imaService.listKnowledgeBases(getLoginUserId(), query));
    }

    @PostMapping("/import")
    @Operation(summary = "引入 IMA 知识库为可引用的知识库配置")
    public CommonResult<AiImaImportRespVO> importKnowledgeBases(@RequestBody @Valid AiImaImportReqVO reqVO) {
        return success(imaService.importKnowledgeBases(reqVO.getIds(), getLoginUserId()));
    }

}
