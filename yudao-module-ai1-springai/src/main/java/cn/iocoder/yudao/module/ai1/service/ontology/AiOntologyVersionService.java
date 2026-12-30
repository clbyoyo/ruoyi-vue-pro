package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyVersionDiffRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyVersionRespVO;

import java.util.List;

/**
 * AI 本体-版本 Service 接口
 *
 * @author yudao
 */
public interface AiOntologyVersionService {

    /**
     * 为当前 Schema 创建一次快照，版本号自增
     *
     * @param ontologyId 本体编号
     * @return 新版本
     */
    AiOntologyVersionRespVO createSnapshot(Long ontologyId);

    /**
     * 获得版本列表（不含快照正文）
     */
    List<AiOntologyVersionRespVO> getVersionList(Long ontologyId);

    /**
     * 获得版本详情（含快照）
     */
    AiOntologyVersionRespVO getVersion(Long id);

    /**
     * 版本对比
     *
     * @param versionId     目标版本编号
     * @param baseVersionId 基线版本编号，为空时取其上一版本
     * @return 差异
     */
    AiOntologyVersionDiffRespVO compare(Long versionId, Long baseVersionId);

    /**
     * 发布版本
     */
    void publish(Long id);

    /**
     * 删除版本
     */
    void deleteVersion(Long id);

}
