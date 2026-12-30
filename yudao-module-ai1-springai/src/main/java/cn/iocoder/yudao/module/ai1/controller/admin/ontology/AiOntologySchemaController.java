package cn.iocoder.yudao.module.ai1.controller.admin.ontology;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyLinkTypeRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyObjectTypeRespVO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyEnumDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyEnumValueDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyLinkTypeDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyObjectTypeDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyPropertyDO;
import cn.iocoder.yudao.module.ai1.service.ontology.AiOntologySchemaService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@Tag(name = "管理后台 - AI 本体建模")
@RestController
@RequestMapping("/ai1/ontology/schema")
@Validated
public class AiOntologySchemaController {

    @Resource
    private AiOntologySchemaService schemaService;

    // ==================== 对象类型 ====================

    @GetMapping("/object-type/list")
    @Operation(summary = "获得对象类型列表（含属性与实例数）")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:query')")
    public CommonResult<List<AiOntologyObjectTypeRespVO>> getObjectTypeList(@RequestParam("ontologyId") Long ontologyId) {
        return success(schemaService.getObjectTypeList(ontologyId));
    }

    @PostMapping("/object-type/create")
    @Operation(summary = "创建对象类型")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:update')")
    public CommonResult<Long> createObjectType(@RequestBody AiOntologyObjectTypeDO createReqVO) {
        return success(schemaService.createObjectType(createReqVO));
    }

    @PutMapping("/object-type/update")
    @Operation(summary = "更新对象类型")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:update')")
    public CommonResult<Boolean> updateObjectType(@RequestBody AiOntologyObjectTypeDO updateReqVO) {
        schemaService.updateObjectType(updateReqVO);
        return success(true);
    }

    @DeleteMapping("/object-type/delete")
    @Operation(summary = "删除对象类型")
    @Parameter(name = "id", description = "编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:update')")
    public CommonResult<Boolean> deleteObjectType(@RequestParam("id") Long id) {
        schemaService.deleteObjectType(id);
        return success(true);
    }

    // ==================== 属性 ====================

    @GetMapping("/property/list")
    @Operation(summary = "获得属性列表")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:query')")
    public CommonResult<List<AiOntologyPropertyDO>> getPropertyList(@RequestParam("objectTypeId") Long objectTypeId) {
        return success(schemaService.getPropertyList(objectTypeId));
    }

    @PostMapping("/property/create")
    @Operation(summary = "创建属性")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:update')")
    public CommonResult<Long> createProperty(@RequestBody AiOntologyPropertyDO createReqVO) {
        return success(schemaService.createProperty(createReqVO));
    }

    @PutMapping("/property/update")
    @Operation(summary = "更新属性")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:update')")
    public CommonResult<Boolean> updateProperty(@RequestBody AiOntologyPropertyDO updateReqVO) {
        schemaService.updateProperty(updateReqVO);
        return success(true);
    }

    @DeleteMapping("/property/delete")
    @Operation(summary = "删除属性")
    @Parameter(name = "id", description = "编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:update')")
    public CommonResult<Boolean> deleteProperty(@RequestParam("id") Long id) {
        schemaService.deleteProperty(id);
        return success(true);
    }

    // ==================== 关系类型 ====================

    @GetMapping("/link-type/list")
    @Operation(summary = "获得关系类型列表")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:query')")
    public CommonResult<List<AiOntologyLinkTypeRespVO>> getLinkTypeList(@RequestParam("ontologyId") Long ontologyId) {
        return success(schemaService.getLinkTypeList(ontologyId));
    }

    @PostMapping("/link-type/create")
    @Operation(summary = "创建关系类型")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:update')")
    public CommonResult<Long> createLinkType(@RequestBody AiOntologyLinkTypeDO createReqVO) {
        return success(schemaService.createLinkType(createReqVO));
    }

    @PutMapping("/link-type/update")
    @Operation(summary = "更新关系类型")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:update')")
    public CommonResult<Boolean> updateLinkType(@RequestBody AiOntologyLinkTypeDO updateReqVO) {
        schemaService.updateLinkType(updateReqVO);
        return success(true);
    }

    @DeleteMapping("/link-type/delete")
    @Operation(summary = "删除关系类型")
    @Parameter(name = "id", description = "编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:update')")
    public CommonResult<Boolean> deleteLinkType(@RequestParam("id") Long id) {
        schemaService.deleteLinkType(id);
        return success(true);
    }

    // ==================== 枚举 ====================

    @GetMapping("/enum/list")
    @Operation(summary = "获得枚举列表")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:query')")
    public CommonResult<List<AiOntologyEnumDO>> getEnumList(@RequestParam("ontologyId") Long ontologyId) {
        return success(schemaService.getEnumList(ontologyId));
    }

    @PostMapping("/enum/create")
    @Operation(summary = "创建枚举")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:update')")
    public CommonResult<Long> createEnum(@RequestBody AiOntologyEnumDO createReqVO) {
        return success(schemaService.createEnum(createReqVO));
    }

    @PutMapping("/enum/update")
    @Operation(summary = "更新枚举")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:update')")
    public CommonResult<Boolean> updateEnum(@RequestBody AiOntologyEnumDO updateReqVO) {
        schemaService.updateEnum(updateReqVO);
        return success(true);
    }

    @DeleteMapping("/enum/delete")
    @Operation(summary = "删除枚举")
    @Parameter(name = "id", description = "编号", required = true, example = "1")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:update')")
    public CommonResult<Boolean> deleteEnum(@RequestParam("id") Long id) {
        schemaService.deleteEnum(id);
        return success(true);
    }

    @GetMapping("/enum/value/list")
    @Operation(summary = "获得枚举值列表")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:query')")
    public CommonResult<List<AiOntologyEnumValueDO>> getEnumValueList(@RequestParam("enumId") Long enumId) {
        return success(schemaService.getEnumValueList(enumId));
    }

    @PutMapping("/enum/value/save")
    @Operation(summary = "全量保存枚举值")
    @PreAuthorize("@ss.hasPermission('ai1:ontology:update')")
    public CommonResult<Boolean> saveEnumValues(@RequestBody EnumValueSaveReqVO reqVO) {
        schemaService.saveEnumValues(reqVO.getEnumId(), reqVO.getValues());
        return success(true);
    }

    @Data
    public static class EnumValueSaveReqVO {

        private Long enumId;

        private List<AiOntologyEnumValueDO> values;

    }

}
