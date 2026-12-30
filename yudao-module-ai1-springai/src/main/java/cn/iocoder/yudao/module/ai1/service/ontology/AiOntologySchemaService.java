package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyLinkTypeRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyObjectTypeRespVO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyEnumDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyEnumValueDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyLinkTypeDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyObjectTypeDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyPropertyDO;

import java.util.List;

/**
 * AI 本体-建模（对象类型 / 属性 / 关系类型 / 枚举）Service 接口
 *
 * @author yudao
 */
public interface AiOntologySchemaService {

    // ==================== 对象类型 ====================

    /**
     * 获得对象类型列表（含属性、实例数）
     *
     * @param ontologyId 本体编号
     * @return 对象类型列表
     */
    List<AiOntologyObjectTypeRespVO> getObjectTypeList(Long ontologyId);

    /**
     * 创建对象类型
     */
    Long createObjectType(AiOntologyObjectTypeDO createReqVO);

    /**
     * 更新对象类型
     */
    void updateObjectType(AiOntologyObjectTypeDO updateReqVO);

    /**
     * 删除对象类型（连带删除其属性、相关关系类型；有实例时拒绝）
     */
    void deleteObjectType(Long id);

    /**
     * 校验对象类型存在
     */
    AiOntologyObjectTypeDO validateObjectTypeExists(Long id);

    // ==================== 属性 ====================

    /**
     * 获得属性列表
     */
    List<AiOntologyPropertyDO> getPropertyList(Long objectTypeId);

    /**
     * 创建属性
     */
    Long createProperty(AiOntologyPropertyDO createReqVO);

    /**
     * 更新属性
     */
    void updateProperty(AiOntologyPropertyDO updateReqVO);

    /**
     * 删除属性
     */
    void deleteProperty(Long id);

    // ==================== 关系类型 ====================

    /**
     * 获得关系类型列表（含源/目标类型名称、实例关系数）
     */
    List<AiOntologyLinkTypeRespVO> getLinkTypeList(Long ontologyId);

    /**
     * 创建关系类型
     */
    Long createLinkType(AiOntologyLinkTypeDO createReqVO);

    /**
     * 更新关系类型
     */
    void updateLinkType(AiOntologyLinkTypeDO updateReqVO);

    /**
     * 删除关系类型（有实例关系时拒绝）
     */
    void deleteLinkType(Long id);

    // ==================== 枚举 ====================

    /**
     * 获得枚举列表
     */
    List<AiOntologyEnumDO> getEnumList(Long ontologyId);

    /**
     * 创建枚举
     */
    Long createEnum(AiOntologyEnumDO createReqVO);

    /**
     * 更新枚举
     */
    void updateEnum(AiOntologyEnumDO updateReqVO);

    /**
     * 删除枚举（被属性引用时拒绝）
     */
    void deleteEnum(Long id);

    /**
     * 获得枚举值列表
     */
    List<AiOntologyEnumValueDO> getEnumValueList(Long enumId);

    /**
     * 全量保存枚举值（先删后插）
     */
    void saveEnumValues(Long enumId, List<AiOntologyEnumValueDO> values);

}
