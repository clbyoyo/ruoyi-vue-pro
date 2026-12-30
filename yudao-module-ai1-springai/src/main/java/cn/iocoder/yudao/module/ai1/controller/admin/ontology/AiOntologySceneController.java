package cn.iocoder.yudao.module.ai1.controller.admin.ontology;

import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.ai1.service.ontology.AiOntologySceneAppService;
import cn.iocoder.yudao.module.ai1.service.ontology.AiOntologySceneDataService;
import cn.iocoder.yudao.module.ai1.service.ontology.AiOntologySceneMappingService;
import cn.iocoder.yudao.module.ai1.service.ontology.AiOntologyScenePermissionService;
import cn.iocoder.yudao.module.ai1.service.ontology.AiOntologyScenePermissionService.SceneAccess;
import cn.iocoder.yudao.module.ai1.service.ontology.AiOntologyScenePermissionService.SceneAccessDeniedException;
import cn.iocoder.yudao.module.ai1.service.ontology.AiOntologySceneRuleAiService;
import cn.iocoder.yudao.module.ai1.service.ontology.AiOntologySceneService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId;

/**
 * 招投标采购监督场景应用接口（含线索闭环、规则运营、数据接入、账号数据权限）
 *
 * @author yudao
 */
@Tag(name = "管理后台 - 招采监督场景应用")
@RestController
@RequestMapping("/ai1/ontology/scene")
@Validated
public class AiOntologySceneController {

    @Resource
    private AiOntologySceneService sceneService;

    @Resource
    private AiOntologySceneDataService sceneDataService;

    @Resource
    private AiOntologySceneAppService sceneAppService;

    @Resource
    private AiOntologySceneRuleAiService sceneRuleAiService;

    @Resource
    private AiOntologySceneMappingService mappingService;

    @Resource
    private AiOntologyScenePermissionService scenePermissionService;

    // ==================== 异常映射：权限拒绝 403 / 参数校验 400 ====================

    @ExceptionHandler(SceneAccessDeniedException.class)
    public CommonResult<?> handleAccessDenied(SceneAccessDeniedException ex) {
        return CommonResult.error(403, ex.getMessage() == null ? "无权访问该场景数据" : ex.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public CommonResult<?> handleIllegalArgument(IllegalArgumentException ex) {
        return CommonResult.error(400, ex.getMessage() == null ? "请求参数不正确" : ex.getMessage());
    }

    @ExceptionHandler(IllegalStateException.class)
    public CommonResult<?> handleIllegalState(IllegalStateException ex) {
        return CommonResult.error(500, ex.getMessage() == null ? "操作失败" : ex.getMessage());
    }

    // ==================== 驾驶舱与规则 ====================

    @GetMapping("/overview")
    @Operation(summary = "监督驾驶舱统计（按账号数据范围过滤）")
    public CommonResult<Map<String, Object>> overview(@RequestParam("ontologyId") Long ontologyId) {
        return success(sceneService.overview(ontologyId));
    }

    @GetMapping("/permission/me")
    @Operation(summary = "当前账号在场景下的数据权限上下文")
    public CommonResult<Map<String, Object>> permissionMe(@RequestParam("ontologyId") Long ontologyId) {
        SceneAccess a = scenePermissionService.requireAccess(ontologyId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("userId", a.userId);
        m.put("username", a.username);
        m.put("nickname", a.nickname);
        m.put("deptId", a.deptId);
        m.put("deptName", a.deptName);
        m.put("superAdmin", a.superAdmin);
        m.put("dataScope", a.dataScope);
        m.put("scopeLabel", scenePermissionService.scopeLabel(a));
        m.put("sceneAppId", a.sceneAppId);
        m.put("sceneCode", a.sceneCode);
        m.put("sceneName", a.sceneName);
        return success(m);
    }

    @GetMapping("/permission/users")
    @Operation(summary = "可分办的账号列表（用于线索分办）")
    public CommonResult<List<Map<String, Object>>> permissionUsers(@RequestParam("ontologyId") Long ontologyId) {
        SceneAccess a = scenePermissionService.requireAccess(ontologyId);
        return success(scenePermissionService.assignableUsers(a));
    }

    @GetMapping("/rule/list")
    @Operation(summary = "获得监督规则清单")
    public CommonResult<List<Map<String, Object>>> ruleList(@RequestParam("ontologyId") Long ontologyId) {
        return success(sceneService.ruleList(ontologyId));
    }

    @PostMapping("/rule/run")
    @Operation(summary = "执行监督规则并生成线索")
    public CommonResult<Map<String, Object>> runRules(@RequestParam("ontologyId") Long ontologyId,
                                                      @RequestParam(value = "ruleCode", required = false) String ruleCode,
                                                      @RequestParam(value = "triggerType", required = false) String triggerType) {
        return success(sceneService.runRules(ontologyId, ruleCode, triggerType == null ? "MANUAL" : triggerType));
    }

    @PostMapping("/rule/run-async")
    @Operation(summary = "异步执行监督规则（结果见运行记录）")
    public CommonResult<Map<String, Object>> runRulesAsync(@RequestParam("ontologyId") Long ontologyId,
                                                           @RequestParam(value = "ruleCode", required = false) String ruleCode) {
        return success(sceneService.runRulesAsync(ontologyId, ruleCode));
    }

    @GetMapping("/rule/version/list")
    @Operation(summary = "规则集版本快照列表")
    public CommonResult<List<Map<String, Object>>> ruleVersions(@RequestParam("ontologyId") Long ontologyId) {
        return success(sceneService.ruleVersions(ontologyId));
    }

    @PostMapping("/rule/version/publish")
    @Operation(summary = "发布规则集版本（保存当前规则快照）")
    public CommonResult<Map<String, Object>> rulePublish(@RequestBody Map<String, Object> req) {
        return success(sceneService.rulePublishVersion(req));
    }

    @PostMapping("/rule/version/rollback")
    @Operation(summary = "回滚到指定规则版本")
    public CommonResult<Map<String, Object>> ruleRollback(@RequestParam("versionId") Long versionId) {
        return success(sceneService.ruleRollbackVersion(versionId));
    }

    @GetMapping("/rule/run/records")
    @Operation(summary = "规则运行记录")
    public CommonResult<List<Map<String, Object>>> ruleRunRecords(
            @RequestParam("ontologyId") Long ontologyId,
            @RequestParam(value = "ruleCode", required = false) String ruleCode,
            @RequestParam(value = "limit", defaultValue = "20") Integer limit) {
        return success(sceneService.ruleRunRecords(ontologyId, ruleCode, limit));
    }

    @GetMapping("/rule/health")
    @Operation(summary = "规则健康度（命中 / 属实 / 排除 / 属实率 / 误报率）")
    public CommonResult<List<Map<String, Object>>> ruleHealth(@RequestParam("ontologyId") Long ontologyId) {
        return success(sceneService.ruleHealth(ontologyId));
    }

    // ==================== 线索闭环 ====================

    @GetMapping("/clue/page")
    @Operation(summary = "获得风险线索分页（账号数据范围过滤）")
    public CommonResult<Map<String, Object>> cluePage(
            @RequestParam("ontologyId") Long ontologyId,
            @RequestParam(value = "pageNo", defaultValue = "1") Integer pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") Integer pageSize,
            @RequestParam(value = "riskLevel", required = false) String riskLevel,
            @RequestParam(value = "projectNo", required = false) String projectNo,
            @RequestParam(value = "checkStatus", required = false) String checkStatus,
            @RequestParam(value = "ruleCode", required = false) String ruleCode,
            @RequestParam(value = "severity", required = false) String severity,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "mineOnly", required = false) Boolean mineOnly,
            @RequestParam(value = "overdue", required = false) Boolean overdue) {
        return success(sceneService.cluePage(ontologyId, pageNo, pageSize, riskLevel, projectNo,
                checkStatus, ruleCode, severity, keyword, mineOnly, overdue));
    }

    @GetMapping("/clue/get")
    @Operation(summary = "获得线索详情（含证据链与处置流水）")
    public CommonResult<Map<String, Object>> clueGet(@RequestParam("id") Long id) {
        return success(sceneService.clueGet(id));
    }

    @PostMapping("/clue/check")
    @Operation(summary = "线索核查状态流转（兼容旧版三态）")
    public CommonResult<Boolean> clueCheck(@RequestParam("id") Long id,
                                           @RequestParam("checkStatus") String checkStatus,
                                           @RequestParam(value = "checkRemark", required = false) String checkRemark) {
        return success(sceneService.clueCheck(id, checkStatus, checkRemark));
    }

    @PostMapping("/clue/act")
    @Operation(summary = "线索闭环动作（分办 / 开始核查 / 核查结论 / 处置 / 销号 / 归档）")
    public CommonResult<Map<String, Object>> clueAct(@RequestBody Map<String, Object> req) {
        return success(sceneService.clueAct(req));
    }

    // ==================== 能力问题与全链路 ====================

    @GetMapping("/cq/list")
    @Operation(summary = "获得能力问题清单")
    public CommonResult<List<Map<String, Object>>> cqList(@RequestParam("ontologyId") Long ontologyId) {
        return success(sceneService.cqList(ontologyId));
    }

    @PostMapping("/cq/ask")
    @Operation(summary = "能力问题确定性回答")
    public CommonResult<Map<String, Object>> cqAsk(@RequestBody Map<String, Object> req) {
        Long ontologyId = req.get("ontologyId") == null ? null : Long.valueOf(String.valueOf(req.get("ontologyId")));
        String cqCode = req.get("cqCode") == null ? null : String.valueOf(req.get("cqCode"));
        String keyword = req.get("keyword") == null ? null : String.valueOf(req.get("keyword"));
        return success(sceneService.cqAsk(ontologyId, cqCode, keyword));
    }

    @GetMapping("/project/chain")
    @Operation(summary = "项目全链路追溯（未传 projectId 时默认当前场景项目或场景级证据链）")
    public CommonResult<Map<String, Object>> projectChain(@RequestParam("ontologyId") Long ontologyId,
                                                          @RequestParam(value = "projectId", required = false) Long projectId) {
        return success(sceneService.projectChain(ontologyId, projectId));
    }

    @GetMapping("/project/ranking")
    @Operation(summary = "项目风险排行")
    public CommonResult<List<Map<String, Object>>> projectRanking(@RequestParam("ontologyId") Long ontologyId) {
        return success(sceneService.projectRanking(ontologyId));
    }

    @GetMapping("/project/options")
    @Operation(summary = "项目下拉选项")
    public CommonResult<List<Map<String, Object>>> projectOptions(@RequestParam("ontologyId") Long ontologyId) {
        return success(sceneService.projectOptions(ontologyId));
    }

    // ==================== 可视化规则编辑器 ====================

    @GetMapping("/rule/meta")
    @Operation(summary = "规则编辑器元数据（算子 schema / 类型 / 属性 / 关系）")
    public CommonResult<Map<String, Object>> ruleMeta(@RequestParam("ontologyId") Long ontologyId) {
        return success(sceneService.ruleMeta(ontologyId));
    }

    @PostMapping("/rule/save")
    @Operation(summary = "新增或编辑监督规则")
    public CommonResult<Map<String, Object>> ruleSave(@RequestBody Map<String, Object> req) {
        return success(sceneService.ruleSave(req));
    }

    @PostMapping("/rule/delete")
    @Operation(summary = "删除监督规则")
    public CommonResult<Boolean> ruleDelete(@RequestParam("id") Long id) {
        return success(sceneService.ruleDelete(id));
    }

    @PostMapping("/rule/delete-batch")
    @Operation(summary = "批量删除监督规则")
    public CommonResult<Map<String, Object>> ruleDeleteBatch(@RequestBody Map<String, Object> req) {
        List<Long> ids = new ArrayList<>();
        Object raw = req.get("ids");
        if (raw instanceof Collection<?> c) {
            for (Object o : c) {
                if (o != null && !String.valueOf(o).isBlank()) ids.add(Long.valueOf(String.valueOf(o)));
            }
        }
        return success(sceneService.ruleDeleteBatch(ids));
    }

    @PostMapping("/rule/toggle")
    @Operation(summary = "监督规则启停")
    public CommonResult<Boolean> ruleToggle(@RequestParam("id") Long id,
                                            @RequestParam("enabled") Boolean enabled) {
        return success(sceneService.ruleToggle(id, enabled));
    }

    @PostMapping("/rule/preview")
    @Operation(summary = "规则表达式试跑（不落库）")
    public CommonResult<Map<String, Object>> rulePreview(@RequestBody Map<String, Object> req) {
        Long ontologyId = req.get("ontologyId") == null ? null : Long.valueOf(String.valueOf(req.get("ontologyId")));
        String expression = req.get("expression") instanceof String
                ? String.valueOf(req.get("expression")) : JSONUtil.toJsonStr(req.get("expression"));
        return success(sceneService.rulePreview(ontologyId, expression));
    }

    @PostMapping("/rule/ai-extract")
    @Operation(summary = "AI 从知识库提取监督规则（仅预览不落库）")
    public CommonResult<Map<String, Object>> ruleAiExtract(@RequestBody Map<String, Object> req) {
        scenePermissionService.requireSuperAdmin();
        req.put("userId", getLoginUserId());
        return success(sceneRuleAiService.extractRules(req));
    }

    @PostMapping("/rule/ai-save")
    @Operation(summary = "批量导入 AI 提取的监督规则")
    public CommonResult<Map<String, Object>> ruleAiSave(@RequestBody Map<String, Object> req) {
        scenePermissionService.requireSuperAdmin();
        return success(sceneRuleAiService.saveRules(req));
    }

    // ==================== 数据接入：本体对象映射（qy_fin 试点） ====================

    @GetMapping("/mapping/list")
    @Operation(summary = "数据映射配置列表")
    public CommonResult<List<Map<String, Object>>> mappingList(@RequestParam("ontologyId") Long ontologyId) {
        return success(mappingService.list(ontologyId));
    }

    @GetMapping("/mapping/get")
    @Operation(summary = "数据映射配置详情")
    public CommonResult<Map<String, Object>> mappingGet(@RequestParam("id") Long id) {
        return success(mappingService.get(id));
    }

    @PostMapping("/mapping/save")
    @Operation(summary = "新增或编辑数据映射配置")
    public CommonResult<Map<String, Object>> mappingSave(@RequestBody Map<String, Object> req) {
        return success(mappingService.save(req));
    }

    @PostMapping("/mapping/delete")
    @Operation(summary = "删除数据映射配置")
    public CommonResult<Boolean> mappingDelete(@RequestParam("id") Long id) {
        return success(mappingService.delete(id));
    }

    @GetMapping("/mapping/options")
    @Operation(summary = "数据映射配置辅助选项（数据源 / 对象类型）")
    public CommonResult<Map<String, Object>> mappingOptions(@RequestParam("ontologyId") Long ontologyId) {
        return success(mappingService.options(ontologyId));
    }

    @GetMapping("/mapping/tables")
    @Operation(summary = "数据源表清单")
    public CommonResult<List<Map<String, Object>>> mappingTables(@RequestParam("datasourceId") Long datasourceId) {
        return success(mappingService.tables(datasourceId));
    }

    @GetMapping("/mapping/columns")
    @Operation(summary = "来源表字段清单")
    public CommonResult<List<Map<String, Object>>> mappingColumns(@RequestParam("datasourceId") Long datasourceId,
                                                                  @RequestParam("table") String table) {
        return success(mappingService.columns(datasourceId, table));
    }

    @PostMapping("/mapping/test")
    @Operation(summary = "测试映射（连通性 / 行数 / 编码缺失 / 样例）")
    public CommonResult<Map<String, Object>> mappingTest(@RequestBody Map<String, Object> req) {
        return success(mappingService.test(req));
    }

    @PostMapping("/mapping/dry-run")
    @Operation(summary = "抽取试跑（不落库，输出质量预览）")
    public CommonResult<Map<String, Object>> mappingDryRun(@RequestBody Map<String, Object> req) {
        return success(mappingService.dryRun(req));
    }

    @PostMapping("/mapping/extract")
    @Operation(summary = "执行数据抽取（全量 / 增量）")
    public CommonResult<Map<String, Object>> mappingExtract(@RequestBody Map<String, Object> req) {
        return success(mappingService.extract(req));
    }

    @GetMapping("/mapping/logs")
    @Operation(summary = "抽取日志与质量报告")
    public CommonResult<List<Map<String, Object>>> mappingLogs(
            @RequestParam("ontologyId") Long ontologyId,
            @RequestParam(value = "mappingId", required = false) Long mappingId,
            @RequestParam(value = "limit", defaultValue = "20") Integer limit) {
        return success(mappingService.logs(ontologyId, mappingId, limit));
    }

    @PostMapping("/mapping/init")
    @Operation(summary = "一键识别对象类型来源表并生成映射")
    public CommonResult<Map<String, Object>> mappingInit(@RequestBody Map<String, Object> req) {
        return success(mappingService.init(req));
    }

    // ==================== 数据构建入口 ====================

    @GetMapping("/data/status")
    @Operation(summary = "数据构建状态与日志")
    public CommonResult<Map<String, Object>> dataStatus(@RequestParam("ontologyId") Long ontologyId) {
        scenePermissionService.requireAccess(ontologyId);
        return success(sceneDataService.status(ontologyId));
    }

    @PostMapping("/data/build")
    @Operation(summary = "一键重建招采场景种子数据（幂等）")
    public CommonResult<Map<String, Object>> dataBuild(@RequestParam("ontologyId") Long ontologyId) {
        scenePermissionService.requireSuperAdmin();
        return success(sceneDataService.build(ontologyId));
    }

    @PostMapping("/data/clear-clue")
    @Operation(summary = "清空线索与图谱线索节点")
    public CommonResult<Map<String, Object>> dataClearClue(@RequestParam("ontologyId") Long ontologyId) {
        scenePermissionService.requireSuperAdmin();
        return success(sceneDataService.clearClues(ontologyId));
    }

    @GetMapping("/data/logs")
    @Operation(summary = "数据构建日志")
    public CommonResult<List<Map<String, Object>>> dataLogs(@RequestParam("ontologyId") Long ontologyId,
                                                            @RequestParam(value = "limit", defaultValue = "10") Integer limit) {
        scenePermissionService.requireAccess(ontologyId);
        return success(sceneDataService.buildLogs(ontologyId, limit));
    }

    // ==================== 多场景应用：复制初始化与自定义配置 ====================

    @GetMapping("/app/list")
    @Operation(summary = "获得本体应用场景列表（按账号可见性过滤）")
    public CommonResult<List<Map<String, Object>>> appList() {
        return success(sceneAppService.list());
    }

    @GetMapping("/app/get")
    @Operation(summary = "获得场景应用详情")
    public CommonResult<Map<String, Object>> appGet(@RequestParam("id") Long id) {
        return success(sceneAppService.get(id));
    }

    @GetMapping("/app/resolve")
    @Operation(summary = "按前端路由地址解析场景上下文")
    public CommonResult<Map<String, Object>> appResolve(@RequestParam("path") String path) {
        return success(sceneAppService.resolveByPath(path));
    }

    @GetMapping("/app/mount-options")
    @Operation(summary = "可作为挂载目录的菜单树")
    public CommonResult<List<Map<String, Object>>> appMountOptions() {
        return success(sceneAppService.mountOptions());
    }

    @GetMapping("/app/meta")
    @Operation(summary = "场景页面清单与复制选项元数据")
    public CommonResult<Map<String, Object>> appMeta() {
        return success(sceneAppService.meta());
    }

    @PostMapping("/app/copy")
    @Operation(summary = "以已有场景为模板复制初始化新场景（仅超管）")
    public CommonResult<Map<String, Object>> appCopy(@RequestBody Map<String, Object> req) {
        scenePermissionService.requireSuperAdmin();
        return success(sceneAppService.copy(req));
    }

    @PostMapping("/app/update")
    @Operation(summary = "自定义场景配置（含挂载目录、页面开关、数据范围与定时规则，仅超管）")
    public CommonResult<Map<String, Object>> appUpdate(@RequestBody Map<String, Object> req) {
        scenePermissionService.requireSuperAdmin();
        return success(sceneAppService.update(req));
    }

    @PostMapping("/app/delete")
    @Operation(summary = "删除派生场景及本体数据与菜单（仅超管）")
    public CommonResult<Boolean> appDelete(@RequestParam("id") Long id) {
        scenePermissionService.requireSuperAdmin();
        return success(sceneAppService.delete(id));
    }

    @PostMapping("/app/rebuild")
    @Operation(summary = "按来源场景重新复制初始化场景数据（仅超管）")
    public CommonResult<Map<String, Object>> appRebuild(@RequestParam("ontologyId") Long ontologyId) {
        scenePermissionService.requireSuperAdmin();
        return success(sceneAppService.rebuild(ontologyId));
    }

    @PostMapping("/app/bind-ontology")
    @Operation(summary = "将场景的数据绑定到指定本体/主题（仅超管）")
    public CommonResult<Map<String, Object>> appBindOntology(@RequestParam("appId") Long appId,
                                                             @RequestParam("ontologyId") Long ontologyId) {
        scenePermissionService.requireSuperAdmin();
        return success(sceneAppService.bindOntology(appId, ontologyId));
    }
}
