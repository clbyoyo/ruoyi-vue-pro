package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyQaHistoryRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyQaReqVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyQaRespVO;

import java.util.List;

/**
 * AI 本体-智能问答 Service 接口
 *
 * @author yudao
 */
public interface AiOntologyQaService {

    /**
     * 自然语言问答：本体元素召回 → 生成受限 DSL → 校验 → 执行 → 回答 + 溯源
     */
    AiOntologyQaRespVO ask(AiOntologyQaReqVO reqVO);

    /**
     * 获得最近问答记录
     *
     * @param ontologyId 本体编号
     * @param limit      条数
     * @param onlyMine   是否只看当前用户
     */
    List<AiOntologyQaHistoryRespVO> getHistory(Long ontologyId, Integer limit, Boolean onlyMine);

}
