package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.*;
import cn.iocoder.yudao.module.ai1.dal.mysql.ontology.*;
import cn.iocoder.yudao.module.ai1.service.ontology.AiOntologyScenePermissionService.SceneAccess;
import cn.iocoder.yudao.module.ai1.service.ontology.AiOntologyScenePermissionService.SceneAccessDeniedException;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 招采采购监督场景应用 Service 实现
 *
 * <p>把方案中的 OWL 类/对象属性/SWRL 规则/SPARQL CQ 映射到既有邻接表本体框架：
 * 类 → 对象类型，对象属性 → 关系类型，SWRL → 配置化算子表达式，SPARQL → 确定性 Java 查询。</p>
 *
 * <p>一期增强：线索闭环状态机与处置流水、规则运行记录/版本/健康度、账号数据权限过滤。</p>
 *
 * @author yudao
 */
@Service
@Slf4j
public class AiOntologySceneServiceImpl implements AiOntologySceneService {

    @Resource
    private AiOntologyObjectMapper objectMapper;
    @Resource
    private AiOntologyLinkMapper linkMapper;
    @Resource
    private AiOntologyObjectTypeMapper objectTypeMapper;
    @Resource
    private AiOntologyLinkTypeMapper linkTypeMapper;
    @Resource
    private AiOntologyRuleMapper ruleMapper;
    @Resource
    private AiOntologyClueMapper clueMapper;
    @Resource
    private AiOntologyCqMapper cqMapper;
    @Resource
    private AiOntologyPropertyMapper propertyMapper;
    @Resource
    private AiOntologyMapper ontologyMapper;
    @Resource
    private AiOntologyClueActionMapper clueActionMapper;
    @Resource
    private AiOntologyRuleVersionMapper ruleVersionMapper;
    @Resource
    private AiOntologyRuleRunMapper ruleRunMapper;
    @Resource
    private AiOntologyScenePermissionService scenePermissionService;
    @Resource
    private AiOntologySceneRuleRunner sceneRuleRunner;

    /** 14 个业务环节 → 承载该环节的对象类型 */
    private static final String[][] STAGES = {
            {"需求与立项", "project"}, {"方式确定", "project"}, {"公告发布", "notice"},
            {"资格预审", "bid_doc"}, {"招标文件", "notice"}, {"投标", "bid_doc"},
            {"开标", "bid_doc"}, {"评标", "evaluation"}, {"定标", "award"},
            {"合同签订", "contract"}, {"履约验收", "acceptance"}, {"资金支付", "payment"},
            {"质疑投诉", "complaint"}, {"监督检查", "clue"}
    };
    private static final Set<String> ACTOR_TYPES = new HashSet<>(
            Arrays.asList("purchaser", "agency", "bidder", "expert", "person", "supervisor"));

    /** 线索闭环状态（顺序即漏斗顺序） */
    private static final Map<String, String> STATUS_LABELS = new LinkedHashMap<>();
    /** 处置动作 */
    private static final Map<String, String> ACTION_LABELS = new LinkedHashMap<>();

    static {
        STATUS_LABELS.put("PENDING", "待分办");
        STATUS_LABELS.put("ASSIGNED", "待核查");
        STATUS_LABELS.put("CHECKING", "核查中");
        STATUS_LABELS.put("CONFIRMED", "已属实");
        STATUS_LABELS.put("DISMISSED", "已排除");
        STATUS_LABELS.put("DISPOSED", "已处置");
        STATUS_LABELS.put("CLOSED", "已销号");
        STATUS_LABELS.put("ARCHIVED", "已归档");
        ACTION_LABELS.put("DISTRIBUTE", "分办");
        ACTION_LABELS.put("START", "开始核查");
        ACTION_LABELS.put("VERIFY", "核查结论");
        ACTION_LABELS.put("DISPOSE", "处置");
        ACTION_LABELS.put("CLOSE", "销号");
        ACTION_LABELS.put("ARCHIVE", "归档");
    }

    /** 视为「属实」的终态集合（含处置/销号/归档） */
    private static final Set<String> TRUE_STATUSES = new HashSet<>(
            Arrays.asList("CONFIRMED", "DISPOSED", "CLOSED", "ARCHIVED"));
    /** 已终结、不再计算超期的状态 */
    private static final Set<String> END_STATUSES = new HashSet<>(Arrays.asList("CLOSED", "ARCHIVED"));

    // ==================== 场景接口 ====================

    @Override
    public Map<String, Object> overview(Long ontologyId) {
        SceneAccess access = scenePermissionService.requireAccess(ontologyId);
        Ctx ctx = load(ontologyId);
        List<AiOntologyClueDO> allClues = clueMapper.selectListByOntologyId(ontologyId);
        List<AiOntologyClueDO> clues = scenePermissionService.filterClues(access, allClues);
        List<AiOntologyRuleDO> rules = ruleMapper.selectListByOntologyId(ontologyId);
        LocalDateTime now = LocalDateTime.now();
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("ontologyId", ontologyId);
        r.put("projectCount", size(ctx, "project"));
        r.put("actorCount", ACTOR_TYPES.stream().mapToLong(t -> size(ctx, t)).sum());
        r.put("objectCount", ctx.all.size());
        r.put("linkCount", ctx.allLinks.size());
        r.put("objectTypeCount", ctx.typeIdByCode.size());
        r.put("linkTypeCount", ctx.linkIdByCode.size());
        r.put("propertyCount", propertyMapper.selectCount(
                new LambdaQueryWrapperX<AiOntologyPropertyDO>()
                        .eq(AiOntologyPropertyDO::getOntologyId, ontologyId)));
        r.put("ruleCount", rules.size());
        r.put("enabledRuleCount", rules.stream().filter(x -> Boolean.TRUE.equals(x.getEnabled())).count());
        r.put("clueCount", clues.size());
        r.put("allClueCount", allClues.size());
        r.put("highCount", clues.stream().filter(x -> "高".equals(severityOf(x))).count());
        r.put("pendingCount", clues.stream().filter(x -> "PENDING".equals(normalizeStatus(x.getCheckStatus()))).count());
        r.put("confirmedCount", clues.stream().filter(x -> "CONFIRMED".equals(normalizeStatus(x.getCheckStatus()))).count());
        r.put("dismissedCount", clues.stream().filter(x -> "DISMISSED".equals(normalizeStatus(x.getCheckStatus()))).count());
        // 线索闭环漏斗
        Map<String, Long> statusCount = clues.stream()
                .collect(Collectors.groupingBy(x -> normalizeStatus(x.getCheckStatus()), Collectors.counting()));
        List<Map<String, Object>> funnel = new ArrayList<>();
        for (Map.Entry<String, String> e : STATUS_LABELS.entrySet()) {
            funnel.add(mapOf("status", e.getKey(), "label", e.getValue(),
                    "value", statusCount.getOrDefault(e.getKey(), 0L)));
        }
        r.put("funnel", funnel);
        r.put("overdueCount", clues.stream().filter(x -> isOverdue(x, now)).count());
        r.put("dueSoonCount", clues.stream().filter(x -> isDueSoon(x, now, 3)).count());
        r.put("myTodoCount", clues.stream().filter(x -> eqStr(x.getAssignee(), access.username)
                && !END_STATUSES.contains(normalizeStatus(x.getCheckStatus()))).count());
        r.put("severityStats", countBy(clues, this::severityOf));
        r.put("categoryStats", countBy(clues, AiOntologyClueDO::getCategory));
        r.put("riskStats", countBy(clues, this::severityOf));
        r.put("ruleStats", topRuleStats(clues));
        r.put("ranking", projectRankingInternal(ctx, clues));
        r.put("permission", mapOf("userId", access.userId, "username", access.username,
                "nickname", access.nickname, "superAdmin", access.superAdmin,
                "dataScope", access.dataScope, "scopeLabel", scenePermissionService.scopeLabel(access),
                "sceneCode", access.sceneCode, "sceneName", access.sceneName));
        r.put("ruleHealth", ruleHealthInternal(clues, rules));
        return r;
    }

    @Override
    public List<Map<String, Object>> ruleList(Long ontologyId) {
        scenePermissionService.requireAccess(ontologyId);
        List<AiOntologyClueDO> clues = clueMapper.selectListByOntologyId(ontologyId);
        Map<String, Long> hitMap = clues.stream().collect(
                Collectors.groupingBy(AiOntologyClueDO::getRuleCode, Collectors.counting()));
        return ruleMapper.selectListByOntologyId(ontologyId).stream().map(x -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", x.getId());
            m.put("ruleCode", x.getRuleCode());
            m.put("name", x.getName());
            m.put("category", x.getCategory());
            m.put("riskLevel", x.getRiskLevel());
            m.put("legalBasis", x.getLegalBasis());
            m.put("suggestion", x.getSuggestion());
            m.put("expression", x.getExpression());
            m.put("enabled", x.getEnabled());
            m.put("hitCount", x.getHitCount() == null
                    ? hitMap.getOrDefault(x.getRuleCode(), 0L).longValue()
                    : x.getHitCount().longValue());
            m.put("lastRunTime", x.getLastRunTime());
            return m;
        }).collect(Collectors.toList());
    }

    @Override
    public Map<String, Object> runRules(Long ontologyId, String ruleCode, String triggerType) {
        scenePermissionService.requireAccess(ontologyId);
        String trigger = triggerType == null || triggerType.isEmpty() ? "MANUAL" : triggerType;
        return executeRules(ontologyId, ruleCode, trigger);
    }

    @Override
    public Map<String, Object> runRulesAsync(Long ontologyId, String ruleCode) {
        scenePermissionService.requireAccess(ontologyId);
        Long tenantId = currentTenantId();
        sceneRuleRunner.submit(tenantId, () -> {
            try {
                executeRules(ontologyId, ruleCode, "ASYNC");
            } catch (Exception ex) {
                log.warn("[ontology-scene] 异步执行规则失败 ontologyId={} msg={}", ontologyId, ex.getMessage());
            }
        });
        return mapOf("accepted", true, "async", true, "ontologyId", ontologyId,
                "message", "规则已在后台执行，请稍后在运行记录中查看结果");
    }

    @Override
    public Map<String, Object> runScheduledRules(Long ontologyId, String ruleCode) {
        return executeRules(ontologyId, ruleCode, "SCHEDULE");
    }

    /** 规则执行核心：逐条评估、幂等落线索、写运行记录；批量号串起同一次执行 */
    private Map<String, Object> executeRules(Long ontologyId, String ruleCode, String triggerType) {
        LocalDateTime batchTime = LocalDateTime.now();
        String batchNo = "RR" + batchTime.format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
                + String.format("%03d", Math.abs(System.nanoTime() % 1000));
        Ctx ctx = load(ontologyId);
        List<AiOntologyRuleDO> rules = ruleMapper.selectListByOntologyId(ontologyId).stream()
                .filter(x -> Boolean.TRUE.equals(x.getEnabled()))
                .filter(x -> ruleCode == null || ruleCode.isEmpty() || ruleCode.equals(x.getRuleCode()))
                .collect(Collectors.toList());
        int hitTotal = 0;
        int newTotal = 0;
        List<Map<String, Object>> perRule = new ArrayList<>();
        for (AiOntologyRuleDO rule : rules) {
            long t0 = System.currentTimeMillis();
            LocalDateTime startAt = LocalDateTime.now();
            try {
                List<Hit> hits = evaluate(rule, ctx);
                int created = 0;
                for (Hit hit : hits) {
                    created += persistClue(ontologyId, rule, hit, ctx);
                }
                AiOntologyRuleDO update = new AiOntologyRuleDO();
                update.setId(rule.getId());
                update.setHitCount(hits.size());
                update.setLastRunTime(LocalDateTime.now());
                ruleMapper.updateById(update);
                hitTotal += hits.size();
                newTotal += created;
                perRule.add(mapOf("ruleCode", rule.getRuleCode(), "name", rule.getName(),
                        "hits", hits.size(), "created", created));
                recordRun(ontologyId, batchNo, rule, triggerType, "SUCCESS", hits.size(), created,
                        System.currentTimeMillis() - t0, startAt, LocalDateTime.now(), "");
            } catch (Exception ex) {
                String msg = limit(rootMessage(ex), 990);
                perRule.add(mapOf("ruleCode", rule.getRuleCode(), "name", rule.getName(),
                        "hits", 0, "created", 0, "error", msg));
                recordRun(ontologyId, batchNo, rule, triggerType, "FAILED", 0, 0,
                        System.currentTimeMillis() - t0, startAt, LocalDateTime.now(), msg);
            }
        }
        return mapOf("ruleCount", rules.size(), "hitCount", hitTotal, "created", newTotal,
                "batchNo", batchNo, "triggerType", triggerType, "details", perRule);
    }

    private void recordRun(Long ontologyId, String batchNo, AiOntologyRuleDO rule, String triggerType,
                           String status, int hitCount, int createdCount, long durationMs,
                           LocalDateTime startAt, LocalDateTime endAt, String errorMsg) {
        try {
            AiOntologyRuleRunDO run = new AiOntologyRuleRunDO();
            run.setOntologyId(ontologyId);
            run.setBatchNo(batchNo);
            run.setRuleCode(rule.getRuleCode());
            run.setRuleName(rule.getName());
            run.setTriggerType(triggerType);
            run.setStatus(status);
            run.setHitCount(hitCount);
            run.setCreatedCount(createdCount);
            run.setDurationMs(durationMs);
            run.setErrorMsg(errorMsg == null ? "" : errorMsg);
            run.setStartTime(startAt);
            run.setEndTime(endAt);
            ruleRunMapper.insert(run);
        } catch (Exception ex) {
            log.warn("[ontology-scene] 写入规则运行记录失败 ontologyId={} rule={} msg={}",
                    ontologyId, rule.getRuleCode(), ex.getMessage());
        }
    }

    @Override
    public Map<String, Object> cluePage(Long ontologyId, Integer pageNo, Integer pageSize,
                                        String riskLevel, String projectNo, String checkStatus, String ruleCode,
                                        String severity, String keyword, Boolean mineOnly, Boolean overdue) {
        SceneAccess access = scenePermissionService.requireAccess(ontologyId);
        List<AiOntologyClueDO> visible = scenePermissionService.filterClues(access,
                clueMapper.selectListByOntologyId(ontologyId));
        LocalDateTime now = LocalDateTime.now();
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        String statusFilter = checkStatus == null ? "" : checkStatus.trim();
        List<AiOntologyClueDO> list = visible.stream()
                .filter(x -> riskLevel == null || riskLevel.isEmpty() || riskLevel.equals(x.getRiskLevel()))
                .filter(x -> projectNo == null || projectNo.isEmpty() || projectNo.equals(x.getProjectNo()))
                .filter(x -> statusFilter.isEmpty() || statusFilter.equals(x.getCheckStatus())
                        || statusFilter.equals(normalizeStatus(x.getCheckStatus())))
                .filter(x -> ruleCode == null || ruleCode.isEmpty() || ruleCode.equals(x.getRuleCode()))
                .filter(x -> severity == null || severity.isEmpty() || severity.equals(severityOf(x)))
                .filter(x -> !Boolean.TRUE.equals(mineOnly) || eqStr(x.getAssignee(), access.username))
                .filter(x -> !Boolean.TRUE.equals(overdue) || isOverdue(x, now))
                .filter(x -> kw.isEmpty() || containsIgnoreCase(x.getClueNo(), kw)
                        || containsIgnoreCase(x.getRuleCode(), kw) || containsIgnoreCase(x.getRuleName(), kw)
                        || containsIgnoreCase(x.getProjectNo(), kw) || containsIgnoreCase(x.getProjectName(), kw)
                        || containsIgnoreCase(x.getAssignee(), kw) || containsIgnoreCase(x.getAssigneeName(), kw)
                        || containsIgnoreCase(summaryOf(x.getEvidence()), kw))
                .collect(Collectors.toList());
        int total = list.size();
        int from = Math.max(0, (Math.max(1, pageNo) - 1) * Math.max(1, pageSize));
        int to = Math.min(total, from + Math.max(1, pageSize));
        List<Map<String, Object>> rows = (from < to ? list.subList(from, to) : Collections.<AiOntologyClueDO>emptyList())
                .stream().map(this::clueToMap).collect(Collectors.toList());
        Map<String, Object> out = mapOf("total", total, "list", rows,
                "scopeLabel", scenePermissionService.scopeLabel(access),
                "dataScope", access.dataScope, "superAdmin", access.superAdmin,
                "username", access.username);
        return out;
    }

    @Override
    public Map<String, Object> clueGet(Long id) {
        AiOntologyClueDO clue = id == null ? null : clueMapper.selectById(id);
        if (clue == null) {
            throw new IllegalArgumentException("线索不存在：" + id);
        }
        SceneAccess access = scenePermissionService.requireAccess(clue.getOntologyId());
        scenePermissionService.requireClue(access, clue);
        Map<String, Object> m = clueToMap(clue);
        m.put("objectIds", parseArr(clue.getObjectIds()));
        m.put("objectNames", parseArr(clue.getObjectNames()));
        m.put("evidenceObj", clue.getEvidence() == null ? "{}" : clue.getEvidence());
        List<Map<String, Object>> actions = clueActionMapper.selectListByClueId(id).stream()
                .map(this::actionToMap).collect(Collectors.toList());
        m.put("actions", actions);
        m.put("timeline", actions);
        m.put("allowedActions", allowedActions(access, clue));
        m.put("isHandler", access.superAdmin || eqStr(clue.getAssignee(), access.username));
        return m;
    }

    @Override
    public Boolean clueCheck(Long id, String checkStatus, String checkRemark) {
        AiOntologyClueDO clue = id == null ? null : clueMapper.selectById(id);
        if (clue == null) throw new IllegalArgumentException("线索不存在：" + id);
        SceneAccess access = scenePermissionService.requireAccess(clue.getOntologyId());
        scenePermissionService.requireClue(access, clue);
        String target = checkStatus == null ? "" : checkStatus.trim().toUpperCase(Locale.ROOT);
        if (!"PENDING".equals(target) && !"CONFIRMED".equals(target) && !"DISMISSED".equals(target)) {
            throw new IllegalArgumentException("核查状态仅支持 PENDING / CONFIRMED / DISMISSED，闭环流转请使用处置动作");
        }
        String from = normalizeStatus(clue.getCheckStatus());
        if (END_STATUSES.contains(from)) {
            throw new IllegalArgumentException("线索已「" + statusLabel(from) + "」，不能再修改核查结论");
        }
        if ("PENDING".equals(target) && !"PENDING".equals(from)) {
            throw new IllegalArgumentException("已提交核查结论的线索不能回退为待核查");
        }
        AiOntologyClueDO update = new AiOntologyClueDO();
        update.setId(id);
        update.setCheckStatus(target);
        update.setCheckRemark(checkRemark == null ? "" : checkRemark);
        update.setCheckTime(LocalDateTime.now());
        update.setCheckUser(operatorName(access));
        clueMapper.updateById(update);
        writeAction(clue, "VERIFY", from, target, checkRemark == null ? "" : checkRemark, "", access);
        return true;
    }

    @Override
    public Map<String, Object> clueAct(Map<String, Object> req) {
        if (req == null) throw new IllegalArgumentException("请求参数不能为空");
        Long id = longValObj(req.get("id"));
        if (id == null) throw new IllegalArgumentException("线索 id 不能为空");
        String action = str(req.get("action")).trim().toUpperCase(Locale.ROOT);
        if (!ACTION_LABELS.containsKey(action)) throw new IllegalArgumentException("不支持的线索动作：" + action);
        AiOntologyClueDO clue = clueMapper.selectById(id);
        if (clue == null) throw new IllegalArgumentException("线索不存在：" + id);
        SceneAccess access = scenePermissionService.requireAccess(clue.getOntologyId());
        scenePermissionService.requireClue(access, clue);

        String from = normalizeStatus(clue.getCheckStatus());
        String opinion = str(req.get("opinion")).trim();
        String attachment = str(req.get("attachment")).trim();
        LocalDateTime now = LocalDateTime.now();
        AiOntologyClueDO update = new AiOntologyClueDO();
        update.setId(id);
        String to;

        switch (action) {
            case "DISTRIBUTE": {
                if (!"PENDING".equals(from) && !"ASSIGNED".equals(from)) {
                    throw new IllegalArgumentException("当前状态「" + statusLabel(from) + "」不可分办，仅待分办/待核查线索可分办");
                }
                Long assigneeUserId = longValObj(req.get("assigneeUserId"));
                if (assigneeUserId == null) throw new IllegalArgumentException("分办必须指定承办人（assigneeUserId）");
                Map<String, Object> user = scenePermissionService.describeUser(assigneeUserId);
                String severity = normalizeSeverity(req.get("severity"), severityOf(clue));
                LocalDateTime due = parseTime(req.get("dueTime"));
                if (due == null) due = now.plusDays(slaDays(severity));
                if (!due.isAfter(now)) throw new IllegalArgumentException("办理时限必须晚于当前时间");
                update.setAssignee(str(user.get("username")));
                update.setAssigneeName(str(user.get("nickname")));
                update.setAssigneeDeptId(longValObj(user.get("deptId")));
                update.setAssigneeDept(str(user.get("deptName")));
                update.setSeverity(severity);
                update.setDueTime(due);
                to = "ASSIGNED";
                if (opinion.isEmpty()) opinion = "分办给 " + str(user.get("nickname")) + (str(user.get("deptName")).isEmpty() ? "" : "（" + str(user.get("deptName")) + "）");
                break;
            }
            case "START": {
                if (!"ASSIGNED".equals(from)) {
                    throw new IllegalArgumentException("仅「待核查」线索可开始核查，当前为「" + statusLabel(from) + "」");
                }
                requireHandler(access, clue, "开始核查");
                to = "CHECKING";
                break;
            }
            case "VERIFY": {
                if (!"CHECKING".equals(from) && !"ASSIGNED".equals(from)) {
                    throw new IllegalArgumentException("仅待核查/核查中线索可提交核查结论，当前为「" + statusLabel(from) + "」");
                }
                requireHandler(access, clue, "提交核查结论");
                String result = str(req.get("result")).trim().toUpperCase(Locale.ROOT);
                if (result.isEmpty()) result = str(req.get("checkStatus")).trim().toUpperCase(Locale.ROOT);
                if (!"CONFIRMED".equals(result) && !"DISMISSED".equals(result)) {
                    throw new IllegalArgumentException("核查结论必须为 CONFIRMED（属实）或 DISMISSED（排除）");
                }
                if (opinion.isEmpty()) throw new IllegalArgumentException("提交核查结论必须填写核查意见");
                update.setCheckStatus(result);
                update.setCheckRemark(limit(opinion, 990));
                update.setCheckTime(now);
                update.setCheckUser(operatorName(access));
                to = result;
                break;
            }
            case "DISPOSE": {
                if (!"CONFIRMED".equals(from)) {
                    throw new IllegalArgumentException("仅「已属实」线索可处置，当前为「" + statusLabel(from) + "」");
                }
                requireHandler(access, clue, "处置");
                if (opinion.isEmpty()) throw new IllegalArgumentException("处置必须填写处置说明");
                String dtype = str(req.get("disposalType")).trim();
                update.setDisposalType(limit(dtype.isEmpty() ? "整改" : dtype, 30));
                to = "DISPOSED";
                break;
            }
            case "CLOSE": {
                if (!"DISPOSED".equals(from) && !"DISMISSED".equals(from)) {
                    throw new IllegalArgumentException("仅「已处置」或「已排除」线索可销号，当前为「" + statusLabel(from) + "」");
                }
                if (opinion.isEmpty()) throw new IllegalArgumentException("销号必须填写销号意见");
                to = "CLOSED";
                break;
            }
            case "ARCHIVE": {
                if (!"CLOSED".equals(from)) {
                    throw new IllegalArgumentException("仅「已销号」线索可归档，当前为「" + statusLabel(from) + "」");
                }
                update.setArchiveTime(now);
                to = "ARCHIVED";
                break;
            }
            default:
                throw new IllegalArgumentException("不支持的线索动作：" + action);
        }
        update.setCheckStatus(to);
        clueMapper.updateById(update);
        writeAction(clue, action, from, to, opinion, attachment, access);

        AiOntologyClueDO latest = clueMapper.selectById(id);
        Map<String, Object> out = new LinkedHashMap<>();
        if (latest != null) out.putAll(clueToMap(latest));
        out.put("fromStatus", from);
        out.put("toStatus", to);
        out.put("action", action);
        out.put("actionLabel", ACTION_LABELS.get(action));
        out.put("allowedActions", allowedActions(access, latest == null ? clue : latest));
        return out;
    }

    // ==================== 规则运营：版本 / 运行记录 / 健康度 ====================

    @Override
    public List<Map<String, Object>> ruleVersions(Long ontologyId) {
        scenePermissionService.requireAccess(ontologyId);
        List<AiOntologyRuleDO> current = ruleMapper.selectListByOntologyId(ontologyId);
        String currentHash = snapshotHash(current);
        List<Map<String, Object>> out = new ArrayList<>();
        boolean first = true;
        for (AiOntologyRuleVersionDO v : ruleVersionMapper.selectListByOntologyId(ontologyId)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", v.getId());
            m.put("versionNo", v.getVersionNo());
            m.put("name", v.getName());
            m.put("description", v.getDescription());
            m.put("ruleCount", v.getRuleCount());
            m.put("publisher", v.getPublisher());
            m.put("publishTime", timestamp(v.getPublishTime()));
            m.put("createTime", timestamp(v.getCreateTime()));
            m.put("latest", first);
            m.put("changed", !currentHash.equals(snapshotHashText(v.getSnapshot())));
            try {
                m.put("ruleCodes", JSONUtil.parseArray(v.getSnapshot()).stream()
                        .map(o -> ((JSONObject) JSONUtil.parseObj(o)).getStr("ruleCode"))
                        .filter(Objects::nonNull).collect(Collectors.toList()));
            } catch (Exception ex) {
                m.put("ruleCodes", Collections.emptyList());
            }
            out.add(m);
            first = false;
        }
        return out;
    }

    @Override
    public Map<String, Object> rulePublishVersion(Map<String, Object> req) {
        SceneAccess access = scenePermissionService.requireSuperAdmin();
        Long ontologyId = longValObj(req.get("ontologyId"));
        if (ontologyId == null) throw new IllegalArgumentException("ontologyId 不能为空");
        List<AiOntologyRuleDO> rules = ruleMapper.selectListByOntologyId(ontologyId);
        String snapshot = buildSnapshot(rules);
        AiOntologyRuleVersionDO v = new AiOntologyRuleVersionDO();
        v.setOntologyId(ontologyId);
        int nextNo = ruleVersionMapper.selectListByOntologyId(ontologyId).stream()
                .map(AiOntologyRuleVersionDO::getVersionNo).filter(Objects::nonNull)
                .max(Integer::compareTo).orElse(0) + 1;
        v.setVersionNo(nextNo);
        String name = str(req.get("name")).trim();
        v.setName(limit(name.isEmpty() ? "V" + nextNo : name, 60));
        v.setDescription(limit(str(req.get("description")).trim(), 490));
        v.setRuleCount(rules.size());
        v.setSnapshot(snapshot);
        v.setPublisher(operatorName(access));
        v.setPublishTime(LocalDateTime.now());
        ruleVersionMapper.insert(v);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", v.getId());
        out.put("versionNo", v.getVersionNo());
        out.put("name", v.getName());
        out.put("ruleCount", v.getRuleCount());
        out.put("publisher", v.getPublisher());
        out.put("publishTime", timestamp(v.getPublishTime()));
        return out;
    }

    @Override
    public Map<String, Object> ruleRollbackVersion(Long versionId) {
        SceneAccess access = scenePermissionService.requireSuperAdmin();
        AiOntologyRuleVersionDO version = versionId == null ? null : ruleVersionMapper.selectById(versionId);
        if (version == null) throw new IllegalArgumentException("规则版本不存在：" + versionId);
        Long ontologyId = version.getOntologyId();
        JSONArray arr;
        try {
            arr = JSONUtil.parseArray(version.getSnapshot());
        } catch (Exception ex) {
            throw new IllegalArgumentException("规则版本快照损坏，无法回滚");
        }
        List<AiOntologyRuleDO> current = ruleMapper.selectListByOntologyId(ontologyId);
        Map<String, AiOntologyRuleDO> byCode = current.stream()
                .filter(r -> r.getRuleCode() != null)
                .collect(Collectors.toMap(AiOntologyRuleDO::getRuleCode, r -> r, (a, b) -> a, LinkedHashMap::new));
        Set<String> keepCodes = new HashSet<>();
        int created = 0, updated = 0, removed = 0;
        for (Object o : arr) {
            JSONObject s = JSONUtil.parseObj(o);
            String code = str(s, "ruleCode", "");
            if (code.isEmpty()) continue;
            keepCodes.add(code);
            AiOntologyRuleDO exist = byCode.get(code);
            AiOntologyRuleDO rule = new AiOntologyRuleDO();
            rule.setId(exist == null ? null : exist.getId());
            rule.setOntologyId(ontologyId);
            rule.setRuleCode(code);
            rule.setName(str(s, "name", code));
            rule.setCategory(str(s, "category", ""));
            rule.setLegalBasis(str(s, "legalBasis", ""));
            rule.setSuggestion(str(s, "suggestion", ""));
            rule.setRiskLevel(normalizeSeverityS(s.get("riskLevel"), "中"));
            rule.setExpression(str(s, "expression", "{}"));
            rule.setEnabled(s.get("enabled") == null || Boolean.parseBoolean(String.valueOf(s.get("enabled"))));
            rule.setRuleType(str(s, "ruleType", "SUPERVISION"));
            rule.setLevel(str(s, "level", "高".equals(rule.getRiskLevel()) ? "ERROR" : "WARN"));
            rule.setDescription(str(s, "description", ""));
            rule.setSort(intVal(s, "sort", 0));
            if (exist == null) {
                rule.setHitCount(0);
                ruleMapper.insert(rule);
                created++;
            } else {
                ruleMapper.updateById(rule);
                updated++;
            }
        }
        for (AiOntologyRuleDO cur : current) {
            if (cur.getRuleCode() != null && !keepCodes.contains(cur.getRuleCode())) {
                ruleMapper.deleteById(cur.getId());
                clueMapper.deletePhysicalByRule(ontologyId, cur.getRuleCode());
                removed++;
            }
        }
        // 回滚本身也留痕：以恢复后的规则集生成一个新版本记录
        List<AiOntologyRuleDO> restored = ruleMapper.selectListByOntologyId(ontologyId);
        AiOntologyRuleVersionDO nv = new AiOntologyRuleVersionDO();
        nv.setOntologyId(ontologyId);
        int nextNo = ruleVersionMapper.selectListByOntologyId(ontologyId).stream()
                .map(AiOntologyRuleVersionDO::getVersionNo).filter(Objects::nonNull)
                .max(Integer::compareTo).orElse(0) + 1;
        nv.setVersionNo(nextNo);
        nv.setName("回滚至 V" + version.getVersionNo());
        nv.setDescription("从 V" + version.getVersionNo() + " 快照回滚：新增 " + created + "、更新 " + updated + "、移除 " + removed);
        nv.setRuleCount(restored.size());
        nv.setSnapshot(buildSnapshot(restored));
        nv.setPublisher(operatorName(access));
        nv.setPublishTime(LocalDateTime.now());
        ruleVersionMapper.insert(nv);
        return mapOf("versionId", nv.getId(), "versionNo", nv.getVersionNo(),
                "rolledBackTo", version.getVersionNo(), "created", created,
                "updated", updated, "removed", removed, "ruleCount", restored.size());
    }

    @Override
    public List<Map<String, Object>> ruleRunRecords(Long ontologyId, String ruleCode, Integer limit) {
        scenePermissionService.requireAccess(ontologyId);
        int n = limit == null ? 20 : Math.max(1, Math.min(limit, 100));
        return ruleRunMapper.selectListByOntologyId(ontologyId, ruleCode, n).stream().map(x -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", x.getId());
            m.put("batchNo", x.getBatchNo());
            m.put("ruleCode", x.getRuleCode());
            m.put("ruleName", x.getRuleName());
            m.put("triggerType", x.getTriggerType());
            m.put("status", x.getStatus());
            m.put("hitCount", x.getHitCount());
            m.put("createdCount", x.getCreatedCount());
            m.put("durationMs", x.getDurationMs());
            m.put("errorMsg", x.getErrorMsg());
            m.put("startTime", timestamp(x.getStartTime()));
            m.put("endTime", timestamp(x.getEndTime()));
            return m;
        }).collect(Collectors.toList());
    }

    @Override
    public List<Map<String, Object>> ruleHealth(Long ontologyId) {
        SceneAccess access = scenePermissionService.requireAccess(ontologyId);
        List<AiOntologyClueDO> clues = scenePermissionService.filterClues(access,
                clueMapper.selectListByOntologyId(ontologyId));
        return ruleHealthInternal(clues, ruleMapper.selectListByOntologyId(ontologyId));
    }

    private List<Map<String, Object>> ruleHealthInternal(List<AiOntologyClueDO> clues, List<AiOntologyRuleDO> rules) {
        Map<String, List<AiOntologyClueDO>> byRule = clues.stream()
                .filter(c -> c.getRuleCode() != null)
                .collect(Collectors.groupingBy(AiOntologyClueDO::getRuleCode));
        List<AiOntologyRuleDO> sorted = new ArrayList<>(rules);
        sorted.sort(Comparator.comparingInt(r -> ruleNo(r.getRuleCode())));
        List<Map<String, Object>> out = new ArrayList<>();
        for (AiOntologyRuleDO rule : sorted) {
            List<AiOntologyClueDO> cs = byRule.getOrDefault(rule.getRuleCode(), Collections.emptyList());
            long total = cs.size();
            long confirmed = cs.stream().filter(c -> TRUE_STATUSES.contains(normalizeStatus(c.getCheckStatus()))).count();
            long dismissed = cs.stream().filter(c -> "DISMISSED".equals(normalizeStatus(c.getCheckStatus()))).count();
            long pending = total - confirmed - dismissed;
            long evaluated = confirmed + dismissed;
            double trueRate = evaluated == 0 ? 0 : round1(confirmed * 100.0 / evaluated);
            double falseRate = evaluated == 0 ? 0 : round1(dismissed * 100.0 / evaluated);
            String advice;
            if (total == 0) advice = "暂未命中";
            else if (evaluated == 0) advice = "待核查，暂无评估";
            else if (evaluated >= 2 && falseRate >= 60) advice = "误报偏高，建议优化规则";
            else if (trueRate >= 80) advice = "命中准确，建议保持";
            else advice = "运行正常";
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ruleId", rule.getId());
            m.put("ruleCode", rule.getRuleCode());
            m.put("ruleName", rule.getName());
            m.put("riskLevel", rule.getRiskLevel());
            m.put("enabled", rule.getEnabled());
            m.put("total", total);
            m.put("confirmed", confirmed);
            m.put("dismissed", dismissed);
            m.put("pending", pending);
            m.put("evaluated", evaluated);
            m.put("trueRate", trueRate);
            m.put("falseRate", falseRate);
            m.put("lastRunTime", timestamp(rule.getLastRunTime()));
            m.put("advice", advice);
            out.add(m);
        }
        return out;
    }

    private String buildSnapshot(List<AiOntologyRuleDO> rules) {
        List<Map<String, Object>> list = new ArrayList<>();
        List<AiOntologyRuleDO> sorted = new ArrayList<>(rules);
        sorted.sort(Comparator.comparingInt(r -> ruleNo(r.getRuleCode())));
        for (AiOntologyRuleDO r : sorted) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ruleCode", r.getRuleCode());
            m.put("name", r.getName());
            m.put("category", r.getCategory());
            m.put("legalBasis", r.getLegalBasis());
            m.put("suggestion", r.getSuggestion());
            m.put("riskLevel", r.getRiskLevel());
            m.put("expression", r.getExpression());
            m.put("enabled", r.getEnabled());
            m.put("ruleType", r.getRuleType());
            m.put("level", r.getLevel());
            m.put("description", r.getDescription());
            m.put("sort", r.getSort());
            list.add(m);
        }
        return JSONUtil.toJsonStr(list);
    }

    private static String snapshotHash(List<AiOntologyRuleDO> rules) {
        return snapshotHashText(buildSnapshotStatic(rules));
    }

    private static String snapshotHashText(String snapshot) {
        return md5(snapshot == null ? "" : snapshot);
    }

    /** 静态快照构造（供 snapshotHash 使用，避免实例上下文） */
    private static String buildSnapshotStatic(List<AiOntologyRuleDO> rules) {
        List<Map<String, Object>> list = new ArrayList<>();
        List<AiOntologyRuleDO> sorted = new ArrayList<>(rules);
        sorted.sort(Comparator.comparingInt(r -> ruleNo(r.getRuleCode())));
        for (AiOntologyRuleDO r : sorted) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ruleCode", r.getRuleCode());
            m.put("name", r.getName());
            m.put("category", r.getCategory());
            m.put("legalBasis", r.getLegalBasis());
            m.put("suggestion", r.getSuggestion());
            m.put("riskLevel", r.getRiskLevel());
            m.put("expression", r.getExpression());
            m.put("enabled", r.getEnabled());
            m.put("ruleType", r.getRuleType());
            m.put("level", r.getLevel());
            m.put("description", r.getDescription());
            m.put("sort", r.getSort());
            list.add(m);
        }
        return JSONUtil.toJsonStr(list);
    }

    @Override
    public List<Map<String, Object>> cqList(Long ontologyId) {
        scenePermissionService.requireAccess(ontologyId);
        return cqMapper.selectListByOntologyId(ontologyId).stream().map(x -> mapOf(
                "id", x.getId(), "cqCode", x.getCqCode(), "question", x.getQuestion(),
                "category", x.getCategory(), "handler", x.getHandler(), "relatedRule", x.getRelatedRule()
        )).collect(Collectors.toList());
    }

    @Override
    public Map<String, Object> cqAsk(Long ontologyId, String cqCode, String keyword) {
        SceneAccess access = scenePermissionService.requireAccess(ontologyId);
        AiOntologyCqDO cq = cqMapper.selectByCode(ontologyId, cqCode);
        if (cq == null) {
            return mapOf("answer", "未找到该能力问题", "items", Collections.emptyList(), "total", 0);
        }
        Ctx ctx = load(ontologyId);
        List<AiOntologyClueDO> clues = scenePermissionService.filterClues(access,
                clueMapper.selectListByOntologyId(ontologyId));
        String handler = cq.getHandler();
        List<Map<String, Object>> items = new ArrayList<>();
        String answer;

        if ("RULE_HITS".equals(handler)) {
            List<AiOntologyClueDO> hit = clues.stream()
                    .filter(x -> cq.getRelatedRule().equals(x.getRuleCode()))
                    .collect(Collectors.toList());
            for (AiOntologyClueDO c : hit) {
                items.add(mapOf("projectNo", c.getProjectNo(), "projectName", c.getProjectName(),
                        "ruleCode", c.getRuleCode(), "ruleName", c.getRuleName(), "riskLevel", c.getRiskLevel(),
                        "legalBasis", c.getLegalBasis(), "summary", summaryOf(c.getEvidence()),
                        "checkStatus", c.getCheckStatus()));
            }
            answer = "规则 " + cq.getRelatedRule() + " 共命中 " + items.size() + " 条线索；"
                    + (items.isEmpty() ? "当前实例数据未触发该规则。" : "明细如下，每条线索均可回溯到法规依据与证据字段。");
        } else if ("FIN_RULE_BILLS".equals(handler)) {
            List<AiOntologyClueDO> hit = clues.stream()
                    .filter(x -> cq.getRelatedRule().equals(x.getRuleCode()))
                    .collect(Collectors.toList());
            double amount = 0;
            boolean hasAmount = false;
            String ruleName = "";
            for (AiOntologyClueDO c : hit) {
                if (ruleName.isEmpty() && c.getRuleName() != null) ruleName = c.getRuleName();
                Map<String, Object> item = financeBillItem(c);
                items.add(item);
                Object amt = item.get("payMoney");
                if (amt instanceof Number) {
                    amount += ((Number) amt).doubleValue();
                    hasAmount = true;
                }
            }
            answer = "按规则 " + cq.getRelatedRule() + (ruleName.isEmpty() ? "" : "（" + ruleName + "）")
                    + " 共命中 " + items.size() + " 条线索"
                    + (hasAmount ? "，涉及收款金额合计 ¥" + String.format("%,.2f", amount) : "")
                    + "；" + (items.isEmpty() ? "当前实例数据未触发该规则。" : "明细如下，每条线索均可回溯到法规依据、证据字段与核查状态。");
        } else if ("FIN_ACCOUNT_SUMMARY".equals(handler)) {
            for (Map.Entry<String, List<AiOntologyObjectDO>> g : groupBills(ctx, "ZTMC").entrySet()) {
                List<AiOntologyObjectDO> list = g.getValue();
                items.add(mapOf("ztmc", g.getKey(), "billCount", list.size(),
                        "totalAmount", sumBill(list, "PAYMONEY"),
                        "unpostedCount", countBillFlag(list, "MAKEPZFLAG", false),
                        "undisposedCount", countBillFlag(list, "ISDEPOSE", false)));
            }
            items.sort((a, b) -> Double.compare(((Number) b.get("totalAmount")).doubleValue(),
                    ((Number) a.get("totalAmount")).doubleValue()));
            long unposted = items.stream().mapToLong(x -> ((Number) x.get("unpostedCount")).longValue()).sum();
            long undisposed = items.stream().mapToLong(x -> ((Number) x.get("undisposedCount")).longValue()).sum();
            answer = "共 " + items.size() + " 个账套、票据 " + financeBills(ctx).size() + " 张、收款金额合计 ¥"
                    + String.format("%,.2f", sumBill(financeBills(ctx), "PAYMONEY"))
                    + "；其中 " + unposted + " 张未生成记账凭证（R3）、" + undisposed + " 张未归档存放（R4）。";
        } else if ("FIN_BANK_SUMMARY".equals(handler)) {
            for (Map.Entry<String, List<AiOntologyObjectDO>> g : groupBills(ctx, "BANKNAME").entrySet()) {
                List<AiOntologyObjectDO> list = g.getValue();
                double total = sumBill(list, "PAYMONEY");
                items.add(mapOf("bankName", g.getKey(), "billCount", list.size(), "totalAmount", total,
                        "avgAmount", list.isEmpty() ? 0 : total / list.size(),
                        "unpostedCount", countBillFlag(list, "MAKEPZFLAG", false)));
            }
            items.sort((a, b) -> Double.compare(((Number) b.get("totalAmount")).doubleValue(),
                    ((Number) a.get("totalAmount")).doubleValue()));
            answer = "按开户银行归集 " + financeBills(ctx).size() + " 张票据，共涉及 " + items.size()
                    + " 家开户银行；金额合计与平均金额见明细，未生成凭证的票据已单独标注（R3）。";
        } else if ("FIN_TYPE_SUMMARY".equals(handler)) {
            for (Map.Entry<String, List<AiOntologyObjectDO>> g : groupBills(ctx, "BILLTYPE").entrySet()) {
                List<AiOntologyObjectDO> list = g.getValue();
                double total = sumBill(list, "PAYMONEY");
                items.add(mapOf("billType", g.getKey(), "billCount", list.size(), "totalAmount", total,
                        "avgAmount", list.isEmpty() ? 0 : total / list.size(),
                        "undisposedCount", countBillFlag(list, "ISDEPOSE", false)));
            }
            items.sort((a, b) -> Double.compare(((Number) b.get("totalAmount")).doubleValue(),
                    ((Number) a.get("totalAmount")).doubleValue()));
            answer = "按票据类型归集 " + financeBills(ctx).size() + " 张票据，共 " + items.size()
                    + " 类票据；各类型的张数、收款金额与未归档张数见明细（R4）。";
        } else if ("FIN_CLUE_STATUS".equals(handler)) {
            Map<String, List<AiOntologyClueDO>> groups = new LinkedHashMap<>();
            for (AiOntologyClueDO c : clues) {
                String k = c.getCheckStatus() == null || c.getCheckStatus().isEmpty() ? "PENDING" : c.getCheckStatus();
                groups.computeIfAbsent(k, x -> new ArrayList<>()).add(c);
            }
            List<String> order = Arrays.asList("PENDING", "CONFIRMED", "DISMISSED");
            List<String> keys = new ArrayList<>(groups.keySet());
            keys.sort(Comparator.comparingInt(k -> {
                int i = order.indexOf(k);
                return i < 0 ? order.size() : i;
            }));
            double totalAmount = 0;
            for (String k : keys) {
                List<AiOntologyClueDO> list = groups.get(k);
                double amt = 0;
                long high = 0;
                Set<String> rules = new HashSet<>();
                for (AiOntologyClueDO c : list) {
                    rules.add(c.getRuleCode());
                    if ("高".equals(c.getRiskLevel())) high++;
                    amt += clueBillAmount(c, ctx);
                }
                totalAmount += amt;
                items.add(mapOf("checkStatus", statusLabel(k), "clueCount", list.size(), "highCount", high,
                        "ruleCount", rules.size(), "involvedAmount", amt));
            }
            long pending = clues.stream().filter(x -> x.getCheckStatus() == null || "PENDING".equals(x.getCheckStatus())).count();
            long confirmed = clues.stream().filter(x -> "CONFIRMED".equals(x.getCheckStatus())).count();
            long dismissed = clues.stream().filter(x -> "DISMISSED".equals(x.getCheckStatus())).count();
            answer = "当前共 " + clues.size() + " 条风险线索，涉及收款金额合计 ¥" + String.format("%,.2f", totalAmount)
                    + "；其中待核查 " + pending + " 条、已属实 " + confirmed + " 条、已排除 " + dismissed
                    + " 条，均来自 R3/R4 票据监督规则。";
        } else if ("RELATION_PEERS".equals(handler)) {
            for (String code : Arrays.asList("same_legal_representative", "has_control_relation")) {
                Long lid = ctx.linkIdByCode.get(code);
                if (lid == null) continue;
                for (AiOntologyLinkDO l : ctx.linksByType.getOrDefault(lid, Collections.emptyList())) {
                    AiOntologyObjectDO a = ctx.byId.get(l.getSourceObjectId());
                    AiOntologyObjectDO b = ctx.byId.get(l.getTargetObjectId());
                    if (a == null || b == null) continue;
                    items.add(mapOf("relation", ctx.linkNameById.get(lid), "left", a.getName(), "right", b.getName(),
                            "legalPerson", ps(a, "legal_representative"), "controller", ps(a, "actual_controller"),
                            "relatedRule", "R05/R11"));
                }
            }
            answer = "共发现 " + items.size() + " 组主体关联关系（法定代表人相同或控股/管理关系），依据《招标投标法实施条例》第三十四条应认定相关投标无效。";
        } else if ("SPLIT_GROUP".equals(handler)) {
            Map<String, List<AiOntologyObjectDO>> groups = groupBy(ctx.byType.getOrDefault("project", Collections.emptyList()), "split_group");
            for (Map.Entry<String, List<AiOntologyObjectDO>> g : groups.entrySet()) {
                if (g.getKey().isEmpty() || g.getValue().size() < 2) continue;
                double sum = g.getValue().stream().mapToDouble(x -> pn(x, "budget_amount")).sum();
                double limit = pn(g.getValue().get(0), "tender_threshold");
                items.add(mapOf("splitGroup", g.getKey(), "projectCount", g.getValue().size(),
                        "totalBudget", sum, "threshold", limit, "exceed", sum > limit,
                        "projects", g.getValue().stream().map(AiOntologyObjectDO::getName).collect(Collectors.toList())));
            }
            answer = "检测到 " + items.size() + " 组疑似化整为零的同类采购，合计金额与必须招标限额的对比见明细（R07）。";
        } else if ("NOTICE_DAYS".equals(handler)) {
            for (AiOntologyObjectDO n : ctx.byType.getOrDefault("notice", Collections.emptyList())) {
                double actual = pn(n, "notice_days"), required = pn(n, "required_days");
                items.add(mapOf("noticeNo", ps(n, "notice_no"), "projectNo", ps(n, "project_no"),
                        "noticeDays", actual, "requiredDays", required, "compliant", actual >= required,
                        "publishTime", ps(n, "publish_time"), "deadline", ps(n, "deadline")));
            }
            answer = "共核查 " + items.size() + " 条公告；按采购方式适用不同法定下限，"
                    + items.stream().filter(x -> Boolean.FALSE.equals(x.get("compliant"))).count() + " 条不满足（R09）。";
        } else if ("COMPLAINT_FLOW".equals(handler)) {
            for (AiOntologyObjectDO c : ctx.byType.getOrDefault("complaint", Collections.emptyList())) {
                items.add(mapOf("complaintNo", ps(c, "complaint_no"), "projectNo", ps(c, "project_no"),
                        "priorObjection", pb(c, "prior_objection"), "handleResult", ps(c, "handle_result"),
                        "handleDays", pn(c, "handle_days"), "compliant", pb(c, "prior_objection")));
            }
            answer = "共核查 " + items.size() + " 条投诉，"
                    + items.stream().filter(x -> Boolean.FALSE.equals(x.get("compliant"))).count()
                    + " 条未履行质疑前置程序（R20，94 号令第十条）。";
        } else if ("PROJECT_CHAIN".equals(handler)) {
            AiOntologyObjectDO target = pickProject(ctx, keyword);
            if (target == null) {
                answer = "未找到匹配的项目，请从项目下拉框选择。";
            } else {
                Map<String, Object> chain = projectChain(ontologyId, target.getId());
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> stages = (List<Map<String, Object>>) chain.get("stages");
                items.addAll(stages);
                answer = "项目「" + target.getName() + "」全链路共 " + chain.get("nodeCount")
                        + " 个关联对象、" + chain.get("linkCount") + " 条关系，按 14 环节展开如下（CQ11）。";
            }
        } else if ("BIDDER_FREQ".equals(handler)) {
            Map<String, Long> freq = new HashMap<>();
            for (AiOntologyObjectDO d : ctx.byType.getOrDefault("bid_doc", Collections.emptyList())) {
                String uscc = ps(d, "bidder_uscc");
                if (!uscc.isEmpty()) freq.merge(uscc, 1L, Long::sum);
            }
            for (AiOntologyObjectDO b : ctx.byType.getOrDefault("bidder", Collections.emptyList())) {
                long n = freq.getOrDefault(ps(b, "uscc"), 0L);
                long clueHit = clues.stream().filter(c -> {
                    String names = c.getObjectNames() == null ? "" : c.getObjectNames();
                    return names.contains(b.getName());
                }).count();
                double anomaly = Math.min(100, n * 12 + clueHit * 18);
                items.add(mapOf("bidder", b.getName(), "uscc", ps(b, "uscc"), "bidCount", n,
                        "clueCount", clueHit, "anomaly", anomaly, "creditStatus", ps(b, "credit_status")));
            }
            items.sort((a, b) -> Double.compare(((Number) b.get("anomaly")).doubleValue(),
                    ((Number) a.get("anomaly")).doubleValue()));
            answer = "按「关联投标次数 + 命中线索数」计算异常度，共 " + items.size()
                    + " 家主体，结果已按异常度降序排列（CQ12）。";
        } else {
            answer = "该能力问题暂未配置回答处理器。";
        }
        return mapOf("cqCode", cqCode, "question", cq.getQuestion(), "handler", handler,
                "answer", answer, "items", items, "total", items.size());
    }

    @Override
    public Map<String, Object> projectChain(Long ontologyId, Long projectId) {
        scenePermissionService.requireAccess(ontologyId);
        Ctx ctx = load(ontologyId);
        AiOntologyObjectDO project = projectId == null ? null : ctx.byId.get(projectId);
        if (project == null) {
            // 未指定项目或项目不存在时，默认取当前场景的项目；场景下没有项目对象则展示整个场景的对象证据链
            project = pickProject(ctx, null);
        }
        if (project == null) {
            return buildSceneChain(ontologyId, ctx);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        String pno = ps(project, "project_no");
        Set<Long> related = new LinkedHashSet<>();
        related.add(project.getId());
        List<Map<String, Object>> links = new ArrayList<>();
        // 一跳：与项目直接相连
        for (AiOntologyLinkDO l : ctx.allLinks) {
            if (Objects.equals(l.getSourceObjectId(), project.getId()) || Objects.equals(l.getTargetObjectId(), project.getId())) {
                Long other = Objects.equals(l.getSourceObjectId(), project.getId()) ? l.getTargetObjectId() : l.getSourceObjectId();
                related.add(other);
                addLinkView(ctx, l, links);
            }
        }
        // 二跳：经标段、公告、投诉等再扩展一层，覆盖投标/评标/合同等链条
        Set<Long> frontier = new LinkedHashSet<>(related);
        for (Long mid : frontier) {
            for (AiOntologyLinkDO l : ctx.allLinks) {
                if (!Objects.equals(l.getSourceObjectId(), mid) && !Objects.equals(l.getTargetObjectId(), mid)) continue;
                Long other = Objects.equals(l.getSourceObjectId(), mid) ? l.getTargetObjectId() : l.getSourceObjectId();
                if (related.add(other)) addLinkView(ctx, l, links);
            }
        }
        // 按项目编号兜底补充（保证金、支付等只带 project_no 的对象）
        if (!pno.isEmpty()) {
            for (AiOntologyObjectDO o : ctx.all) {
                if (pno.equals(ps(o, "project_no")) || pno.equals(ps(o, "lot_no"))) related.add(o.getId());
            }
        }
        List<Map<String, Object>> stages = new ArrayList<>();
        for (int i = 0; i < STAGES.length; i++) {
            String stageName = STAGES[i][0], type = STAGES[i][1];
            List<Map<String, Object>> objs = new ArrayList<>();
            for (Long id : related) {
                AiOntologyObjectDO o = ctx.byId.get(id);
                if (o == null || !type.equals(ctx.typeOf.get(id))) continue;
                if (!pno.isEmpty() && !ps(o, "project_no").isEmpty()
                        && !pno.equals(ps(o, "project_no"))) continue;
                objs.add(objectToMap(o, ctx.typeOf.get(id)));
            }
            stages.add(mapOf("index", i + 1, "name", stageName, "type", type, "count", objs.size(), "objects", objs));
        }
        List<Map<String, Object>> actors = new ArrayList<>();
        for (Long id : related) {
            if (ACTOR_TYPES.contains(ctx.typeOf.get(id))) {
                actors.add(objectToMap(ctx.byId.get(id), ctx.typeOf.get(id)));
            }
        }
        r.put("sceneMode", false);
        r.put("project", objectToMap(project, "project"));
        r.put("projectNo", pno);
        r.put("stages", stages);
        r.put("actors", actors);
        r.put("nodeCount", related.size());
        r.put("linkCount", links.size());
        r.put("links", links);
        return r;
    }

    /**
     * 场景级证据链：当前场景没有「项目」对象时（如财务监督的票据链路），
     * 以场景内全部对象与关系自动组织环节视图，无需用户选择项目。
     */
    private Map<String, Object> buildSceneChain(Long ontologyId, Ctx ctx) {
        Map<String, Object> r = new LinkedHashMap<>();
        AiOntologyDO onto = ontologyMapper.selectById(ontologyId);
        // 对象类型 → 属性定义（用于给对象生成中文标签）
        Map<Long, List<AiOntologyPropertyDO>> propsByType = new HashMap<>();
        for (AiOntologyPropertyDO p : propertyMapper.selectListByOntologyId(ontologyId)) {
            propsByType.computeIfAbsent(p.getObjectTypeId(), k -> new ArrayList<>()).add(p);
        }
        propsByType.values().forEach(list -> list.sort((a, b) -> Integer.compare(
                a.getSort() == null ? 0 : a.getSort(), b.getSort() == null ? 0 : b.getSort())));
        List<Map<String, Object>> stages = new ArrayList<>();
        int index = 1;
        for (String type : orderTypesForSceneChain(ctx)) {
            List<AiOntologyObjectDO> objs = ctx.byType.getOrDefault(type, Collections.emptyList());
            if (objs.isEmpty()) continue;
            Long typeId = ctx.typeIdByCode.get(type);
            List<Map<String, Object>> views = new ArrayList<>();
            for (AiOntologyObjectDO o : objs) {
                Map<String, Object> view = new LinkedHashMap<>(objectToMap(o, type));
                view.put("tags", buildObjectTags(o, propsByType.getOrDefault(typeId, Collections.emptyList())));
                views.add(view);
            }
            stages.add(mapOf("index", index++, "name", ctx.typeNameByCode.getOrDefault(type, type),
                    "type", type, "count", views.size(), "objects", views));
        }
        List<Map<String, Object>> links = new ArrayList<>();
        for (AiOntologyLinkDO l : ctx.allLinks) {
            addLinkView(ctx, l, links);
        }
        r.put("sceneMode", true);
        r.put("sceneName", onto != null && onto.getName() != null ? onto.getName() : "当前场景");
        r.put("sceneDescription", onto != null ? onto.getDescription() : null);
        r.put("project", null);
        r.put("projectNo", "");
        r.put("stages", stages);
        r.put("actors", Collections.emptyList());
        r.put("nodeCount", ctx.all.size());
        r.put("linkCount", links.size());
        r.put("links", links);
        return r;
    }

    /** 按「被引用类型 → 引用类型」的拓扑顺序排列对象类型，形成基础档案到业务单据的证据链 */
    private List<String> orderTypesForSceneChain(Ctx ctx) {
        Set<String> nodes = new LinkedHashSet<>();
        for (Map.Entry<String, List<AiOntologyObjectDO>> e : ctx.byType.entrySet()) {
            if (!e.getValue().isEmpty()) nodes.add(e.getKey());
        }
        Map<String, Set<String>> adj = new HashMap<>();
        Map<String, Integer> indeg = new HashMap<>();
        for (String n : nodes) indeg.put(n, 0);
        for (AiOntologyLinkDO l : ctx.allLinks) {
            String s = ctx.typeOf.get(l.getSourceObjectId()), t = ctx.typeOf.get(l.getTargetObjectId());
            if (s == null || t == null || s.equals(t) || !nodes.contains(s) || !nodes.contains(t)) continue;
            if (adj.computeIfAbsent(t, k -> new LinkedHashSet<>()).add(s)) indeg.merge(s, 1, Integer::sum);
        }
        PriorityQueue<String> q = new PriorityQueue<>(Comparator.comparingInt(
                x -> ctx.typeOrder.getOrDefault(x, Integer.MAX_VALUE)));
        for (String n : nodes) {
            if (indeg.getOrDefault(n, 0) == 0) q.add(n);
        }
        List<String> order = new ArrayList<>();
        while (!q.isEmpty()) {
            String cur = q.poll();
            order.add(cur);
            for (String next : adj.getOrDefault(cur, Collections.emptySet())) {
                int d = indeg.merge(next, -1, Integer::sum);
                if (d == 0) q.add(next);
            }
        }
        for (String n : nodes) {
            if (!order.contains(n)) order.add(n);
        }
        return order;
    }

    private List<Map<String, Object>> buildObjectTags(AiOntologyObjectDO o, List<AiOntologyPropertyDO> defs) {
        List<Map<String, Object>> tags = new ArrayList<>();
        if (defs == null || defs.isEmpty()) return tags;
        Map<String, Object> props = p(o);
        for (AiOntologyPropertyDO def : defs) {
            if (tags.size() >= 5) break;
            String code = def.getCode();
            if (code == null || "ID".equalsIgnoreCase(code) || code.toUpperCase().endsWith("ID")) continue;
            String label = def.getName() == null ? code : def.getName();
            // 外键类标识字段不作为展示标签
            if (label.endsWith("标识")) continue;
            Object v = props.get(code);
            if (v == null || String.valueOf(v).isEmpty()) continue;
            String sv = String.valueOf(v);
            if (sv.length() > 26) sv = sv.substring(0, 26) + "…";
            tags.add(mapOf("label", label, "value", sv));
        }
        return tags;
    }

    @Override
    public List<Map<String, Object>> projectRanking(Long ontologyId) {
        SceneAccess access = scenePermissionService.requireAccess(ontologyId);
        Ctx ctx = load(ontologyId);
        List<AiOntologyClueDO> clues = scenePermissionService.filterClues(access,
                clueMapper.selectListByOntologyId(ontologyId));
        return projectRankingInternal(ctx, clues);
    }

    private List<Map<String, Object>> projectRankingInternal(Ctx ctx, List<AiOntologyClueDO> clues) {
        Map<String, List<AiOntologyClueDO>> byProject = clues.stream()
                .filter(x -> x.getProjectNo() != null && !x.getProjectNo().isEmpty())
                .collect(Collectors.groupingBy(AiOntologyClueDO::getProjectNo));
        List<Map<String, Object>> r = new ArrayList<>();
        for (AiOntologyObjectDO p : ctx.byType.getOrDefault("project", Collections.emptyList())) {
            String pno = ps(p, "project_no");
            List<AiOntologyClueDO> cs = byProject.getOrDefault(pno, Collections.emptyList());
            long high = cs.stream().filter(c -> "高".equals(severityOf(c))).count();
            r.add(mapOf("projectId", p.getId(), "projectNo", pno, "name", p.getName(),
                    "budgetAmount", pn(p, "budget_amount"), "procurementMethod", ps(p, "procurement_method"),
                    "clueCount", cs.size(), "highCount", high,
                    "rules", cs.stream().map(AiOntologyClueDO::getRuleCode).distinct().collect(Collectors.toList())));
        }
        r.sort((a, b) -> Long.compare(((Number) b.get("clueCount")).longValue(),
                ((Number) a.get("clueCount")).longValue()));
        return r;
    }

    @Override
    public List<Map<String, Object>> projectOptions(Long ontologyId) {
        scenePermissionService.requireAccess(ontologyId);
        Ctx ctx = load(ontologyId);
        return ctx.byType.getOrDefault("project", Collections.emptyList()).stream()
                .map(p -> mapOf("id", p.getId(), "code", ps(p, "project_no"), "name", p.getName()))
                .collect(Collectors.toList());
    }

    // ==================== 配置化规则引擎 ====================

    /** 一条规则命中结果 */
    private static class Hit {
        String projectNo = "";
        String groupValue = "";
        String summary = "";
        final List<Long> objectIds = new ArrayList<>();
        final List<String> objectNames = new ArrayList<>();
        final List<Map<String, Object>> items = new ArrayList<>();
        final Set<String> fields = new LinkedHashSet<>();
    }

    /** 一次性载入的图上下文 */
    private static class Ctx {
        List<AiOntologyObjectDO> all = new ArrayList<>();
        List<AiOntologyLinkDO> allLinks = new ArrayList<>();
        Map<Long, AiOntologyObjectDO> byId = new HashMap<>();
        Map<Long, String> typeOf = new HashMap<>();
        Map<String, List<AiOntologyObjectDO>> byType = new HashMap<>();
        Map<String, Long> typeIdByCode = new HashMap<>();
        Map<Long, String> typeCodeById = new HashMap<>();
        Map<String, String> typeNameByCode = new HashMap<>();
        Map<String, Integer> typeOrder = new HashMap<>();
        Map<String, Long> linkIdByCode = new HashMap<>();
        Map<Long, String> linkNameById = new HashMap<>();
        Map<Long, List<AiOntologyLinkDO>> linksByType = new HashMap<>();
    }

    private Ctx load(Long ontologyId) {
        Ctx ctx = new Ctx();
        Map<Long, String> codeById = new HashMap<>();
        int typeIdx = 0;
        for (AiOntologyObjectTypeDO t : objectTypeMapper.selectListByOntologyId(ontologyId)) {
            ctx.typeIdByCode.put(t.getCode(), t.getId());
            ctx.typeCodeById.put(t.getId(), t.getCode());
            ctx.typeNameByCode.put(t.getCode(), t.getName());
            ctx.typeOrder.put(t.getCode(), typeIdx++);
            codeById.put(t.getId(), t.getCode());
        }
        ctx.all = objectMapper.selectListByOntologyId(ontologyId, 10000);
        for (AiOntologyObjectDO o : ctx.all) {
            ctx.byId.put(o.getId(), o);
            String type = codeById.getOrDefault(o.getObjectTypeId(), "unknown");
            ctx.typeOf.put(o.getId(), type);
            ctx.byType.computeIfAbsent(type, k -> new ArrayList<>()).add(o);
        }
        for (AiOntologyLinkTypeDO t : linkTypeMapper.selectListByOntologyId(ontologyId)) {
            ctx.linkIdByCode.put(t.getCode(), t.getId());
            ctx.linkNameById.put(t.getId(), t.getName());
        }
        ctx.allLinks = linkMapper.selectListByOntologyId(ontologyId);
        for (AiOntologyLinkDO l : ctx.allLinks) {
            ctx.linksByType.computeIfAbsent(l.getLinkTypeId(), k -> new ArrayList<>()).add(l);
        }
        return ctx;
    }

    private List<Hit> evaluate(AiOntologyRuleDO rule, Ctx ctx) {
        JSONObject e = JSONUtil.parseObj(rule.getExpression());
        String op = str(e, "op", "");
        switch (op) {
            case "DUP_IN_SCOPE": return dupInScope(e, ctx);
            case "ARITH_SERIES": return arithSeries(e, ctx);
            case "SUM_EXCEED": return sumExceed(e, ctx);
            case "FLAG": return flag(e, ctx);
            case "NUM_COMPARE": return numCompare(e, ctx);
            case "FIELD_NOT_EQUAL": return fieldNotEqual(e, ctx);
            case "RELATION_EXISTS": return relationExists(e, ctx);
            case "DATE_WITHIN": return dateWithin(e, ctx);
            case "LEVEL_BELOW": return levelBelow(e, ctx);
            default: return Collections.emptyList();
        }
    }

    /** R01/R02/R03/R05：同范围内按字段值聚集，且来自不同主体 */
    private List<Hit> dupInScope(JSONObject e, Ctx ctx) {
        String type = str(e, "type", "");
        String scope = str(e, "scope", "");
        String distinctBy = str(e, "distinctBy", "");
        int minCount = integer(e, "minCount", 2);
        List<String> skip = array(e, "skipValues");
        List<String> fields = new ArrayList<>();
        if (e.get("groupBy") != null) fields.add(String.valueOf(e.get("groupBy")));
        fields.addAll(array(e, "groupByAny"));
        List<String> evFields = array(e, "evidence");
        List<AiOntologyObjectDO> list = ctx.byType.getOrDefault(type, Collections.emptyList());
        // 同一组对象只产出一条线索，多个命中字段合并进证据链
        Map<String, Hit> merged = new LinkedHashMap<>();
        for (String field : fields) {
            Map<String, List<AiOntologyObjectDO>> groups = new LinkedHashMap<>();
            for (AiOntologyObjectDO o : list) {
                String scopeVal = scope.isEmpty() ? "*" : ps(o, scope);
                String val = ps(o, field);
                if (val.isEmpty() || skip.contains(val)) continue;
                groups.computeIfAbsent(scopeVal + "\u0001" + val, k -> new ArrayList<>()).add(o);
            }
            for (Map.Entry<String, List<AiOntologyObjectDO>> g : groups.entrySet()) {
                List<AiOntologyObjectDO> objs = g.getValue();
                Set<String> distinct = new HashSet<>();
                for (AiOntologyObjectDO o : objs) {
                    distinct.add(distinctBy.isEmpty() ? String.valueOf(o.getId()) : ps(o, distinctBy));
                }
                if (distinct.size() < minCount) continue;
                String key = idsKey(objs);
                Hit hit = merged.computeIfAbsent(key, k -> newHit(objs, ctx, evFields));
                hit.fields.add(field + " = " + ps(objs.get(0), field));
                if (hit.groupValue.isEmpty()) hit.groupValue = ps(objs.get(0), field);
                hit.summary = "发现 " + objs.size() + " 个对象在「" + field + "」上取值相同（" + ps(objs.get(0), field) + "）";
            }
        }
        return new ArrayList<>(merged.values());
    }

    /** R04：同范围报价呈等差或等比规律 */
    private List<Hit> arithSeries(JSONObject e, Ctx ctx) {
        String type = str(e, "type", ""), scope = str(e, "scope", "");
        String valueField = str(e, "valueField", "");
        int minCount = integer(e, "minCount", 3);
        List<String> evFields = array(e, "evidence");
        List<Hit> hits = new ArrayList<>();
        for (List<AiOntologyObjectDO> group : groupBy(ctx.byType.getOrDefault(type, Collections.emptyList()), scope).values()) {
            List<AiOntologyObjectDO> objs = group.stream()
                    .filter(o -> !Double.isNaN(pn(o, valueField)))
                    .sorted(Comparator.comparingDouble(o -> pn(o, valueField)))
                    .collect(Collectors.toList());
            if (objs.size() < minCount) continue;
            List<Double> diffs = new ArrayList<>(), ratios = new ArrayList<>();
            for (int i = 1; i < objs.size(); i++) {
                double a = pn(objs.get(i - 1), valueField), b = pn(objs.get(i), valueField);
                diffs.add(b - a);
                ratios.add(a == 0 ? 0 : b / a);
            }
            boolean arith = allClose(diffs), geom = allClose(ratios);
            if (!arith && !geom) continue;
            Hit hit = newHit(objs, ctx, evFields);
            hit.groupValue = arith ? "等差 " + diffs.get(0) : "等比 " + String.format("%.4f", ratios.get(0));
            hit.summary = "投标报价呈" + (arith ? "固定差值" : "固定比例") + "规律：" + objs.stream()
                    .map(o -> String.valueOf((long) pn(o, valueField))).collect(Collectors.joining(" / "));
            hit.fields.add(valueField + " 规律性差异");
            hits.add(hit);
        }
        return hits;
    }

    /** R07：同类项目短期拆分、合计超限额 */
    private List<Hit> sumExceed(JSONObject e, Ctx ctx) {
        String type = str(e, "type", ""), groupBy = str(e, "groupBy", "");
        String sumField = str(e, "sumField", ""), thresholdField = str(e, "thresholdField", "");
        String dateField = str(e, "dateField", "");
        int minCount = integer(e, "minCount", 2), window = integer(e, "windowDays", 90);
        List<String> evFields = array(e, "evidence");
        List<Hit> hits = new ArrayList<>();
        for (Map.Entry<String, List<AiOntologyObjectDO>> g
                : groupBy(ctx.byType.getOrDefault(type, Collections.emptyList()), groupBy).entrySet()) {
            if (g.getKey().isEmpty() || g.getValue().size() < minCount) continue;
            double sum = g.getValue().stream().mapToDouble(o -> pn(o, sumField)).sum();
            double limit = pn(g.getValue().get(0), thresholdField);
            List<String> dates = g.getValue().stream().map(o -> ps(o, dateField)).filter(x -> !x.isEmpty())
                    .sorted().collect(Collectors.toList());
            boolean within = dates.size() < 2 || daysBetween(dates.get(0), dates.get(dates.size() - 1)) <= window;
            if (Double.isNaN(limit) || sum <= limit || !within) continue;
            Hit hit = newHit(g.getValue(), ctx, evFields);
            hit.groupValue = g.getKey();
            hit.summary = "同一归并组 " + g.getValue().size() + " 个项目合计 " + (long) sum
                    + " 元，超过必须招标限额 " + (long) limit + " 元，且发布时间在 " + window + " 天内";
            hit.fields.add(sumField + " 合计 / " + thresholdField);
            hits.add(hit);
        }
        return hits;
    }

    /** R06/R08/R20：布尔标记命中 */
    private List<Hit> flag(JSONObject e, Ctx ctx) {
        String type = str(e, "type", ""), field = str(e, "field", "");
        String whenField = str(e, "whenField", ""), unlessField = str(e, "unlessField", "");
        boolean expect = bool(e, "expect", false), whenValue = bool(e, "whenValue", false);
        boolean unlessValue = bool(e, "unlessValue", false);
        List<String> evFields = array(e, "evidence");
        List<Hit> hits = new ArrayList<>();
        for (AiOntologyObjectDO o : ctx.byType.getOrDefault(type, Collections.emptyList())) {
            if (!whenField.isEmpty() && pb(o, whenField) != whenValue) continue;
            if (!unlessField.isEmpty() && pb(o, unlessField) == unlessValue) continue;
            if (pb(o, field) != expect) continue;
            Hit hit = newHit(Collections.singletonList(o), ctx, evFields);
            hit.summary = "对象「" + o.getName() + "」的 " + field + " = " + expect;
            hit.fields.add(field + " = " + expect);
            hits.add(hit);
        }
        return hits;
    }

    /** R09/R16/R17/R19：数值阈值或同实例两属性比较 */
    private List<Hit> numCompare(JSONObject e, Ctx ctx) {
        String type = str(e, "type", ""), left = str(e, "left", ""), cmp = str(e, "cmp", ">");
        String rightField = str(e, "rightField", "");
        double constant = num(e, "right", Double.NaN);
        List<String> evFields = array(e, "evidence");
        List<Hit> hits = new ArrayList<>();
        for (AiOntologyObjectDO o : ctx.byType.getOrDefault(type, Collections.emptyList())) {
            double a = pn(o, left);
            double b = rightField.isEmpty() ? constant : pn(o, rightField);
            if (Double.isNaN(a) || Double.isNaN(b) || !compare(a, b, cmp)) continue;
            Hit hit = newHit(Collections.singletonList(o), ctx, evFields);
            hit.groupValue = left + " " + cmp + " " + (rightField.isEmpty() ? b : rightField);
            hit.summary = "「" + o.getName() + "」" + left + " = " + fmt(a) + "，"
                    + (rightField.isEmpty() ? "阈值" : rightField) + " = " + fmt(b) + "，满足 " + left + " " + cmp + " 阈值";
            hit.fields.add(left + " / " + (rightField.isEmpty() ? "常量阈值" : rightField));
            hits.add(hit);
        }
        return hits;
    }

    /** R12/R13/R14：两个属性应相等却不等 */
    private List<Hit> fieldNotEqual(JSONObject e, Ctx ctx) {
        String type = str(e, "type", ""), left = str(e, "left", ""), right = str(e, "right", "");
        String unlessField = str(e, "unlessField", "");
        boolean requireBoth = bool(e, "requireBoth", false), unlessValue = bool(e, "unlessValue", false);
        List<String> evFields = array(e, "evidence");
        List<Hit> hits = new ArrayList<>();
        for (AiOntologyObjectDO o : ctx.byType.getOrDefault(type, Collections.emptyList())) {
            String a = ps(o, left), b = ps(o, right);
            if (requireBoth && (a.isEmpty() || b.isEmpty())) continue;
            if (valueEquals(a, b)) continue;
            if (!unlessField.isEmpty() && pb(o, unlessField) == unlessValue) continue;
            Hit hit = newHit(Collections.singletonList(o), ctx, evFields);
            hit.groupValue = left + " ≠ " + right;
            hit.summary = "「" + o.getName() + "」" + left + "（" + a + "）与 " + right + "（" + b + "）不一致";
            hit.fields.add(left + " ≠ " + right);
            hits.add(hit);
        }
        return hits;
    }

    /** R10/R11：指定关系存在即命中 */
    private List<Hit> relationExists(JSONObject e, Ctx ctx) {
        String link = str(e, "link", "");
        List<String> evFields = array(e, "evidence");
        Long lid = ctx.linkIdByCode.get(link);
        List<Hit> hits = new ArrayList<>();
        if (lid == null) return hits;
        for (AiOntologyLinkDO l : ctx.linksByType.getOrDefault(lid, Collections.emptyList())) {
            AiOntologyObjectDO a = ctx.byId.get(l.getSourceObjectId());
            AiOntologyObjectDO b = ctx.byId.get(l.getTargetObjectId());
            if (a == null || b == null) continue;
            Hit hit = newHit(Arrays.asList(a, b), ctx, evFields);
            hit.groupValue = link;
            hit.summary = "「" + a.getName() + "」与「" + b.getName() + "」存在「"
                    + ctx.linkNameById.get(lid) + "」关系";
            hit.fields.add("关系 " + link);
            hits.add(hit);
        }
        return hits;
    }

    /** R15：某时点落在关联主体的信用记录有效期内 */
    private List<Hit> dateWithin(JSONObject e, Ctx ctx) {
        String type = str(e, "type", ""), dateField = str(e, "dateField", "");
        String keyField = str(e, "keyField", "");
        JSONObject join = e.getJSONObject("join");
        List<String> evFields = array(e, "evidence");
        String joinType = str(join, "type", "credential"), rightKey = str(join, "rightKey", "uscc");
        String fromField = str(join, "fromField", "valid_from"), toField = str(join, "toField", "valid_until");
        JSONObject filter = join.getJSONObject("filter");
        List<Hit> hits = new ArrayList<>();
        for (AiOntologyObjectDO o : ctx.byType.getOrDefault(type, Collections.emptyList())) {
            String date = ps(o, dateField), key = ps(o, keyField);
            if (date.isEmpty() || key.isEmpty()) continue;
            for (AiOntologyObjectDO j : ctx.byType.getOrDefault(joinType, Collections.emptyList())) {
                if (!key.equals(ps(j, rightKey))) continue;
                boolean filterOk = true;
                if (filter != null) {
                    for (String fk : filter.keySet()) {
                        if (!String.valueOf(filter.get(fk)).equals(ps(j, fk))) { filterOk = false; break; }
                    }
                }
                if (!filterOk) continue;
                String from = ps(j, fromField), to = ps(j, toField);
                if (from.isEmpty() || to.isEmpty() || date.compareTo(from) < 0 || date.compareTo(to) > 0) continue;
                Hit hit = newHit(Arrays.asList(o, j), ctx, evFields);
                hit.groupValue = key;
                hit.summary = "「" + ps(o, "winner_name") + "」在 " + date + " 中标，处于 " + from + " ~ " + to
                        + " 的「" + ps(j, "credit_type") + "」有效期内";
                hit.fields.add(dateField + " ∈ [" + fromField + ", " + toField + "]");
                hits.add(hit);
            }
        }
        return hits;
    }

    /** R18：中标人资质等级低于标段要求 */
    private List<Hit> levelBelow(JSONObject e, Ctx ctx) {
        String type = str(e, "type", ""), levelField = str(e, "levelField", "");
        JSONObject join = e.getJSONObject("join");
        String joinType = str(join, "type", "lot"), rightKey = str(join, "rightKey", "lot_no");
        String requiredField = str(join, "requiredField", "required_level");
        List<String> evFields = array(e, "evidence");
        List<Hit> hits = new ArrayList<>();
        for (AiOntologyObjectDO o : ctx.byType.getOrDefault(type, Collections.emptyList())) {
            String key = ps(o, rightKey);
            for (AiOntologyObjectDO j : ctx.byType.getOrDefault(joinType, Collections.emptyList())) {
                if (!key.equals(ps(j, rightKey))) continue;
                int actual = levelRank(ps(o, levelField)), required = levelRank(ps(j, requiredField));
                if (actual < 0 || required < 0 || actual >= required) continue;
                Hit hit = newHit(Arrays.asList(o, j), ctx, evFields);
                hit.groupValue = key;
                hit.summary = "「" + ps(o, "winner_name") + "」资质 " + ps(o, levelField)
                        + " 低于标段 " + key + " 要求的 " + ps(j, requiredField);
                hit.fields.add(levelField + " < " + requiredField);
                hits.add(hit);
            }
        }
        return hits;
    }

    /** 线索落库（按指纹幂等），并同步生成图谱节点与 has_clue 关系 */
    private int persistClue(Long ontologyId, AiOntologyRuleDO rule, Hit hit, Ctx ctx) {
        List<Long> ids = hit.objectIds.stream().sorted().collect(Collectors.toList());
        String fp = md5(rule.getRuleCode() + "|" + ids + "|" + hit.groupValue);
        AiOntologyClueDO clue = clueMapper.selectByFingerprint(ontologyId, fp);
        int created = 0;
        if (clue == null) {
            clue = new AiOntologyClueDO();
            clue.setOntologyId(ontologyId);
            clue.setFingerprint(fp);
            clue.setCheckStatus("PENDING");
            clue.setSource("RULE");
            String sev = rule.getRiskLevel() == null || rule.getRiskLevel().isEmpty() ? "中" : rule.getRiskLevel();
            clue.setSeverity(sev);
            clue.setClueNo("");
            created = 1;
        }
        AiOntologyObjectDO project = findProject(ctx, hit.projectNo);
        clue.setRuleId(rule.getId());
        clue.setRuleCode(rule.getRuleCode());
        clue.setRuleName(rule.getName());
        clue.setCategory(rule.getCategory());
        clue.setRiskLevel(rule.getRiskLevel());
        clue.setLegalBasis(rule.getLegalBasis());
        clue.setSuggestion(rule.getSuggestion());
        clue.setProjectNo(hit.projectNo);
        clue.setProjectName(project == null ? "" : project.getName());
        clue.setProjectId(project == null ? null : project.getId());
        clue.setObjectIds(JSONUtil.toJsonStr(ids));
        clue.setObjectNames(JSONUtil.toJsonStr(hit.objectNames));
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("summary", hit.summary);
        evidence.put("groupValue", hit.groupValue);
        evidence.put("fields", new ArrayList<>(hit.fields));
        evidence.put("items", hit.items);
        clue.setEvidence(JSONUtil.toJsonStr(evidence));
        if (clue.getId() == null) {
            clueMapper.insert(clue);
            String no = generateClueNo(ontologyId, clue.getId(), clue.getCreateTime());
            AiOntologyClueDO upd = new AiOntologyClueDO();
            upd.setId(clue.getId());
            upd.setClueNo(no);
            clueMapper.updateById(upd);
            clue.setClueNo(no);
        } else {
            if (clue.getClueNo() == null || clue.getClueNo().isEmpty()) {
                clue.setClueNo(generateClueNo(ontologyId, clue.getId(), clue.getCreateTime()));
            }
            if (clue.getSeverity() == null || clue.getSeverity().isEmpty()) {
                clue.setSeverity(clue.getRiskLevel() == null || clue.getRiskLevel().isEmpty() ? "中" : clue.getRiskLevel());
            }
            clueMapper.updateById(clue);
        }
        syncClueGraph(ctx, clue);
        return created;
    }

    /** 线索同步为实例节点，便于既有「图谱探索」页直接看到风险节点 */
    private void syncClueGraph(Ctx ctx, AiOntologyClueDO clue) {
        Long typeId = ctx.typeIdByCode.get("clue"), linkId = ctx.linkIdByCode.get("has_clue");
        if (typeId == null) return;
        String clueNo = "CL-" + clue.getFingerprint().substring(0, 12).toUpperCase();
        AiOntologyObjectDO exist = objectMapper.selectOne(new LambdaQueryWrapperX<AiOntologyObjectDO>()
                .eq(AiOntologyObjectDO::getOntologyId, clue.getOntologyId())
                .eq(AiOntologyObjectDO::getCode, clueNo)
                .last("LIMIT 1"));
        Long clueObjectId;
        if (exist == null) {
            AiOntologyObjectDO o = new AiOntologyObjectDO();
            o.setOntologyId(clue.getOntologyId());
            o.setObjectTypeId(typeId);
            o.setCode(clueNo);
            o.setName(clue.getRuleCode() + " " + clue.getRuleName());
            Map<String, Object> props = new LinkedHashMap<>();
            props.put("clue_no", clueNo);
            props.put("rule_code", clue.getRuleCode());
            props.put("risk_level", clue.getRiskLevel());
            props.put("project_no", clue.getProjectNo());
            props.put("status", clue.getCheckStatus());
            o.setProperties(props);
            o.setSource("AI");
            o.setStatus(0);
            objectMapper.insert(o);
            clueObjectId = o.getId();
        } else {
            clueObjectId = exist.getId();
        }
        if (linkId == null || clue.getProjectId() == null || clueObjectId == null) return;
        if (linkMapper.selectByTriple(linkId, clue.getProjectId(), clueObjectId) != null) return;
        AiOntologyLinkDO l = new AiOntologyLinkDO();
        l.setOntologyId(clue.getOntologyId());
        l.setLinkTypeId(linkId);
        l.setSourceObjectId(clue.getProjectId());
        l.setTargetObjectId(clueObjectId);
        linkMapper.insert(l);
    }

    // ==================== 工具方法 ====================

    private Hit newHit(List<AiOntologyObjectDO> objs, Ctx ctx, List<String> evFields) {
        Hit hit = new Hit();
        String pno = "";
        for (AiOntologyObjectDO o : objs) {
            hit.objectIds.add(o.getId());
            hit.objectNames.add(o.getName());
            if (pno.isEmpty()) pno = ps(o, "project_no");
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("object", o.getName());
            item.put("code", o.getCode());
            for (String f : evFields) {
                Object v = p(o).get(f);
                item.put(f, v == null ? "" : v);
            }
            hit.items.add(item);
        }
        hit.projectNo = pno;
        return hit;
    }

    private AiOntologyObjectDO findProject(Ctx ctx, String projectNo) {
        if (projectNo == null || projectNo.isEmpty()) return null;
        for (AiOntologyObjectDO p : ctx.byType.getOrDefault("project", Collections.emptyList())) {
            if (projectNo.equals(ps(p, "project_no")) || projectNo.equals(p.getCode())) return p;
        }
        return null;
    }

    private AiOntologyObjectDO pickProject(Ctx ctx, String keyword) {
        List<AiOntologyObjectDO> ps = ctx.byType.getOrDefault("project", Collections.emptyList());
        if (keyword != null && !keyword.isEmpty()) {
            for (AiOntologyObjectDO p : ps) {
                if (p.getName().contains(keyword) || ps(p, "project_no").contains(keyword)) return p;
            }
        }
        return ps.isEmpty() ? null : ps.get(0);
    }

    private void addLinkView(Ctx ctx, AiOntologyLinkDO l, List<Map<String, Object>> out) {
        AiOntologyObjectDO a = ctx.byId.get(l.getSourceObjectId()), b = ctx.byId.get(l.getTargetObjectId());
        if (a == null || b == null) return;
        out.add(mapOf("source", a.getName(), "target", b.getName(),
                "relation", ctx.linkNameById.getOrDefault(l.getLinkTypeId(), "")));
    }

    private Map<String, Object> objectToMap(AiOntologyObjectDO o, String type) {
        if (o == null) return Collections.emptyMap();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", o.getId());
        m.put("name", o.getName());
        m.put("code", o.getCode());
        m.put("type", type);
        m.put("properties", p(o));
        return m;
    }

    private Map<String, Object> clueToMap(AiOntologyClueDO c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId());
        m.put("clueNo", c.getClueNo());
        m.put("severity", severityOf(c));
        m.put("assignee", c.getAssignee());
        m.put("assigneeName", c.getAssigneeName());
        m.put("assigneeDeptId", c.getAssigneeDeptId());
        m.put("assigneeDept", c.getAssigneeDept());
        m.put("dueTime", timestamp(c.getDueTime()));
        m.put("source", c.getSource());
        m.put("disposalType", c.getDisposalType());
        m.put("archiveTime", timestamp(c.getArchiveTime()));
        m.put("checkUser", c.getCheckUser());
        m.put("statusLabel", statusLabel(normalizeStatus(c.getCheckStatus())));
        m.put("overdue", isOverdue(c, LocalDateTime.now()));
        m.put("ruleCode", c.getRuleCode());
        m.put("ruleName", c.getRuleName());
        m.put("category", c.getCategory());
        m.put("riskLevel", c.getRiskLevel());
        m.put("legalBasis", c.getLegalBasis());
        m.put("suggestion", c.getSuggestion());
        m.put("projectNo", c.getProjectNo());
        m.put("projectName", c.getProjectName());
        m.put("checkStatus", c.getCheckStatus());
        m.put("checkRemark", c.getCheckRemark());
        m.put("checkTime", c.getCheckTime());
        m.put("createTime", c.getCreateTime());
        m.put("evidence", c.getEvidence());
        m.put("summary", summaryOf(c.getEvidence()));
        m.put("objectNames", parseArr(c.getObjectNames()));
        return m;
    }

    private String summaryOf(String evidence) {
        if (evidence == null || !JSONUtil.isTypeJSON(evidence)) return "";
        Object v = JSONUtil.parseObj(evidence).get("summary");
        return v == null ? "" : String.valueOf(v);
    }

    // ==================== 财务票据场景（能力问题）辅助方法 ====================

    /** 把财务票据线索的证据 items 展开为汉化表头可读的明细字段（仅保留证据中出现的字段） */
    private Map<String, Object> financeBillItem(AiOntologyClueDO c) {
        Map<String, Object> m = new LinkedHashMap<>();
        String billCode = "", billType = "", payTime = "", billTime = "", keeper = "", ztmc = "",
                buyer = "", toAcc = "", bank = "";
        Double payMoney = null;
        Boolean makePz = null, isDepose = null;
        try {
            JSONObject ev = JSONUtil.parseObj(c.getEvidence() == null ? "{}" : c.getEvidence());
            JSONArray arr = ev.getJSONArray("items");
            JSONObject it = arr != null && !arr.isEmpty() ? arr.getJSONObject(0) : null;
            if (it != null) {
                billCode = str(it, "BILLCODE", str(it, "object", ""));
                billType = str(it, "BILLTYPE", "");
                payTime = str(it, "PAYTIME", "");
                billTime = str(it, "BILLTIME", "");
                keeper = str(it, "KEEPER", "");
                ztmc = str(it, "ZTMC", "");
                buyer = str(it, "BUYER", "");
                toAcc = str(it, "TOACCNAME", "");
                bank = str(it, "BANKNAME", "");
                if (it.get("PAYMONEY") != null) {
                    try { payMoney = Double.parseDouble(String.valueOf(it.get("PAYMONEY"))); } catch (Exception ignore) { }
                }
                if (it.get("MAKEPZFLAG") != null) makePz = flagOf(it.get("MAKEPZFLAG"));
                if (it.get("ISDEPOSE") != null) isDepose = flagOf(it.get("ISDEPOSE"));
            }
        } catch (Exception ignore) { }
        if (billCode.isEmpty()) {
            try {
                JSONArray names = JSONUtil.parseArray(c.getObjectNames());
                if (names != null && !names.isEmpty()) billCode = String.valueOf(names.get(0));
            } catch (Exception ignore) { }
        }
        if (!billCode.isEmpty()) m.put("billCode", billCode);
        if (!billType.isEmpty()) m.put("billType", billType);
        if (payMoney != null) m.put("payMoney", payMoney);
        if (!payTime.isEmpty()) m.put("payTime", payTime);
        if (!billTime.isEmpty()) m.put("billTime", billTime);
        if (makePz != null) m.put("makePzFlag", makePz);
        if (isDepose != null) m.put("isDepose", isDepose);
        if (!keeper.isEmpty()) m.put("keeper", keeper);
        if (!ztmc.isEmpty()) m.put("ztmc", ztmc);
        if (!buyer.isEmpty()) m.put("buyer", buyer);
        if (!toAcc.isEmpty()) m.put("toAccName", toAcc);
        if (!bank.isEmpty()) m.put("bankName", bank);
        if (c.getRiskLevel() != null && !c.getRiskLevel().isEmpty()) m.put("riskLevel", c.getRiskLevel());
        if (c.getLegalBasis() != null && !c.getLegalBasis().isEmpty()) m.put("legalBasis", c.getLegalBasis());
        if (c.getCheckStatus() != null && !c.getCheckStatus().isEmpty()) m.put("checkStatus", c.getCheckStatus());
        return m;
    }

    private static Boolean flagOf(Object v) {
        if (v == null) return null;
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return ((Number) v).intValue() != 0;
        String s = String.valueOf(v).trim();
        return "1".equals(s) || "true".equalsIgnoreCase(s) || "是".equals(s);
    }

    private List<AiOntologyObjectDO> financeBills(Ctx ctx) {
        return ctx.byType.getOrDefault("dzfk_bill", Collections.emptyList());
    }

    private Map<String, List<AiOntologyObjectDO>> groupBills(Ctx ctx, String field) {
        Map<String, List<AiOntologyObjectDO>> r = new LinkedHashMap<>();
        for (AiOntologyObjectDO o : financeBills(ctx)) {
            String k = ps(o, field);
            if (k == null || k.trim().isEmpty()) k = "未填报";
            r.computeIfAbsent(k, x -> new ArrayList<>()).add(o);
        }
        return r;
    }

    private static double sumBill(List<AiOntologyObjectDO> list, String field) {
        double s = 0;
        for (AiOntologyObjectDO o : list) {
            double v = pn(o, field);
            if (!Double.isNaN(v)) s += v;
        }
        return s;
    }

    private static long countBillFlag(List<AiOntologyObjectDO> list, String field, boolean on) {
        long n = 0;
        for (AiOntologyObjectDO o : list) {
            double v = pn(o, field);
            if (!Double.isNaN(v) && (v != 0) == on) n++;
        }
        return n;
    }

    /** 线索涉及金额：优先取证据 items 中的 PAYMONEY，缺失时回查票据对象 */
    private double clueBillAmount(AiOntologyClueDO c, Ctx ctx) {
        double s = 0;
        boolean found = false;
        try {
            JSONObject ev = JSONUtil.parseObj(c.getEvidence() == null ? "{}" : c.getEvidence());
            JSONArray arr = ev.getJSONArray("items");
            if (arr != null) {
                for (int i = 0; i < arr.size(); i++) {
                    JSONObject it = arr.getJSONObject(i);
                    if (it != null && it.get("PAYMONEY") != null) {
                        try {
                            s += Double.parseDouble(String.valueOf(it.get("PAYMONEY")));
                            found = true;
                        } catch (Exception ignore) { }
                    }
                }
            }
        } catch (Exception ignore) { }
        if (found) return s;
        try {
            JSONArray names = JSONUtil.parseArray(c.getObjectNames());
            if (names != null) {
                for (int i = 0; i < names.size(); i++) {
                    String code = String.valueOf(names.get(i));
                    for (AiOntologyObjectDO b : financeBills(ctx)) {
                        if (code.equals(b.getName()) || code.equals(ps(b, "BILLCODE"))) {
                            double v = pn(b, "PAYMONEY");
                            if (!Double.isNaN(v)) s += v;
                        }
                    }
                }
            }
        } catch (Exception ignore) { }
        return s;
    }

    private static String statusLabel(String status) {
        if (status == null || status.isEmpty()) return "待分办";
        return STATUS_LABELS.getOrDefault(status, status);
    }

    private static String normalizeStatus(String status) {
        if (status == null || status.trim().isEmpty()) return "PENDING";
        return status.trim().toUpperCase(Locale.ROOT);
    }

    private String severityOf(AiOntologyClueDO c) {
        if (c == null) return "中";
        if (c.getSeverity() != null && !c.getSeverity().isEmpty()) return c.getSeverity();
        if (c.getRiskLevel() != null && !c.getRiskLevel().isEmpty()) return c.getRiskLevel();
        return "中";
    }

    private static String normalizeSeverityS(Object raw, String def) {
        String v = raw == null ? "" : String.valueOf(raw).trim();
        if ("高".equals(v) || "中".equals(v) || "低".equals(v)) return v;
        return def == null || def.isEmpty() ? "中" : def;
    }

    private static String normalizeSeverity(Object raw, String fallback) {
        String fb = normalizeSeverityS(fallback, "中");
        return normalizeSeverityS(raw, fb);
    }

    private static int slaDays(String severity) {
        if ("高".equals(severity)) return 7;
        if ("低".equals(severity)) return 30;
        return 15;
    }

    private static boolean isOverdue(AiOntologyClueDO c, LocalDateTime now) {
        if (c == null || c.getDueTime() == null) return false;
        if (END_STATUSES.contains(normalizeStatus(c.getCheckStatus()))) return false;
        return now.isAfter(c.getDueTime());
    }

    private static boolean isDueSoon(AiOntologyClueDO c, LocalDateTime now, int days) {
        if (c == null || c.getDueTime() == null) return false;
        if (END_STATUSES.contains(normalizeStatus(c.getCheckStatus()))) return false;
        return !now.isAfter(c.getDueTime()) && !c.getDueTime().isAfter(now.plusDays(days));
    }

    private static LocalDateTime parseTime(Object raw) {
        if (raw == null) return null;
        if (raw instanceof LocalDateTime) return (LocalDateTime) raw;
        String s = String.valueOf(raw).trim();
        if (s.isEmpty()) return null;
        try {
            if (s.length() == 10) {
                return LocalDate.parse(s).atTime(23, 59, 59);
            }
            s = s.replace('T', ' ');
            if (s.length() == 16) s = s + ":00";
            if (s.length() > 19) s = s.substring(0, 19);
            return LocalDateTime.parse(s, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        } catch (Exception ex) {
            throw new IllegalArgumentException("时间格式不正确（应为 yyyy-MM-dd HH:mm:ss 或 yyyy-MM-dd）：" + raw);
        }
    }

    private static String timestamp(LocalDateTime t) {
        return t == null ? null : t.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
    }

    private String generateClueNo(Long ontologyId, Long id, LocalDateTime createTime) {
        AiOntologyDO onto = ontologyId == null ? null : ontologyMapper.selectById(ontologyId);
        String code = onto != null && onto.getCode() != null && !onto.getCode().isEmpty()
                ? onto.getCode().toUpperCase(Locale.ROOT) : "CL";
        int year = createTime != null ? createTime.getYear() : LocalDateTime.now().getYear();
        return code + "-" + year + "-" + String.format("%04d", id == null ? 0 : id);
    }

    private Map<String, Object> actionToMap(AiOntologyClueActionDO a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.getId());
        m.put("action", a.getAction());
        m.put("actionLabel", a.getActionLabel());
        m.put("fromStatus", a.getFromStatus());
        m.put("toStatus", a.getToStatus());
        m.put("fromLabel", statusLabel(a.getFromStatus()));
        m.put("toLabel", statusLabel(a.getToStatus()));
        m.put("opinion", a.getOpinion());
        m.put("attachment", a.getAttachment());
        m.put("operatorId", a.getOperatorId());
        m.put("operator", a.getOperator());
        m.put("operatorName", a.getOperatorName());
        m.put("createTime", timestamp(a.getCreateTime()));
        return m;
    }

    private List<String> allowedActions(SceneAccess access, AiOntologyClueDO clue) {
        String st = normalizeStatus(clue.getCheckStatus());
        boolean handler = access.superAdmin || eqStr(clue.getAssignee(), access.username);
        List<String> acts = new ArrayList<>();
        switch (st) {
            case "PENDING":
                acts.add("DISTRIBUTE");
                break;
            case "ASSIGNED":
                acts.add("DISTRIBUTE");
                if (handler) {
                    acts.add("START");
                    acts.add("VERIFY");
                }
                break;
            case "CHECKING":
                if (handler) acts.add("VERIFY");
                break;
            case "CONFIRMED":
                if (handler) acts.add("DISPOSE");
                break;
            case "DISPOSED":
            case "DISMISSED":
                acts.add("CLOSE");
                break;
            case "CLOSED":
                acts.add("ARCHIVE");
                break;
            default:
                break;
        }
        return acts;
    }

    private void requireHandler(SceneAccess access, AiOntologyClueDO clue, String actionLabel) {
        if (access.superAdmin) return;
        if (eqStr(clue.getAssignee(), access.username)) return;
        throw new SceneAccessDeniedException("仅线索承办人可执行「" + actionLabel + "」操作");
    }

    private void writeAction(AiOntologyClueDO clue, String action, String from, String to,
                             String opinion, String attachment, SceneAccess access) {
        AiOntologyClueActionDO a = new AiOntologyClueActionDO();
        a.setOntologyId(clue.getOntologyId());
        a.setClueId(clue.getId());
        a.setAction(action);
        a.setActionLabel(ACTION_LABELS.getOrDefault(action, action));
        a.setFromStatus(from == null ? "" : from);
        a.setToStatus(to == null ? "" : to);
        a.setOpinion(limit(opinion == null ? "" : opinion, 990));
        a.setAttachment(limit(attachment == null ? "" : attachment, 490));
        a.setOperatorId(access.userId);
        a.setOperator(access.username == null ? "" : access.username);
        a.setOperatorName(access.nickname == null ? "" : access.nickname);
        clueActionMapper.insert(a);
    }

    private static String operatorName(SceneAccess access) {
        if (access == null) return "";
        return access.nickname != null && !access.nickname.isEmpty() ? access.nickname
                : (access.username == null ? "" : access.username);
    }

    private static Long currentTenantId() {
        Long id = TenantContextHolder.getTenantId();
        return id == null ? 1L : id;
    }

    private static boolean eqStr(String a, String b) {
        return a != null && !a.isEmpty() && a.equals(b);
    }

    private static boolean containsIgnoreCase(String s, String lowerKeyword) {
        return s != null && s.toLowerCase(Locale.ROOT).contains(lowerKeyword);
    }

    private static String limit(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static String rootMessage(Throwable e) {
        Throwable cur = e;
        while (cur.getCause() != null && cur.getCause() != cur) cur = cur.getCause();
        return cur.getMessage() == null ? cur.toString() : cur.getMessage();
    }

    private static Long longValObj(Object v) {
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) return null;
        try {
            return Long.valueOf(s);
        } catch (Exception ex) {
            return null;
        }
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    private static int intVal(JSONObject o, String k, int def) {
        Object v = o == null ? null : o.get(k);
        if (v instanceof Number) return ((Number) v).intValue();
        try {
            return v == null ? def : Integer.parseInt(String.valueOf(v));
        } catch (Exception ex) {
            return def;
        }
    }

    private static int ruleNo(String code) {
        if (code == null) return 99999;
        try {
            String digits = code.replaceAll("[^0-9]", "");
            return digits.isEmpty() ? 99999 : Integer.parseInt(digits);
        } catch (Exception ex) {
            return 99999;
        }
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private List<Map<String, Object>> countBy(List<AiOntologyClueDO> clues,
                                              java.util.function.Function<AiOntologyClueDO, String> keyFn) {
        Map<String, Long> m = clues.stream().filter(x -> keyFn.apply(x) != null)
                .collect(Collectors.groupingBy(keyFn, Collectors.counting()));
        return m.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                .map(x -> mapOf("name", x.getKey(), "value", x.getValue()))
                .collect(Collectors.toList());
    }

    private List<Map<String, Object>> topRuleStats(List<AiOntologyClueDO> clues) {
        Map<String, Long> m = clues.stream().collect(Collectors.groupingBy(AiOntologyClueDO::getRuleCode, Collectors.counting()));
        return m.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                .limit(8).map(x -> mapOf("name", x.getKey(), "value", x.getValue())).collect(Collectors.toList());
    }

    private static Map<String, List<AiOntologyObjectDO>> groupBy(List<AiOntologyObjectDO> list, String field) {
        Map<String, List<AiOntologyObjectDO>> r = new LinkedHashMap<>();
        for (AiOntologyObjectDO o : list) {
            r.computeIfAbsent(field.isEmpty() ? "*" : ps(o, field), k -> new ArrayList<>()).add(o);
        }
        return r;
    }

    private static String idsKey(List<AiOntologyObjectDO> objs) {
        return objs.stream().map(AiOntologyObjectDO::getId).sorted()
                .map(String::valueOf).collect(Collectors.joining(","));
    }

    private static boolean allClose(List<Double> vals) {
        if (vals.isEmpty()) return false;
        double base = vals.get(0);
        for (double v : vals) {
            if (Math.abs(v - base) > Math.max(1e-6, Math.abs(base) * 1e-6)) return false;
        }
        return true;
    }

    private static boolean compare(double a, double b, String cmp) {
        switch (cmp) {
            case "<": return a < b;
            case "<=": return a <= b;
            case ">": return a > b;
            case ">=": return a >= b;
            case "==": return a == b;
            default: return false;
        }
    }

    private static boolean valueEquals(String a, String b) {
        if (a.equals(b)) return true;
        try { return Double.compare(Double.parseDouble(a), Double.parseDouble(b)) == 0; }
        catch (Exception ex) { return false; }
    }

    private static int levelRank(String s) {
        switch (s) {
            case "一级": return 3;
            case "二级": return 2;
            case "三级": return 1;
            case "无": return 0;
            default: return -1;
        }
    }

    private static long daysBetween(String a, String b) {
        try {
            return (java.time.LocalDate.parse(b.substring(0, 10)).toEpochDay()
                    - java.time.LocalDate.parse(a.substring(0, 10)).toEpochDay());
        } catch (Exception ex) { return Long.MAX_VALUE; }
    }

    private static String fmt(double d) {
        return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d);
    }

    private static Map<String, Object> p(AiOntologyObjectDO o) {
        return o.getProperties() == null ? Collections.emptyMap() : o.getProperties();
    }

    private static String ps(AiOntologyObjectDO o, String k) {
        Object v = p(o).get(k);
        return v == null ? "" : String.valueOf(v);
    }

    private static double pn(AiOntologyObjectDO o, String k) {
        Object v = p(o).get(k);
        if (v == null) return Double.NaN;
        if (v instanceof Number) return ((Number) v).doubleValue();
        try { return Double.parseDouble(String.valueOf(v)); }
        catch (Exception ex) { return Double.NaN; }
    }

    private static boolean pb(AiOntologyObjectDO o, String k) {
        Object v = p(o).get(k);
        if (v == null) return false;
        if (v instanceof Boolean) return (Boolean) v;
        String s = String.valueOf(v);
        return "true".equalsIgnoreCase(s) || "1".equals(s);
    }

    private static String str(JSONObject e, String k, String def) {
        if (e == null) return def;
        Object v = e.get(k);
        return v == null ? def : String.valueOf(v);
    }

    private static int integer(JSONObject e, String k, int def) {
        Object v = e == null ? null : e.get(k);
        return v instanceof Number ? ((Number) v).intValue() : def;
    }

    private static double num(JSONObject e, String k, double def) {
        Object v = e == null ? null : e.get(k);
        return v instanceof Number ? ((Number) v).doubleValue() : def;
    }

    private static boolean bool(JSONObject e, String k, boolean def) {
        Object v = e == null ? null : e.get(k);
        if (v == null) return def;
        if (v instanceof Boolean) return (Boolean) v;
        return "true".equalsIgnoreCase(String.valueOf(v)) || "1".equals(String.valueOf(v));
    }

    private static List<String> array(JSONObject e, String k) {
        Object v = e == null ? null : e.get(k);
        List<String> r = new ArrayList<>();
        if (v instanceof JSONArray) {
            for (Object o : (JSONArray) v) r.add(String.valueOf(o));
        } else if (v != null) {
            r.add(String.valueOf(v));
        }
        return r;
    }

    private static int size(Ctx ctx, String type) {
        return ctx.byType.getOrDefault(type, Collections.emptyList()).size();
    }

    private static List<Object> parseArr(String s) {
        if (s == null || !JSONUtil.isTypeJSONArray(s)) return Collections.emptyList();
        return new ArrayList<>(JSONUtil.parseArray(s));
    }

    private static Map<String, Object> mapOf(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }

    private static String md5(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest(s.getBytes(StandardCharsets.UTF_8))) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception ex) {
            return Integer.toHexString(s.hashCode());
        }
    }

    // ==================== 可视化规则编辑器 ====================

    private static final Set<String> VALID_OPS = new HashSet<>(Arrays.asList(
            "DUP_IN_SCOPE", "ARITH_SERIES", "SUM_EXCEED", "FLAG", "NUM_COMPARE",
            "FIELD_NOT_EQUAL", "RELATION_EXISTS", "DATE_WITHIN", "LEVEL_BELOW"));

    private static Map<String, Object> sf(String key, String label, String kind, Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("label", label);
        m.put("kind", kind);
        m.put("required", false);
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }

    private static Map<String, Object> sop(String code, String label, String desc, List<Map<String, Object>> fields) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("label", label);
        m.put("description", desc);
        m.put("fields", fields);
        return m;
    }

    /** 9 类算子的可视化表单 schema（前端据此动态渲染，新增算子只需在此登记） */
    private static List<Map<String, Object>> operatorSchemas() {
        List<Map<String, Object>> ops = new ArrayList<>();
        ops.add(sop("DUP_IN_SCOPE", "同范围重复值聚集", "同一范围内按字段值分组，且来自不同主体即命中；用于串通投标、同源保证金等", Arrays.asList(
                sf("type", "对象类型", "type", "required", true),
                sf("scope", "分组范围字段", "field", "tip", "留空表示全库范围"),
                sf("groupBy", "聚集字段", "field", "tip", "单字段聚集"),
                sf("groupByAny", "聚集字段（多字段取并集）", "fields"),
                sf("distinctBy", "主体去重字段", "field"),
                sf("minCount", "最少不同主体数", "number", "default", 2),
                sf("skipValues", "忽略值（逗号分隔）", "values"),
                sf("evidence", "证据字段", "fields", "required", true))));
        ops.add(sop("ARITH_SERIES", "报价等差/等比规律", "同一范围内数值呈固定差值或固定比例即命中", Arrays.asList(
                sf("type", "对象类型", "type", "required", true),
                sf("scope", "分组范围字段", "field"),
                sf("valueField", "数值字段", "field", "required", true),
                sf("minCount", "最少对象数", "number", "default", 3),
                sf("evidence", "证据字段", "fields", "required", true))));
        ops.add(sop("SUM_EXCEED", "短期拆分合计超限", "同一归并组在窗口期内金额合计超过阈值字段即命中", Arrays.asList(
                sf("type", "对象类型", "type", "required", true),
                sf("groupBy", "归并字段", "field", "required", true),
                sf("sumField", "求和字段", "field", "required", true),
                sf("thresholdField", "阈值字段", "field", "required", true),
                sf("dateField", "日期字段", "field"),
                sf("minCount", "最少对象数", "number", "default", 2),
                sf("windowDays", "时间窗口（天）", "number", "default", 90),
                sf("evidence", "证据字段", "fields", "required", true))));
        ops.add(sop("FLAG", "布尔标记命中", "指定布尔字段等于期望值，可附加前置条件与豁免条件", Arrays.asList(
                sf("type", "对象类型", "type", "required", true),
                sf("field", "判定字段", "field", "required", true),
                sf("expect", "命中值", "bool", "default", true),
                sf("whenField", "前置条件字段", "field"),
                sf("whenValue", "前置条件值", "bool", "default", false),
                sf("unlessField", "豁免字段", "field"),
                sf("unlessValue", "豁免值", "bool", "default", false),
                sf("evidence", "证据字段", "fields", "required", true))));
        ops.add(sop("NUM_COMPARE", "数值阈值/属性比较", "左字段与常量或右字段做数值比较", Arrays.asList(
                sf("type", "对象类型", "type", "required", true),
                sf("left", "左字段", "field", "required", true),
                sf("cmp", "比较符", "select", "options", Arrays.asList(">", ">=", "<", "<=", "=="), "default", ">"),
                sf("rightField", "右字段（优先于常量）", "field"),
                sf("right", "常量阈值", "number"),
                sf("evidence", "证据字段", "fields", "required", true))));
        ops.add(sop("FIELD_NOT_EQUAL", "两字段应相等却不一致", "同一实例两个属性不一致即命中，支持豁免条件", Arrays.asList(
                sf("type", "对象类型", "type", "required", true),
                sf("left", "左字段", "field", "required", true),
                sf("right", "右字段", "field", "required", true),
                sf("unlessField", "豁免字段", "field"),
                sf("unlessValue", "豁免值", "bool", "default", false),
                sf("requireBoth", "要求两侧均有值", "bool", "default", false),
                sf("evidence", "证据字段", "fields", "required", true))));
        ops.add(sop("RELATION_EXISTS", "指定关系存在即命中", "按关系类型扫描三元组，存在即生成线索", Arrays.asList(
                sf("link", "关系类型", "link", "required", true),
                sf("evidence", "证据字段", "fields", "required", true))));
        ops.add(sop("DATE_WITHIN", "时点落在关联主体有效期内", "按 key 关联另一类对象，判定日期是否落在其有效期区间内", Arrays.asList(
                sf("type", "对象类型", "type", "required", true),
                sf("dateField", "时点字段", "field", "required", true),
                sf("keyField", "关联键字段", "field", "required", true),
                sf("joinType", "关联对象类型", "type", "target", "join.type", "default", "credential"),
                sf("joinRightKey", "关联对象键字段", "field", "target", "join.rightKey", "default", "uscc"),
                sf("joinFromField", "有效期起字段", "field", "target", "join.fromField", "default", "valid_from"),
                sf("joinToField", "有效期止字段", "field", "target", "join.toField", "default", "valid_until"),
                sf("joinFilter", "关联对象过滤条件（JSON）", "json", "target", "join.filter"),
                sf("evidence", "证据字段", "fields", "required", true))));
        ops.add(sop("LEVEL_BELOW", "资质等级低于要求", "按关联键比对资质等级（一级 > 二级 > 三级 > 无）", Arrays.asList(
                sf("type", "对象类型", "type", "required", true),
                sf("levelField", "资质等级字段", "field", "required", true),
                sf("joinType", "关联对象类型", "type", "target", "join.type", "default", "lot"),
                sf("joinRightKey", "关联键字段", "field", "target", "join.rightKey", "default", "lot_no"),
                sf("joinRequiredField", "要求等级字段", "field", "target", "join.requiredField", "default", "required_level"),
                sf("evidence", "证据字段", "fields", "required", true))));
        return ops;
    }

    @Override
    public Map<String, Object> ruleMeta(Long ontologyId) {
        scenePermissionService.requireAccess(ontologyId);
        Map<String, Object> meta = new LinkedHashMap<>();
        List<AiOntologyObjectTypeDO> types = objectTypeMapper.selectListByOntologyId(ontologyId);
        List<Map<String, Object>> typeList = new ArrayList<>();
        Map<String, List<Map<String, Object>>> props = new LinkedHashMap<>();
        for (AiOntologyObjectTypeDO t : types) {
            typeList.add(mapOf("id", t.getId(), "code", t.getCode(), "name", t.getName()));
            List<Map<String, Object>> fields = new ArrayList<>();
            for (AiOntologyPropertyDO p : propertyMapper.selectListByObjectTypeId(t.getId())) {
                fields.add(mapOf("code", p.getCode(), "name", p.getName(), "dataType", p.getDataType()));
            }
            props.put(t.getCode(), fields);
        }
        List<Map<String, Object>> linkTypes = linkTypeMapper.selectListByOntologyId(ontologyId).stream()
                .map(t -> mapOf("code", t.getCode(), "name", t.getName())).collect(Collectors.toList());
        List<String> categories = ruleMapper.selectListByOntologyId(ontologyId).stream()
                .map(AiOntologyRuleDO::getCategory).filter(Objects::nonNull).distinct().collect(Collectors.toList());
        meta.put("operators", operatorSchemas());
        meta.put("objectTypes", typeList);
        meta.put("properties", props);
        meta.put("linkTypes", linkTypes);
        meta.put("categories", categories);
        meta.put("riskLevels", Arrays.asList("高", "中", "低"));
        meta.put("ruleTypes", Arrays.asList("SUPERVISION", "CONSTRAINT"));
        AiOntologyDO ontology = ontologyMapper.selectById(ontologyId);
        meta.put("ontologyName", ontology == null ? null : ontology.getName());
        meta.put("ontologyCode", ontology == null ? null : ontology.getCode());
        meta.put("ontologyDomain", ontology == null ? null : ontology.getDomain());
        meta.put("ontologyDescription", ontology == null ? null : ontology.getDescription());
        return meta;
    }

    @Override
    public Map<String, Object> ruleSave(Map<String, Object> req) {
        scenePermissionService.requireSuperAdmin();
        Long ontologyId = req.get("ontologyId") == null ? 100L : Long.valueOf(String.valueOf(req.get("ontologyId")));
        String expression = normalizeExpression(req.get("expression"));
        JSONObject e = JSONUtil.parseObj(expression);
        String op = str(e, "op", "");
        if (!VALID_OPS.contains(op)) throw new IllegalArgumentException("不支持的算子：" + op);
        String type = str(e, "type", "");
        if (!type.isEmpty()) {
            boolean ok = objectTypeMapper.selectListByOntologyId(ontologyId).stream()
                    .anyMatch(t -> type.equals(t.getCode()));
            if (!ok) throw new IllegalArgumentException("对象类型不存在：" + type);
        }
        String link = str(e, "link", "");
        if (!link.isEmpty() && linkTypeMapper.selectListByOntologyId(ontologyId).stream()
                .noneMatch(t -> link.equals(t.getCode()))) {
            throw new IllegalArgumentException("关系类型不存在：" + link);
        }
        String code = req.get("ruleCode") == null ? "" : String.valueOf(req.get("ruleCode"));
        if (code.isEmpty()) {
            int max = ruleMapper.selectListByOntologyId(ontologyId).stream()
                    .map(AiOntologyRuleDO::getRuleCode)
                    .filter(c -> c != null && c.matches("R\\d+"))
                    .mapToInt(c -> Integer.parseInt(c.substring(1))).max().orElse(0);
            code = "R" + (max + 1);
        }
        AiOntologyRuleDO same = ruleMapper.selectByCode(ontologyId, code);
        Long id = req.get("id") == null ? null : Long.valueOf(String.valueOf(req.get("id")));
        if (same != null && !same.getId().equals(id)) throw new IllegalArgumentException("规则编号已存在：" + code);

        AiOntologyRuleDO rule = new AiOntologyRuleDO();
        rule.setId(id);
        rule.setOntologyId(ontologyId);
        rule.setRuleCode(code);
        rule.setName(req.get("name") == null ? "未命名规则" : String.valueOf(req.get("name")));
        rule.setCategory(req.get("category") == null ? null : String.valueOf(req.get("category")));
        rule.setLegalBasis(req.get("legalBasis") == null ? null : String.valueOf(req.get("legalBasis")));
        rule.setSuggestion(req.get("suggestion") == null ? null : String.valueOf(req.get("suggestion")));
        rule.setRiskLevel(req.get("riskLevel") == null ? "中" : String.valueOf(req.get("riskLevel")));
        rule.setEnabled(req.get("enabled") == null || Boolean.parseBoolean(String.valueOf(req.get("enabled"))));
        rule.setExpression(expression);
        rule.setRuleType("SUPERVISION");
        rule.setLevel("高".equals(rule.getRiskLevel()) ? "ERROR" : "WARN");
        rule.setDescription(req.get("description") == null ? "可视化规则编辑器维护" : String.valueOf(req.get("description")));
        if (id == null) {
            int maxSort = ruleMapper.selectListByOntologyId(ontologyId).stream()
                    .mapToInt(r -> r.getSort() == null ? 0 : r.getSort()).max().orElse(0);
            rule.setSort(maxSort + 1);
            rule.setHitCount(0);
            ruleMapper.insert(rule);
        } else {
            ruleMapper.updateById(rule);
        }
        return mapOf("id", rule.getId(), "ruleCode", code, "expression", expression);
    }

    @Override
    public Boolean ruleDelete(Long id) {
        scenePermissionService.requireSuperAdmin();
        AiOntologyRuleDO rule = ruleMapper.selectById(id);
        if (rule == null) throw new IllegalArgumentException("规则不存在：" + id);
        ruleMapper.deleteById(id);
        clueMapper.deletePhysicalByRule(rule.getOntologyId(), rule.getRuleCode());
        return true;
    }

    @Override
    public Map<String, Object> ruleDeleteBatch(List<Long> ids) {
        scenePermissionService.requireSuperAdmin();
        if (ids == null || ids.isEmpty()) throw new IllegalArgumentException("请选择要删除的规则");
        List<Long> deleted = new ArrayList<>();
        List<Map<String, Object>> failed = new ArrayList<>();
        for (Long id : new LinkedHashSet<>(ids)) {
            if (id == null) continue;
            try {
                ruleDelete(id);
                deleted.add(id);
            } catch (Exception ex) {
                failed.add(mapOf("id", id, "reason", ex.getMessage() == null ? "删除失败" : ex.getMessage()));
            }
        }
        return mapOf("deleted", deleted.size(), "deletedIds", deleted, "failed", failed);
    }

    @Override
    public Boolean ruleToggle(Long id, Boolean enabled) {
        scenePermissionService.requireSuperAdmin();
        AiOntologyRuleDO rule = new AiOntologyRuleDO();
        rule.setId(id);
        rule.setEnabled(Boolean.TRUE.equals(enabled));
        ruleMapper.updateById(rule);
        return true;
    }

    @Override
    public Map<String, Object> rulePreview(Long ontologyId, String expression) {
        scenePermissionService.requireAccess(ontologyId);
        String expr = normalizeExpression(expression);
        JSONObject e = JSONUtil.parseObj(expr);
        if (!VALID_OPS.contains(str(e, "op", ""))) throw new IllegalArgumentException("不支持的算子：" + str(e, "op", ""));
        AiOntologyRuleDO rule = new AiOntologyRuleDO();
        rule.setRuleCode("PREVIEW");
        rule.setExpression(expr);
        List<Hit> hits = evaluate(rule, load(ontologyId));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Hit h : hits.subList(0, Math.min(20, hits.size()))) {
            rows.add(mapOf("summary", h.summary, "projectNo", h.projectNo,
                    "groupValue", h.groupValue, "objectNames", new ArrayList<>(h.objectNames),
                    "fields", new ArrayList<>(h.fields)));
        }
        return mapOf("total", hits.size(), "rows", rows, "expression", expr);
    }

    private static String normalizeExpression(Object raw) {
        if (raw == null) throw new IllegalArgumentException("表达式不能为空");
        String s = raw instanceof String ? String.valueOf(raw) : JSONUtil.toJsonStr(raw);
        s = s.trim();
        if (s.isEmpty()) throw new IllegalArgumentException("表达式不能为空");
        if (!JSONUtil.isTypeJSONObject(s)) throw new IllegalArgumentException("表达式必须是 JSON 对象");
        return s;
    }
}
