package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyCheckRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyPageReqVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyRespVO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyDO;

import java.util.List;

/**
 * AI 本体 Service 接口
 *
 * @author yudao
 */
public interface AiOntologyService {

    /**
     * 创建本体
     *
     * @param createReqVO 创建信息
     * @return 编号
     */
    Long createOntology(AiOntologyDO createReqVO);

    /**
     * 更新本体
     *
     * @param updateReqVO 更新信息
     */
    void updateOntology(AiOntologyDO updateReqVO);

    /**
     * 删除本体（级联删除对象类型、属性、关系类型、实例、实例关系、枚举）
     *
     * @param id 编号
     */
    void deleteOntology(Long id);

    /**
     * 获得本体
     *
     * @param id 编号
     * @return 本体
     */
    AiOntologyDO getOntology(Long id);

    /**
     * 校验本体存在，不存在则抛出异常
     *
     * @param id 编号
     * @return 本体
     */
    AiOntologyDO validateOntologyExists(Long id);

    /**
     * 获得本体分页
     *
     * @param reqVO 分页查询
     * @return 分页结果
     */
    PageResult<AiOntologyDO> getOntologyPage(AiOntologyPageReqVO reqVO);

    /**
     * 获得本体列表（含统计），用于下拉与卡片
     *
     * @return 本体列表
     */
    List<AiOntologyRespVO> getOntologyList();

    /**
     * 获得本体详情（含统计）
     *
     * @param id 编号
     * @return 本体详情
     */
    AiOntologyRespVO getOntologyInfo(Long id);

    /**
     * 校验本体模型
     *
     * @param id 本体编号
     * @return 校验结果
     */
    AiOntologyCheckRespVO checkOntology(Long id);

}
