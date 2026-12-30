package cn.iocoder.yudao.module.ai1.service.ontology;

import java.util.List;
import java.util.Map;

/**
 * 招采监督场景 - 数据构建 Service
 *
 * <p>把原本只能靠 Python 脚本 + SQL 灌入的「模式层 / 实例层 / 规则层 / 能力问题层」
 * 开放为系统内的可视化构建入口，并支持线索清理。</p>
 *
 * @author yudao
 */
public interface AiOntologySceneDataService {

    /** 数据构建状态：各层计数、构建日志、种子脚本元信息 */
    Map<String, Object> status(Long ontologyId);

    /** 一键重建种子数据（幂等：先按 ontology_id 清理，再全量插入），返回构建前后计数 */
    Map<String, Object> build(Long ontologyId);

    /** 清空线索及其图谱节点/关系（不触碰模式层与仿真实例） */
    Map<String, Object> clearClues(Long ontologyId);

    /** 构建日志 */
    List<Map<String, Object>> buildLogs(Long ontologyId, Integer limit);
}
