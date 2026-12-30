package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyBatchSaveReqVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyGenerateReqVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyGenerateRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyImportRespVO;

/**
 * AI 本体-实例生成 Service 接口
 *
 * 目标是把"建实例"这件事的门槛降下来：用户不必自己想数据长什么样，
 * 由模型按属性定义造一批贴近真实业务的草案，用户改一改就能写入。
 *
 * @author yudao
 */
public interface AiOntologyGenerateService {

    /**
     * 生成实例草案（不落库）
     */
    AiOntologyGenerateRespVO generate(AiOntologyGenerateReqVO reqVO);

    /**
     * 批量写入已确认的实例草案，逐条容错
     */
    AiOntologyImportRespVO saveBatch(AiOntologyBatchSaveReqVO reqVO);

}
