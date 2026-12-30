package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyLinkTypeRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyObjectTypeRespVO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.*;
import cn.iocoder.yudao.module.ai1.dal.mysql.ontology.*;
import cn.iocoder.yudao.module.ai1.enums.ontology.AiOntologyCardinalityEnum;
import cn.iocoder.yudao.module.ai1.enums.ontology.AiOntologyDataTypeEnum;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.ai1.enums.ErrorCodeConstants.*;

/**
 * AI 本体-建模 Service 实现类
 *
 * @author yudao
 */
@Service
@Validated
@Slf4j
public class AiOntologySchemaServiceImpl implements AiOntologySchemaService {

    @Resource
    private AiOntologyService ontologyService;
    @Resource
    private AiOntologyObjectTypeMapper objectTypeMapper;
    @Resource
    private AiOntologyPropertyMapper propertyMapper;
    @Resource
    private AiOntologyLinkTypeMapper linkTypeMapper;
    @Resource
    private AiOntologyObjectMapper objectMapper;
    @Resource
    private AiOntologyLinkMapper linkMapper;
    @Resource
    private AiOntologyEnumMapper enumMapper;
    @Resource
    private AiOntologyEnumValueMapper enumValueMapper;

    // ==================== 对象类型 ====================

    @Override
    public List<AiOntologyObjectTypeRespVO> getObjectTypeList(Long ontologyId) {
        ontologyService.validateOntologyExists(ontologyId);
        List<AiOntologyObjectTypeDO> types = objectTypeMapper.selectListByOntologyId(ontologyId);
        if (CollUtil.isEmpty(types)) {
            return Collections.emptyList();
        }
        List<Long> typeIds = types.stream().map(AiOntologyObjectTypeDO::getId).collect(Collectors.toList());
        Map<Long, List<AiOntologyPropertyDO>> propsByType = propertyMapper.selectListByObjectTypeIds(typeIds).stream()
                .collect(Collectors.groupingBy(AiOntologyPropertyDO::getObjectTypeId));
        return types.stream().map(type -> {
            AiOntologyObjectTypeRespVO respVO = BeanUtils.toBean(type, AiOntologyObjectTypeRespVO.class);
            respVO.setProperties(propsByType.getOrDefault(type.getId(), Collections.emptyList()));
            respVO.setObjectCount(objectMapper.selectCountByObjectTypeId(type.getId()));
            return respVO;
        }).collect(Collectors.toList());
    }

    @Override
    public Long createObjectType(AiOntologyObjectTypeDO createReqVO) {
        ontologyService.validateOntologyExists(createReqVO.getOntologyId());
        if (objectTypeMapper.selectByCode(createReqVO.getOntologyId(), createReqVO.getCode()) != null) {
            throw exception(ONTOLOGY_OBJECT_TYPE_CODE_DUPLICATE, createReqVO.getCode());
        }
        createReqVO.setId(null);
        if (createReqVO.getStatus() == null) {
            createReqVO.setStatus(0);
        }
        if (createReqVO.getSort() == null) {
            createReqVO.setSort(0);
        }
        objectTypeMapper.insert(createReqVO);
        return createReqVO.getId();
    }

    @Override
    public void updateObjectType(AiOntologyObjectTypeDO updateReqVO) {
        AiOntologyObjectTypeDO old = validateObjectTypeExists(updateReqVO.getId());
        AiOntologyObjectTypeDO byCode = objectTypeMapper.selectByCode(old.getOntologyId(), updateReqVO.getCode());
        if (byCode != null && !byCode.getId().equals(updateReqVO.getId())) {
            throw exception(ONTOLOGY_OBJECT_TYPE_CODE_DUPLICATE, updateReqVO.getCode());
        }
        updateReqVO.setOntologyId(old.getOntologyId());
        objectTypeMapper.updateById(updateReqVO);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteObjectType(Long id) {
        AiOntologyObjectTypeDO type = validateObjectTypeExists(id);
        Long count = objectMapper.selectCountByObjectTypeId(id);
        if (count != null && count > 0) {
            throw exception(ONTOLOGY_OBJECT_TYPE_HAS_OBJECT, type.getName(), count);
        }
        // 删除关联的关系类型（含指向它的）
        List<AiOntologyLinkTypeDO> linkTypes = linkTypeMapper.selectListByObjectTypeId(id);
        for (AiOntologyLinkTypeDO linkType : linkTypes) {
            linkMapper.delete(AiOntologyLinkDO::getLinkTypeId, linkType.getId());
            linkTypeMapper.deleteById(linkType.getId());
        }
        propertyMapper.deleteByObjectTypeId(id);
        objectTypeMapper.deleteById(id);
    }

    @Override
    public AiOntologyObjectTypeDO validateObjectTypeExists(Long id) {
        AiOntologyObjectTypeDO type = id == null ? null : objectTypeMapper.selectById(id);
        if (type == null) {
            throw exception(ONTOLOGY_OBJECT_TYPE_NOT_EXISTS);
        }
        return type;
    }

    // ==================== 属性 ====================

    @Override
    public List<AiOntologyPropertyDO> getPropertyList(Long objectTypeId) {
        return propertyMapper.selectListByObjectTypeId(objectTypeId);
    }

    @Override
    public Long createProperty(AiOntologyPropertyDO createReqVO) {
        AiOntologyObjectTypeDO type = validateObjectTypeExists(createReqVO.getObjectTypeId());
        validateProperty(createReqVO, type);
        createReqVO.setId(null);
        createReqVO.setOntologyId(type.getOntologyId());
        if (createReqVO.getStatus() == null) {
            createReqVO.setStatus(0);
        }
        if (createReqVO.getSort() == null) {
            createReqVO.setSort(propertyMapper.selectListByObjectTypeId(type.getId()).size());
        }
        propertyMapper.insert(createReqVO);
        return createReqVO.getId();
    }

    @Override
    public void updateProperty(AiOntologyPropertyDO updateReqVO) {
        AiOntologyPropertyDO old = updateReqVO.getId() == null ? null : propertyMapper.selectById(updateReqVO.getId());
        if (old == null) {
            throw exception(ONTOLOGY_PROPERTY_NOT_EXISTS);
        }
        AiOntologyObjectTypeDO type = validateObjectTypeExists(old.getObjectTypeId());
        updateReqVO.setObjectTypeId(old.getObjectTypeId());
        validateProperty(updateReqVO, type);
        updateReqVO.setOntologyId(type.getOntologyId());
        propertyMapper.updateById(updateReqVO);
    }

    private void validateProperty(AiOntologyPropertyDO property, AiOntologyObjectTypeDO type) {
        if (!AiOntologyDataTypeEnum.isValid(property.getDataType())) {
            throw exception(ONTOLOGY_DATA_TYPE_INVALID, property.getDataType());
        }
        AiOntologyPropertyDO byCode = propertyMapper.selectByCode(type.getId(), property.getCode());
        if (byCode != null && !byCode.getId().equals(property.getId())) {
            throw exception(ONTOLOGY_PROPERTY_CODE_DUPLICATE, property.getCode());
        }
        if (AiOntologyDataTypeEnum.ENUM.getType().equals(property.getDataType())) {
            if (property.getEnumId() == null || enumMapper.selectById(property.getEnumId()) == null) {
                throw exception(ONTOLOGY_ENUM_NOT_EXISTS);
            }
        } else {
            property.setEnumId(null);
        }
        if (AiOntologyDataTypeEnum.REF.getType().equals(property.getDataType())) {
            if (property.getRefObjectTypeId() == null) {
                throw exception(ONTOLOGY_OBJECT_TYPE_NOT_EXISTS);
            }
            validateObjectTypeExists(property.getRefObjectTypeId());
        } else {
            property.setRefObjectTypeId(null);
        }
    }

    @Override
    public void deleteProperty(Long id) {
        AiOntologyPropertyDO property = id == null ? null : propertyMapper.selectById(id);
        if (property == null) {
            throw exception(ONTOLOGY_PROPERTY_NOT_EXISTS);
        }
        propertyMapper.deleteById(id);
    }

    // ==================== 关系类型 ====================

    @Override
    public List<AiOntologyLinkTypeRespVO> getLinkTypeList(Long ontologyId) {
        ontologyService.validateOntologyExists(ontologyId);
        List<AiOntologyLinkTypeDO> linkTypes = linkTypeMapper.selectListByOntologyId(ontologyId);
        if (CollUtil.isEmpty(linkTypes)) {
            return Collections.emptyList();
        }
        Map<Long, String> typeNameMap = objectTypeMapper.selectListByOntologyId(ontologyId).stream()
                .collect(Collectors.toMap(AiOntologyObjectTypeDO::getId, AiOntologyObjectTypeDO::getName, (a, b) -> a));
        return linkTypes.stream().map(linkType -> {
            AiOntologyLinkTypeRespVO respVO = BeanUtils.toBean(linkType, AiOntologyLinkTypeRespVO.class);
            respVO.setSourceTypeName(typeNameMap.get(linkType.getSourceObjectTypeId()));
            respVO.setTargetTypeName(typeNameMap.get(linkType.getTargetObjectTypeId()));
            respVO.setLinkCount(linkMapper.selectCount(AiOntologyLinkDO::getLinkTypeId, linkType.getId()));
            return respVO;
        }).collect(Collectors.toList());
    }

    @Override
    public Long createLinkType(AiOntologyLinkTypeDO createReqVO) {
        ontologyService.validateOntologyExists(createReqVO.getOntologyId());
        validateLinkType(createReqVO);
        createReqVO.setId(null);
        if (createReqVO.getStatus() == null) {
            createReqVO.setStatus(0);
        }
        if (createReqVO.getSort() == null) {
            createReqVO.setSort(0);
        }
        linkTypeMapper.insert(createReqVO);
        return createReqVO.getId();
    }

    @Override
    public void updateLinkType(AiOntologyLinkTypeDO updateReqVO) {
        AiOntologyLinkTypeDO old = updateReqVO.getId() == null ? null : linkTypeMapper.selectById(updateReqVO.getId());
        if (old == null) {
            throw exception(ONTOLOGY_LINK_TYPE_NOT_EXISTS);
        }
        updateReqVO.setOntologyId(old.getOntologyId());
        validateLinkType(updateReqVO);
        linkTypeMapper.updateById(updateReqVO);
    }

    private void validateLinkType(AiOntologyLinkTypeDO linkType) {
        if (StrUtil.isBlank(linkType.getName()) || StrUtil.isBlank(linkType.getCode())) {
            throw exception(ONTOLOGY_LINK_TYPE_NOT_EXISTS);
        }
        if (!AiOntologyCardinalityEnum.isValid(linkType.getCardinality())) {
            throw exception(ONTOLOGY_CARDINALITY_INVALID, linkType.getCardinality());
        }
        if (Objects.equals(linkType.getSourceObjectTypeId(), linkType.getTargetObjectTypeId())) {
            throw exception(ONTOLOGY_LINK_TYPE_SELF);
        }
        AiOntologyObjectTypeDO source = validateObjectTypeExists(linkType.getSourceObjectTypeId());
        AiOntologyObjectTypeDO target = validateObjectTypeExists(linkType.getTargetObjectTypeId());
        if (!Objects.equals(source.getOntologyId(), linkType.getOntologyId())
                || !Objects.equals(target.getOntologyId(), linkType.getOntologyId())) {
            throw exception(ONTOLOGY_OBJECT_TYPE_NOT_EXISTS);
        }
        AiOntologyLinkTypeDO byCode = linkTypeMapper.selectOne(
                new cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX<AiOntologyLinkTypeDO>()
                        .eq(AiOntologyLinkTypeDO::getOntologyId, linkType.getOntologyId())
                        .eq(AiOntologyLinkTypeDO::getCode, linkType.getCode()));
        if (byCode != null && !byCode.getId().equals(linkType.getId())) {
            throw exception(ONTOLOGY_LINK_TYPE_CODE_DUPLICATE, linkType.getCode());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteLinkType(Long id) {
        AiOntologyLinkTypeDO linkType = id == null ? null : linkTypeMapper.selectById(id);
        if (linkType == null) {
            throw exception(ONTOLOGY_LINK_TYPE_NOT_EXISTS);
        }
        Long count = linkMapper.selectCount(AiOntologyLinkDO::getLinkTypeId, id);
        if (count != null && count > 0) {
            throw exception(ONTOLOGY_LINK_TYPE_HAS_LINK, linkType.getName(), count);
        }
        linkTypeMapper.deleteById(id);
    }

    // ==================== 枚举 ====================

    @Override
    public List<AiOntologyEnumDO> getEnumList(Long ontologyId) {
        return enumMapper.selectListByOntologyId(ontologyId);
    }

    @Override
    public Long createEnum(AiOntologyEnumDO createReqVO) {
        ontologyService.validateOntologyExists(createReqVO.getOntologyId());
        createReqVO.setId(null);
        enumMapper.insert(createReqVO);
        return createReqVO.getId();
    }

    @Override
    public void updateEnum(AiOntologyEnumDO updateReqVO) {
        if (updateReqVO.getId() == null || enumMapper.selectById(updateReqVO.getId()) == null) {
            throw exception(ONTOLOGY_ENUM_NOT_EXISTS);
        }
        enumMapper.updateById(updateReqVO);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteEnum(Long id) {
        AiOntologyEnumDO enumDO = id == null ? null : enumMapper.selectById(id);
        if (enumDO == null) {
            throw exception(ONTOLOGY_ENUM_NOT_EXISTS);
        }
        Long used = propertyMapper.selectCount(AiOntologyPropertyDO::getEnumId, id);
        if (used != null && used > 0) {
            throw exception(ONTOLOGY_ENUM_IN_USE, enumDO.getName());
        }
        enumValueMapper.deleteByEnumId(id);
        enumMapper.deleteById(id);
    }

    @Override
    public List<AiOntologyEnumValueDO> getEnumValueList(Long enumId) {
        return enumValueMapper.selectListByEnumId(enumId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveEnumValues(Long enumId, List<AiOntologyEnumValueDO> values) {
        AiOntologyEnumDO enumDO = enumId == null ? null : enumMapper.selectById(enumId);
        if (enumDO == null) {
            throw exception(ONTOLOGY_ENUM_NOT_EXISTS);
        }
        enumValueMapper.deleteByEnumId(enumId);
        if (CollUtil.isEmpty(values)) {
            return;
        }
        int index = 0;
        for (AiOntologyEnumValueDO value : values) {
            value.setId(null);
            value.setEnumId(enumId);
            value.setOntologyId(enumDO.getOntologyId());
            value.setSort(index++);
            enumValueMapper.insert(value);
        }
    }

}
