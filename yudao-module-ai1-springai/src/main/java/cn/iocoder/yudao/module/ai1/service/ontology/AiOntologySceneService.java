package cn.iocoder.yudao.module.ai1.service.ontology;

import java.util.List;
import java.util.Map;

/**
 * 招投标采购监督场景应用 Service
 *
 * 把方案中的「语义检索 / 线索发现 / 知识图谱 / 智能问答」落到既有邻接表本体框架：
 * OWL 类 -> 对象类型，对象属性 -> 关系类型，SWRL 规则 -> 配置化算子，SPARQL CQ -> 确定性查询。
 *
 * @author yudao
 */
public interface AiOntologySceneService {

    /** 监督驾驶舱：规模、线索、分布、风险排行 */
    Map<String, Object> overview(Long ontologyId);

    /** 规则库清单（含命中数、法规依据） */
    List<Map<String, Object>> ruleList(Long ontologyId);

    /** 执行监督规则；ruleCode 为空表示全量执行（手工触发） */
    default Map<String, Object> runRules(Long ontologyId, String ruleCode) {
        return runRules(ontologyId, ruleCode, "MANUAL");
    }

    /** 执行监督规则并记录运行批次；triggerType = MANUAL / SINGLE / SCHEDULE / ASYNC */
    Map<String, Object> runRules(Long ontologyId, String ruleCode, String triggerType);

    /** 异步执行监督规则（后台线程池执行，结果见运行记录） */
    Map<String, Object> runRulesAsync(Long ontologyId, String ruleCode);

    /** 定时调度执行监督规则（内部调用，不校验登录账号） */
    Map<String, Object> runScheduledRules(Long ontologyId, String ruleCode);

    /** 风险线索分页（按账号数据权限过滤；支持分级 / 关键字 / 仅本人 / 超期筛选） */
    Map<String, Object> cluePage(Long ontologyId, Integer pageNo, Integer pageSize,
                                 String riskLevel, String projectNo, String checkStatus, String ruleCode,
                                 String severity, String keyword, Boolean mineOnly, Boolean overdue);

    /** 线索详情（含证据链） */
    Map<String, Object> clueGet(Long id);

    /** 线索核查状态流转（兼容旧版三态接口） */
    Boolean clueCheck(Long id, String checkStatus, String checkRemark);

    /** 线索闭环动作：DISTRIBUTE 分办 / START 开始核查 / VERIFY 核查结论 / DISPOSE 处置 / CLOSE 销号 / ARCHIVE 归档 */
    Map<String, Object> clueAct(Map<String, Object> req);

    /** 能力问题清单 */
    List<Map<String, Object>> cqList(Long ontologyId);

    /** 能力问题确定性回答 */
    Map<String, Object> cqAsk(Long ontologyId, String cqCode, String keyword);

    /** 项目全链路追溯（14 环节 + 主体 + 文书） */
    Map<String, Object> projectChain(Long ontologyId, Long projectId);

    /** 项目风险排行 */
    List<Map<String, Object>> projectRanking(Long ontologyId);

    /** 项目下拉选项 */
    List<Map<String, Object>> projectOptions(Long ontologyId);

    // ==================== 可视化规则编辑器 ====================

    /** 规则编辑器元数据：算子 schema、对象类型、属性、关系类型、分类、风险等级 */
    Map<String, Object> ruleMeta(Long ontologyId);

    /** 新增 / 编辑规则（含表达式校验） */
    Map<String, Object> ruleSave(Map<String, Object> req);

    /** 删除规则（连带删除该规则生成的线索） */
    Boolean ruleDelete(Long id);

    /** 批量删除规则（连带删除对应线索），返回成功数量与失败明细 */
    Map<String, Object> ruleDeleteBatch(List<Long> ids);

    /** 规则启停 */
    Boolean ruleToggle(Long id, Boolean enabled);

    /** 表达式试跑（不落库） */
    Map<String, Object> rulePreview(Long ontologyId, String expression);

    // ==================== 规则运营：版本 / 运行记录 / 健康度 ====================

    /** 规则集版本快照列表 */
    List<Map<String, Object>> ruleVersions(Long ontologyId);

    /** 发布规则集版本（保存当前规则快照） */
    Map<String, Object> rulePublishVersion(Map<String, Object> req);

    /** 回滚到指定版本（用快照覆盖当前规则集） */
    Map<String, Object> ruleRollbackVersion(Long versionId);

    /** 规则运行记录 */
    List<Map<String, Object>> ruleRunRecords(Long ontologyId, String ruleCode, Integer limit);

    /** 规则健康度（命中 / 属实 / 排除 / 属实率 / 误报率） */
    List<Map<String, Object>> ruleHealth(Long ontologyId);
}
