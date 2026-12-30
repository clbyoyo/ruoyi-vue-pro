package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyGraphRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyImportReqVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyImportRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyObjectPageReqVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyObject360RespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyObjectRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyObjectSaveReqVO;

import java.util.List;

/**
 * AI 本体-数据（实例 / 实例关系 / 图谱 / 导入）Service 接口
 *
 * @author yudao
 */
public interface AiOntologyDataService {

    /**
     * 获得实例分页
     */
    PageResult<AiOntologyObjectRespVO> getObjectPage(AiOntologyObjectPageReqVO reqVO);

    /**
     * 获得实例详情（含关联关系）
     */
    AiOntologyObjectRespVO getObject(Long id);

    /**
     * 获得实例的 360 视图：属性分组 + 按关系分组的关联对象 + 填报完整度
     *
     * @param id 实例编号
     * @return 360 视图
     */
    AiOntologyObject360RespVO getObject360(Long id);

    /**
     * 获得实例精简列表（供关系选择器使用）
     *
     * @param objectTypeId 对象类型编号
     * @param keyword      名称关键字，可空
     * @return 实例列表
     */
    List<AiOntologyObjectRespVO> getObjectSimpleList(Long objectTypeId, String keyword);

    /**
     * 创建实例
     */
    Long createObject(AiOntologyObjectSaveReqVO reqVO);

    /**
     * 更新实例（含关系全量覆盖）
     */
    void updateObject(AiOntologyObjectSaveReqVO reqVO);

    /**
     * 删除实例（连带删除其关系）
     */
    void deleteObject(Long id);

    /**
     * 删除单条实例关系
     */
    void deleteLink(Long id);

    /**
     * 为已存在的实例追加关联关系
     *
     * 批量写入场景下实例之间需要相互引用，只能先写入实例、拿到编号后再补关系，
     * 因此单独暴露此方法；同一三元组已存在时会跳过。
     *
     * @param ontologyId 本体编号
     * @param objectId   实例编号
     * @param links      关系项，objectId 已是真实实例编号
     */
    void createLinks(Long ontologyId, Long objectId, List<AiOntologyObjectSaveReqVO.LinkItem> links);

    /**
     * 获得图谱数据
     *
     * @param ontologyId    本体编号
     * @param objectTypeIds 对象类型筛选，可空表示全部
     * @param limit         节点上限
     * @return 图谱
     */
    AiOntologyGraphRespVO getGraph(Long ontologyId, List<Long> objectTypeIds, Integer limit);

    /**
     * CSV 导入实例
     */
    AiOntologyImportRespVO importObjects(AiOntologyImportReqVO reqVO);

}
