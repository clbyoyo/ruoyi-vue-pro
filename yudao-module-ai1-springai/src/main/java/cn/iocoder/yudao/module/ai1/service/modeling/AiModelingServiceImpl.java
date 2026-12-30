package cn.iocoder.yudao.module.ai1.service.modeling;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import cn.iocoder.yudao.framework.security.core.LoginUser;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.ai1.dal.dataobject.modeling.AiModelingModelDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.modeling.AiModelingModelVersionDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.modeling.AiModelingPermDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.modeling.AiModelingSourceDO;
import cn.iocoder.yudao.module.ai1.dal.mysql.modeling.AiModelingModelMapper;
import cn.iocoder.yudao.module.ai1.dal.mysql.modeling.AiModelingModelVersionMapper;
import cn.iocoder.yudao.module.ai1.dal.mysql.modeling.AiModelingPermMapper;
import cn.iocoder.yudao.module.ai1.dal.mysql.modeling.AiModelingSourceMapper;
import cn.iocoder.yudao.module.ai1.service.ontology.AiOntologyDatasourceService;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.CellValue;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FormulaError;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.util.CellRangeAddress;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.sql.DataSource;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.sql.Types;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 可视化建模 Service 实现：模型管理、IR 校验/编译/预览/血缘/白皮书、注册数据源（Excel / REST）。
 *
 * @author yudao
 */
@Service
@Slf4j
public class AiModelingServiceImpl implements AiModelingService {

    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Za-z][A-Za-z0-9_\\-]{1,63}$");
    private static final Pattern UNSAFE_SQL = Pattern.compile("(?i)\\b(INSERT|UPDATE|DELETE|DROP|ALTER|TRUNCATE|GRANT|REVOKE|CREATE|REPLACE|MERGE|CALL|EXEC)\\b");
    private static final int MAX_INLINE_ROWS = 500;
    /** 行级权限条件中的变量占位符，如 ${userId} / ${deptId} / ${username} / ${nickname} / ${tenantId} */
    private static final Pattern ROW_FILTER_VAR = Pattern.compile("\\$\\{([A-Za-z0-9_]+)\\}");
    private static final Map<String, String> ROW_FILTER_OPS = new HashMap<>();
    static {
        ROW_FILTER_OPS.put("=", "="); ROW_FILTER_OPS.put("==", "="); ROW_FILTER_OPS.put("EQ", "=");
        ROW_FILTER_OPS.put("!=", "!="); ROW_FILTER_OPS.put("<>", "!="); ROW_FILTER_OPS.put("NE", "!=");
        ROW_FILTER_OPS.put(">", ">"); ROW_FILTER_OPS.put("GT", ">");
        ROW_FILTER_OPS.put(">=", ">="); ROW_FILTER_OPS.put("GTE", ">=");
        ROW_FILTER_OPS.put("<", "<"); ROW_FILTER_OPS.put("LT", "<");
        ROW_FILTER_OPS.put("<=", "<="); ROW_FILTER_OPS.put("LTE", "<=");
        ROW_FILTER_OPS.put("LIKE", "LIKE"); ROW_FILTER_OPS.put("NOT LIKE", "NOT LIKE"); ROW_FILTER_OPS.put("NOT_LIKE", "NOT LIKE");
        ROW_FILTER_OPS.put("IN", "IN"); ROW_FILTER_OPS.put("NOT IN", "NOT IN"); ROW_FILTER_OPS.put("NOT_IN", "NOT IN");
        ROW_FILTER_OPS.put("IS NULL", "IS NULL"); ROW_FILTER_OPS.put("IS_NULL", "IS NULL");
        ROW_FILTER_OPS.put("IS NOT NULL", "IS NOT NULL"); ROW_FILTER_OPS.put("IS_NOT_NULL", "IS NOT NULL");
        ROW_FILTER_OPS.put("BETWEEN", "BETWEEN");
    }
    private static final int MAX_ROW_FILTER_CONDS = 20;
    /** 运行中的数据预览任务：taskId -> 任务句柄，供「停止预览」强制取消 JDBC 查询 */
    private static final Map<String, PreviewTask> PREVIEW_TASKS = new java.util.concurrent.ConcurrentHashMap<>();
    /** 权限页数据源表清单缓存 TTL（5 分钟）：避免每次打开页面都远程查询全部库表 */
    private static final long PERM_TABLES_TTL_MS = 5 * 60 * 1000L;
    /** 表清单拉取失败时的短暂缓存 TTL（30 秒）：避免某个数据源连接超时导致每次刷新页面都等待 */
    private static final long PERM_TABLES_ERR_TTL_MS = 30 * 1000L;

    /** 权限页表清单缓存项：dsId -> 表清单（name/comment/key）或失败信息，过期后重新拉取 */
    private static final class PermTablesEntry {
        final long expireAt;
        final List<Map<String, Object>> tables;
        final String error;

        PermTablesEntry(long expireAt, List<Map<String, Object>> tables, String error) {
            this.expireAt = expireAt;
            this.tables = tables;
            this.error = error;
        }
    }

    /** 权限页表清单缓存（按数据源 id） */
    private final Map<Long, PermTablesEntry> permTablesCache = new java.util.concurrent.ConcurrentHashMap<>();
    /** 权限页并行拉取各数据源表清单的线程池（守护线程，避免阻塞应用退出） */
    private final java.util.concurrent.ExecutorService permTablesPool = java.util.concurrent.Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "perm-tables-loader");
        t.setDaemon(true);
        return t;
    });
    /** 正在后台刷新的数据源 id，避免缓存过期时并发重复拉取 */
    private final Set<Long> permTablesRefreshing = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** 拉取单个数据源的表清单并写入缓存（成功缓存 5 分钟；失败缓存 30 秒） */
    private List<Map<String, Object>> loadPermTables(Long dsId) {
        long now = System.currentTimeMillis();
        try {
            List<Map<String, Object>> ts = datasourceService.tables(dsId);
            List<Map<String, Object>> out = new ArrayList<>();
            for (Map<String, Object> t : ts) {
                String tn = str(t.get("name"));
                if (tn.isEmpty()) {
                    continue;
                }
                Map<String, Object> tm = new LinkedHashMap<>();
                tm.put("name", tn);
                // 不同数据源表注释字段不同：MySQL 等返回 remark，部分数据源返回 comment，后者兜底
                String comment = str(t.get("comment"));
                if (comment.isEmpty()) {
                    comment = str(t.get("remark"));
                }
                tm.put("comment", comment);
                tm.put("key", dsId + ":" + tn);
                out.add(tm);
            }
            List<Map<String, Object>> frozen = Collections.unmodifiableList(out);
            permTablesCache.put(dsId, new PermTablesEntry(now + PERM_TABLES_TTL_MS, frozen, null));
            return frozen;
        } catch (RuntimeException e) {
            String msg = e.getMessage() == null ? e.toString() : e.getMessage();
            permTablesCache.put(dsId, new PermTablesEntry(now + PERM_TABLES_ERR_TTL_MS, null, msg));
            throw e;
        }
    }

    /** 后台刷新某个数据源的表清单（stale-while-revalidate：先返回旧缓存，再异步更新） */
    private void refreshPermTablesAsync(Long dsId) {
        if (!permTablesRefreshing.add(dsId)) {
            return;
        }
        permTablesPool.submit(() -> {
            try {
                loadPermTables(dsId);
            } catch (Exception e) {
                // 后台刷新失败：保留旧表清单，同时把过期时间顺延 30 秒，避免每次请求都重复触发刷新
                PermTablesEntry old = permTablesCache.get(dsId);
                if (old != null && old.tables != null) {
                    permTablesCache.put(dsId, new PermTablesEntry(
                            System.currentTimeMillis() + PERM_TABLES_ERR_TTL_MS, old.tables, null));
                }
                log.warn("[permResources] 后台刷新数据源 {} 表清单失败：{}", dsId, e.getMessage());
            } finally {
                permTablesRefreshing.remove(dsId);
            }
        });
    }

    /** 拉取（或命中缓存）单个数据源的授权用表清单 */
    private List<Map<String, Object>> permTablesOf(Long dsId, boolean refresh) {
        long now = System.currentTimeMillis();
        PermTablesEntry hit = permTablesCache.get(dsId);
        if (!refresh && hit != null) {
            if (hit.tables != null) {
                // 有缓存立即返回（毫秒级）；已过期的缓存同时触发后台刷新，不阻塞页面
                if (hit.expireAt <= now) {
                    refreshPermTablesAsync(dsId);
                }
                return hit.tables;
            }
            if (hit.error != null) {
                // 失败结果在有效期内直接报错；过期后先返回错误并后台重试，避免页面反复阻塞等待连接超时
                if (hit.expireAt <= now) {
                    refreshPermTablesAsync(dsId);
                }
                throw new RuntimeException(hit.error);
            }
        }
        return loadPermTables(dsId);
    }

    /** 应用启动完成后后台预热权限页表清单缓存，首次打开页面也无需等待远程查表 */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void prewarmPermTables() {
        permTablesPool.submit(() -> {
            try {
                for (Map<String, Object> d : datasourceService.list()) {
                    Long dsId = AiModelingSqlCompiler.longVal(d.get("id"));
                    if (dsId == null || permTablesCache.containsKey(dsId)) {
                        continue;
                    }
                    try {
                        loadPermTables(dsId);
                    } catch (Exception e) {
                        log.warn("[permResources] 预热数据源 {} 表清单失败：{}", dsId, e.getMessage());
                    }
                }
            } catch (Exception e) {
                log.warn("[permResources] 预热表清单失败：{}", e.getMessage());
            }
        });
    }

    /** 数据预览任务句柄：记录当前连接与语句，支持从其它线程取消 */
    private static final class PreviewTask {
        final String taskId;
        volatile boolean cancelled;
        volatile Connection conn;
        volatile PreparedStatement ps;

        PreviewTask(String taskId) {
            this.taskId = taskId;
        }

        void cancel() {
            cancelled = true;
            try {
                PreparedStatement p = ps;
                if (p != null) {
                    p.cancel();
                }
            } catch (Exception e) {
                log.debug("[cancelPreview] Statement.cancel 失败 taskId={} err={}", taskId, e.getMessage());
            }
            try {
                Connection c = conn;
                if (c != null) {
                    c.close();
                }
            } catch (Exception ignore) {
                // ignore
            }
        }
    }

    @Resource
    private AiModelingModelMapper modelMapper;
    @Resource
    private AiModelingSourceMapper sourceMapper;
    @Resource
    private AiModelingModelVersionMapper versionMapper;
    @Resource
    private AiModelingPermMapper permMapper;
    @Resource
    private AiModelingSqlCompiler compiler;
    @Resource
    private AiOntologyDatasourceService datasourceService;
    @Resource
    private DataSource dataSource;
    @Resource
    private ObjectMapper objectMapper;

    private volatile JdbcTemplate jdbcTemplate;

    private JdbcTemplate jdbc() {
        if (jdbcTemplate == null) {
            synchronized (this) {
                if (jdbcTemplate == null) {
                    jdbcTemplate = new JdbcTemplate(dataSource);
                }
            }
        }
        return jdbcTemplate;
    }

    // ==================== 模型管理 ====================

    @Override
    public List<Map<String, Object>> listModels(String keyword, String status) {
        List<AiModelingModelDO> list = modelMapper.selectListByCondition(keyword, status);
        List<Map<String, Object>> out = new ArrayList<>();
        for (AiModelingModelDO m : list) {
            out.add(modelToMap(m, false));
        }
        return out;
    }

    @Override
    public Map<String, Object> getModel(Long id) {
        AiModelingModelDO m = requireModel(id);
        Map<String, Object> out = modelToMap(m, true);
        out.put("graph", parseGraph(m.getGraphJson()));
        out.put("publishedGraph", parseGraph(m.getPublishedGraphJson()));
        return out;
    }

    @Override
    public Map<String, Object> saveModel(Map<String, Object> req) {
        String name = str(req.get("name"));
        if (name.isEmpty()) {
            throw new IllegalArgumentException("模型名称不能为空");
        }
        if (name.length() > 120) {
            name = name.substring(0, 120);
        }
        String dialect = AiModelingSqlCompiler.normalizeDialect(str(req.get("dialect")));
        Map<String, Object> graph = graphFromReq(req);
        String graphJson = toJson(graph);
        String remark = str(req.get("remark"));
        // 线索思路：AI 建模输出的疑点线索思路详细说明；画布保存未传时保留已有值
        String clueThought = truncate(str(req.get("clueThought")).trim(), 4000);
        String modelType = str(req.get("modelType")).toUpperCase();
        String bizCategory = truncate(str(req.get("bizCategory")).trim(), 64);
        String topicCategory = truncate(str(req.get("topicCategory")).trim(), 64);
        Long datasourceId = AiModelingSqlCompiler.longVal(req.get("datasourceId"));
        Long id = AiModelingSqlCompiler.longVal(req.get("id"));
        String code = str(req.get("code"));
        if (id != null) {
            AiModelingModelDO exist = requireModel(id);
            if ("PUBLISHED".equals(exist.getStatus())) {
                throw new IllegalArgumentException("模型已发布，画布只读，请先复制为新草稿再修改");
            }
            if (code.isEmpty()) {
                code = exist.getCode();
            }
            validateCode(code);
            AiModelingModelDO byCode = modelMapper.selectByCode(code);
            if (byCode != null && !byCode.getId().equals(id)) {
                throw new IllegalArgumentException("模型编码已存在：" + code);
            }
            exist.setCode(code);
            exist.setName(name);
            exist.setDialect(dialect);
            exist.setDatasourceId(datasourceId);
            exist.setGraphJson(graphJson);
            if (!remark.isEmpty() || exist.getRemark() == null) {
                exist.setRemark(remark);
            }
            if (!clueThought.isEmpty()) {
                exist.setClueThought(clueThought);
            }
            // 建模类型：显式传入则更新，否则保留原值
            if ("AI".equals(modelType) || "MANUAL".equals(modelType)) {
                exist.setModelType(modelType);
            }
            // 分类：画布保存不会传这两个字段，仅在显式携带 key 时更新（允许清空为 ""）
            if (req.containsKey("bizCategory")) {
                exist.setBizCategory(bizCategory);
            }
            if (req.containsKey("topicCategory")) {
                exist.setTopicCategory(topicCategory);
            }
            modelMapper.updateById(exist);
            return getModel(id);
        }
        if (code.isEmpty()) {
            code = "mdl_" + Long.toString(System.currentTimeMillis(), 36);
        }
        validateCode(code);
        if (modelMapper.selectByCode(code) != null) {
            throw new IllegalArgumentException("模型编码已存在：" + code);
        }
        AiModelingModelDO m = new AiModelingModelDO();
        m.setCode(code);
        m.setName(name);
        m.setStatus("DRAFT");
        m.setVersion(1);
        m.setDialect(dialect);
        m.setDatasourceId(datasourceId);
        m.setGraphJson(graphJson);
        m.setRemark(remark);
        m.setModelType(resolveModelType(modelType, remark, clueThought));
        m.setBizCategory(bizCategory);
        m.setTopicCategory(topicCategory);
        m.setClueThought(clueThought.isEmpty() ? null : clueThought);
        modelMapper.insert(m);
        return getModel(m.getId());
    }

    @Override
    public Boolean deleteModel(Long id) {
        AiModelingModelDO m = requireModel(id);
        if ("PUBLISHED".equals(m.getStatus())) {
            // 已发布模型允许删除，但存在下游引用时拦截
            int refs = countDownstream(id);
            if (refs > 0) {
                throw new IllegalArgumentException("该模型已被 " + refs + " 个模型引用，不能删除");
            }
        }
        modelMapper.deleteById(id);
        return true;
    }

    @Override
    public Map<String, Object> copyModel(Long id) {
        AiModelingModelDO src = requireModel(id);
        String baseCode = src.getCode() + "_copy";
        if (baseCode.length() > 56) {
            baseCode = baseCode.substring(0, 56);
        }
        String code = baseCode;
        int i = 2;
        while (modelMapper.selectByCode(code) != null) {
            code = baseCode + "_" + i++;
        }
        AiModelingModelDO copy = new AiModelingModelDO();
        copy.setCode(code);
        copy.setName(truncate(src.getName() + " 副本", 120));
        copy.setStatus("DRAFT");
        copy.setVersion(src.getVersion() == null ? 1 : src.getVersion());
        copy.setDialect(src.getDialect());
        copy.setDatasourceId(src.getDatasourceId());
        String graph = src.getGraphJson();
        if ((graph == null || graph.isBlank()) && src.getPublishedGraphJson() != null) {
            graph = src.getPublishedGraphJson();
        }
        copy.setGraphJson(graph == null ? "{\"nodes\":[],\"edges\":[]}" : graph);
        copy.setRemark(src.getRemark());
        copy.setModelType(src.getModelType());
        copy.setBizCategory(src.getBizCategory());
        copy.setTopicCategory(src.getTopicCategory());
        copy.setClueThought(src.getClueThought());
        modelMapper.insert(copy);
        return getModel(copy.getId());
    }

    @Override
    public Map<String, Object> updateModelCategory(Long id, String bizCategory, String topicCategory) {
        if (id == null) {
            throw new IllegalArgumentException("模型编号不能为空");
        }
        AiModelingModelDO m = requireModel(id);
        m.setBizCategory(truncate(bizCategory == null ? "" : bizCategory.trim(), 64));
        m.setTopicCategory(truncate(topicCategory == null ? "" : topicCategory.trim(), 64));
        modelMapper.updateById(m);
        return getModel(id);
    }

    @Override
    public Map<String, Object> publishModel(Long id, String remark) {
        AiModelingModelDO m = requireModel(id);
        if ("PUBLISHED".equals(m.getStatus())) {
            throw new IllegalArgumentException("模型已发布，如需修改请复制为新草稿");
        }
        Map<String, Object> graph = parseGraph(m.getGraphJson());
        Map<String, Object> prepared = prepareGraph(graph, m.getDatasourceId());
        checkGraphPermission(prepared, m.getDatasourceId(), loadUserPerm());
        Map<String, Object> vr = compiler.validate(prepared);
        boolean ok = Boolean.TRUE.equals(vr.get("ok"));
        if (!ok) {
            List<Map<String, Object>> errors = AiModelingSqlCompiler.asMapList(vr.get("errors"));
            String first = errors.isEmpty() ? "未知校验错误" : str(errors.get(0).get("message"));
            throw new IllegalArgumentException("校验未通过，无法发布：" + first);
        }
        AiModelingSqlCompiler.CompileOutcome outcome = compileGraph(prepared, m.getDialect());
        if (!outcome.ok) {
            throw new IllegalArgumentException("编译未通过，无法发布：" + stripCode(outcome.errors.isEmpty() ? "未知编译错误" : outcome.errors.get(0)));
        }
        int newVersion = (m.getVersion() == null ? 0 : m.getVersion()) + 1;
        String snapRemark = remark == null ? "" : remark.trim();
        m.setPublishedGraphJson(m.getGraphJson());
        m.setStatus("PUBLISHED");
        m.setVersion(newVersion);
        m.setPublishedTime(LocalDateTime.now());
        if (!snapRemark.isEmpty()) {
            m.setRemark(truncate(snapRemark, 500));
        }
        modelMapper.updateById(m);

        // 发布即留版本快照（版本号 +1），供版本管理与回滚草稿
        AiModelingModelVersionDO ver = new AiModelingModelVersionDO();
        ver.setModelId(id);
        ver.setVersion(newVersion);
        ver.setGraphJson(m.getGraphJson());
        ver.setSqlText(outcome.sql);
        ver.setParamsJson(toJson(outcome.params));
        ver.setDialect(outcome.dialect);
        ver.setRemark(snapRemark);
        ver.setPublisher(currentUserName());
        versionMapper.insert(ver);
        return getModel(id);
    }

    @Override
    public Map<String, Object> unpublishModel(Long id) {
        AiModelingModelDO m = requireModel(id);
        if (!"PUBLISHED".equals(m.getStatus())) {
            throw new IllegalArgumentException("仅已发布模型支持取消发布");
        }
        int refs = countDownstream(id);
        if (refs > 0) {
            throw new IllegalArgumentException("该模型已被 " + refs + " 个下游模型引用，无法取消发布，请先解除下游引用");
        }
        // 回到草稿可继续编辑；清空发布快照与发布时间（历史版本快照保留在版本表中）
        LambdaUpdateWrapper<AiModelingModelDO> uw = new LambdaUpdateWrapper<AiModelingModelDO>()
                .eq(AiModelingModelDO::getId, id)
                .set(AiModelingModelDO::getStatus, "DRAFT")
                .set(AiModelingModelDO::getPublishedGraphJson, null)
                .set(AiModelingModelDO::getPublishedTime, null);
        modelMapper.update(null, uw);
        return getModel(id);
    }

    private String currentUserName() {
        try {
            LoginUser lu = SecurityFrameworkUtils.getLoginUser();
            if (lu != null) {
                String nick = SecurityFrameworkUtils.getLoginUserNickname();
                if (nick != null && !nick.isBlank()) {
                    return truncate(nick, 64);
                }
                if (lu.getId() != null) {
                    return String.valueOf(lu.getId());
                }
            }
        } catch (Exception ignore) {
            // ignore
        }
        return "";
    }

    @Override
    public List<Map<String, Object>> listModelVersions(Long modelId) {
        requireModel(modelId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (AiModelingModelVersionDO v : versionMapper.selectByModelId(modelId)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", v.getId());
            row.put("modelId", v.getModelId());
            row.put("version", v.getVersion());
            row.put("dialect", v.getDialect());
            row.put("remark", nvl(v.getRemark()));
            row.put("publisher", nvl(v.getPublisher()));
            row.put("sql", nvl(v.getSqlText()));
            row.put("params", parseJsonAnyList(v.getParamsJson()));
            row.put("createTime", fmt(v.getCreateTime()));
            row.put("nodeCount", AiModelingSqlCompiler.nodesOf(parseGraph(v.getGraphJson())).size());
            out.add(row);
        }
        return out;
    }

    @Override
    public Map<String, Object> rollbackModelVersion(Long modelId, Integer version) {
        AiModelingModelDO m = requireModel(modelId);
        if (version == null) {
            throw new IllegalArgumentException("版本号不能为空");
        }
        AiModelingModelVersionDO ver = versionMapper.selectByModelAndVersion(modelId, version);
        if (ver == null) {
            throw new IllegalArgumentException("历史版本不存在：v" + version);
        }
        String graphJson = ver.getGraphJson() == null ? "{\"nodes\":[],\"edges\":[]}" : ver.getGraphJson();
        if ("PUBLISHED".equals(m.getStatus())) {
            // 已发布模型：另建可编辑草稿，不影响已发布版本与下游引用
            String baseCode = m.getCode() + "_rb";
            if (baseCode.length() > 56) {
                baseCode = baseCode.substring(0, 56);
            }
            String code = baseCode;
            int i = 2;
            while (modelMapper.selectByCode(code) != null) {
                code = baseCode + "_" + i++;
            }
            AiModelingModelDO draft = new AiModelingModelDO();
            draft.setCode(code);
            draft.setName(truncate(m.getName() + " 回滚草稿 v" + version, 120));
            draft.setStatus("DRAFT");
            draft.setVersion(version);
            draft.setDialect(ver.getDialect() == null || ver.getDialect().isBlank() ? m.getDialect() : ver.getDialect());
            draft.setDatasourceId(m.getDatasourceId());
            draft.setGraphJson(graphJson);
            draft.setRemark("由 v" + version + " 快照回滚生成的草稿（不影响已发布版本）");
            modelMapper.insert(draft);
            return getModel(draft.getId());
        }
        // 草稿：直接以该版本快照覆盖当前草稿画布
        m.setGraphJson(graphJson);
        m.setVersion(version);
        if (ver.getDialect() != null && !ver.getDialect().isBlank()) {
            m.setDialect(ver.getDialect());
        }
        modelMapper.updateById(m);
        return getModel(modelId);
    }

    // ==================== 资源权限 ====================

    /** 校验角色存在且归属当前租户，避免跨租户读取/覆盖其他租户角色的权限 */
    private void assertRoleInCurrentTenant(Long roleId) {
        Long tenantId = cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder.getTenantId();
        List<Map<String, Object>> rows = jdbc().queryForList(
                "SELECT tenant_id FROM system_role WHERE id = ? AND deleted = 0", roleId);
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("角色不存在：" + roleId);
        }
        if (tenantId == null) {
            return;
        }
        Object roleTenant = rows.get(0).get("tenant_id");
        if (roleTenant != null && !String.valueOf(tenantId).equals(String.valueOf(roleTenant))) {
            throw new IllegalArgumentException("无权操作其他租户的角色：" + roleId);
        }
    }

    @Override
    public Map<String, Object> getPermissions(Long roleId) {
        if (roleId == null) {
            throw new IllegalArgumentException("角色编号不能为空");
        }
        assertRoleInCurrentTenant(roleId);
        List<Map<String, Object>> items = new ArrayList<>();
        for (AiModelingPermDO p : permMapper.selectByRoleId(roleId)) {
            Map<String, Object> it = new LinkedHashMap<>();
            it.put("resourceType", p.getResourceType());
            it.put("resourceKey", p.getResourceKey());
            it.put("resourceName", nvl(p.getResourceName()));
            it.put("rowFilter", nvl(p.getRowFilter()));
            items.add(it);
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("roleId", roleId);
        res.put("items", items);
        return res;
    }

    @Override
    public Map<String, Object> savePermissions(Map<String, Object> req) {
        Long roleId = AiModelingSqlCompiler.longVal(req.get("roleId"));
        if (roleId == null) {
            throw new IllegalArgumentException("角色编号不能为空");
        }
        assertRoleInCurrentTenant(roleId);
        List<Map<String, Object>> items = AiModelingSqlCompiler.asMapList(req.get("items"));
        List<Map<String, Object>> valid = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Map<String, Object> it : items) {
            String type = str(it.get("resourceType"));
            String key = str(it.get("resourceKey"));
            if (type.isEmpty() || key.isEmpty() || !seen.add(type + "|" + key)) {
                continue;
            }
            if (!Set.of("datasource", "table", "excel", "rest", "model").contains(type)) {
                throw new IllegalArgumentException("不支持的资源类型：" + type);
            }
            Map<String, Object> copy = new LinkedHashMap<>(it);
            boolean rowFilterType = "table".equals(type) || "excel".equals(type) || "model".equals(type);
            copy.put("rowFilter", rowFilterType ? normalizeRowFilter(type, it.get("rowFilter"), key) : "");
            valid.add(copy);
        }
        permMapper.deleteByRoleId(roleId);
        for (Map<String, Object> it : valid) {
            String type = str(it.get("resourceType"));
            String key = str(it.get("resourceKey"));
            AiModelingPermDO p = new AiModelingPermDO();
            p.setRoleId(roleId);
            p.setResourceType(type);
            p.setResourceKey(key.length() > 200 ? key.substring(0, 200) : key);
            p.setResourceName(truncate(str(it.get("resourceName")), 200));
            String rf = str(it.get("rowFilter"));
            p.setRowFilter(rf.isEmpty() ? null : truncate(rf, 4000));
            permMapper.insert(p);
        }
        return getPermissions(roleId);
    }

    @Override
    public Map<String, Object> permResources(boolean refresh) {
        Map<String, Object> res = new LinkedHashMap<>();
        // 角色：仅取当前租户下的角色，避免其他租户的“租户管理员”等角色重名混入
        List<Map<String, Object>> roles = new ArrayList<>();
        try {
            Long tenantId = cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder.getTenantId();
            List<Map<String, Object>> roleRows = tenantId == null
                    ? jdbc().queryForList("SELECT id, name, code FROM system_role WHERE deleted = 0 AND status = 0 ORDER BY id")
                    : jdbc().queryForList("SELECT id, name, code FROM system_role WHERE deleted = 0 AND status = 0 AND tenant_id = ? ORDER BY id", tenantId);
            for (Map<String, Object> r : roleRows) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", ((Number) r.get("id")).longValue());
                m.put("name", nvl(r.get("name")));
                m.put("code", nvl(r.get("code")));
                roles.add(m);
            }
        } catch (Exception e) {
            log.warn("[permResources] 查询角色失败：{}", e.getMessage());
        }
        res.put("roles", roles);
        // 数据库数据源 + 表：各数据源并行拉取表清单，命中缓存则毫秒级返回
        List<Map<String, Object>> datasources = new ArrayList<>();
        try {
            List<Map<String, Object>> dsList = datasourceService.list();
            List<java.util.concurrent.Future<List<Map<String, Object>>>> futures = new ArrayList<>();
            List<Long> dsIds = new ArrayList<>();
            for (Map<String, Object> d : dsList) {
                Long dsId = AiModelingSqlCompiler.longVal(d.get("id"));
                dsIds.add(dsId);
                futures.add(permTablesPool.submit(() -> permTablesOf(dsId, refresh)));
            }
            for (int i = 0; i < dsList.size(); i++) {
                Map<String, Object> d = dsList.get(i);
                Long dsId = dsIds.get(i);
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", dsId);
                item.put("name", nvl(d.get("name")));
                item.put("dbType", nvl(d.get("dbType")));
                item.put("dbName", nvl(d.get("dbName")));
                item.put("key", String.valueOf(dsId));
                List<Map<String, Object>> tables = new ArrayList<>();
                try {
                    tables = futures.get(i).get(20, java.util.concurrent.TimeUnit.SECONDS);
                } catch (java.util.concurrent.TimeoutException e) {
                    futures.get(i).cancel(true);
                    item.put("tablesError", "拉取表清单超时（20s），请稍后刷新重试");
                } catch (Exception e) {
                    Throwable cause = e.getCause() != null ? e.getCause() : e;
                    item.put("tablesError", "拉取表清单失败：" + cause.getMessage());
                }
                item.put("tables", tables);
                datasources.add(item);
            }
        } catch (Exception e) {
            log.warn("[permResources] 查询数据源失败：{}", e.getMessage());
        }
        res.put("datasources", datasources);
        // Excel / REST 注册数据源
        List<Map<String, Object>> excels = new ArrayList<>();
        List<Map<String, Object>> rests = new ArrayList<>();
        for (AiModelingSourceDO s : sourceMapper.selectList()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", s.getId());
            item.put("name", s.getName());
            item.put("rowCount", s.getRowCount() == null ? 0 : s.getRowCount());
            item.put("key", String.valueOf(s.getId()));
            if ("EXCEL".equalsIgnoreCase(s.getSourceType())) {
                excels.add(item);
            } else if ("REST".equalsIgnoreCase(s.getSourceType())) {
                rests.add(item);
            }
        }
        res.put("excels", excels);
        res.put("rests", rests);
        // 已发布模型
        List<Map<String, Object>> models = new ArrayList<>();
        for (AiModelingModelDO m : modelMapper.selectPublishedList()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", m.getId());
            item.put("name", m.getName());
            item.put("code", m.getCode());
            item.put("version", m.getVersion());
            item.put("key", String.valueOf(m.getId()));
            models.add(item);
        }
        res.put("models", models);
        return res;
    }

    /** 角色维度授权：数据源级授权 + 表/Excel/已发布模型的行级过滤条件 JSON（空串=显式授权且不限行） */
    private static class RoleGrant {
        final Set<String> datasourceKeys = new HashSet<>();
        /** 该角色已授权的所有资源 "type|key"，用于判断该角色是否对某资源放行全部行 */
        final Set<String> grantKeys = new HashSet<>();
        final Map<String, String> tableRowFilters = new HashMap<>();
        final Map<String, String> excelRowFilters = new HashMap<>();
        final Map<String, String> modelRowFilters = new HashMap<>();
    }

    /** 当前登录用户的资源权限上下文（一次请求只查一次库，编译期间复用） */
    private static class UserPerm {
        boolean anonymous;
        boolean superAdmin;
        boolean noRole;
        final Set<String> keys = new HashSet<>();
        final Map<Long, RoleGrant> roleGrants = new HashMap<>();
        final Map<String, Object> variables = new HashMap<>();
    }

    /** 加载当前登录用户的资源权限（含各角色行级规则），供编译 / 预览 / 血缘时注入过滤条件 */
    private UserPerm loadUserPerm() {
        UserPerm perm = new UserPerm();
        LoginUser lu = SecurityFrameworkUtils.getLoginUser();
        if (lu == null) {
            perm.anonymous = true;
            return perm;
        }
        Long userId = lu.getId();
        if (userId != null && userId == 1L) {
            perm.superAdmin = true;
            return perm;
        }
        List<Long> roleIds = new ArrayList<>();
        try {
            roleIds = jdbc().queryForList(
                    "SELECT role_id FROM system_user_role WHERE user_id = ? AND deleted = 0", Long.class, userId);
        } catch (Exception e) {
            log.warn("[loadUserPerm] 查询用户角色失败：{}", e.getMessage());
        }
        if (roleIds.isEmpty()) {
            perm.noRole = true;
            return perm;
        }
        perm.variables.putAll(loadUserVariables(userId, lu));
        for (AiModelingPermDO p : permMapper.selectByRoleIds(roleIds)) {
            String type = p.getResourceType() == null ? "" : p.getResourceType();
            String key = p.getResourceKey() == null ? "" : p.getResourceKey();
            if (type.isEmpty() || key.isEmpty()) {
                continue;
            }
            perm.keys.add(type + "|" + key);
            RoleGrant g = perm.roleGrants.computeIfAbsent(p.getRoleId(), k -> new RoleGrant());
            g.grantKeys.add(type + "|" + key);
            if ("datasource".equals(type)) {
                g.datasourceKeys.add(key);
            } else if ("table".equals(type)) {
                g.tableRowFilters.put(key, p.getRowFilter() == null ? "" : p.getRowFilter().trim());
            } else if ("excel".equals(type)) {
                g.excelRowFilters.put(key, p.getRowFilter() == null ? "" : p.getRowFilter().trim());
            } else if ("model".equals(type)) {
                g.modelRowFilters.put(key, p.getRowFilter() == null ? "" : p.getRowFilter().trim());
            }
        }
        return perm;
    }

    /** 行级权限变量：${userId}/${deptId}/${username}/${nickname}/${tenantId} */
    private Map<String, Object> loadUserVariables(Long userId, LoginUser lu) {
        Map<String, Object> vars = new HashMap<>();
        vars.put("userid", userId == null ? null : String.valueOf(userId));
        if (lu.getTenantId() != null) {
            vars.put("tenantid", String.valueOf(lu.getTenantId()));
        }
        try {
            List<Map<String, Object>> rows = jdbc().queryForList(
                    "SELECT username, nickname, dept_id, tenant_id FROM system_users WHERE id = ? AND deleted = 0", userId);
            if (!rows.isEmpty()) {
                Map<String, Object> u = rows.get(0);
                putVar(vars, "username", u.get("username"));
                putVar(vars, "nickname", u.get("nickname"));
                putVar(vars, "deptid", u.get("dept_id"));
                putVar(vars, "tenantid", u.get("tenant_id"));
            }
        } catch (Exception e) {
            log.warn("[loadUserVariables] 查询用户信息失败：{}", e.getMessage());
        }
        return vars;
    }

    private void putVar(Map<String, Object> vars, String k, Object v) {
        if (v != null && !String.valueOf(v).trim().isEmpty()) {
            vars.put(k, String.valueOf(v).trim());
        }
    }

    /**
     * 解析当前用户在某数据表上的行级规则列表（key = "数据源id:表名"）。
     * 返回空列表表示不作行级限制；多条规则之间由编译器按 OR（多角色并集）组合。
     * 优先级：同一角色对该表有显式表级授权时以表级配置为准（空条件=不限行）；否则数据源级授权=不限行。
     */
    private List<Map<String, Object>> rowRulesFor(UserPerm perm, String tableKey) {
        if (perm == null || perm.anonymous || perm.superAdmin || tableKey == null) {
            return Collections.emptyList();
        }
        // Excel 注册表 / 已发布模型：loader 传入 "excel:sourceId" / "model:modelId"
        if (tableKey.startsWith("excel:") || tableKey.startsWith("model:")) {
            int c = tableKey.indexOf(':');
            String type = tableKey.substring(0, c);
            String resKey = tableKey.substring(c + 1);
            if (resKey.isEmpty()) {
                return Collections.emptyList();
            }
            List<Map<String, Object>> rules = new ArrayList<>();
            for (RoleGrant g : perm.roleGrants.values()) {
                Map<String, String> rfMap = "excel".equals(type) ? g.excelRowFilters : g.modelRowFilters;
                if (rfMap.containsKey(resKey)) {
                    String rf = rfMap.get(resKey);
                    if (rf == null || rf.isBlank()) {
                        return Collections.emptyList();
                    }
                    Map<String, Object> rule = parseStoredRowFilter(rf, tableKey);
                    if (rule != null) {
                        rules.add(substituteRowRule(rule, perm.variables));
                    }
                } else if (g.grantKeys.contains(type + "|" + resKey)) {
                    // 该角色已授权但未配置行级条件：该角色可见全部行，多角色并集即不限行
                    return Collections.emptyList();
                }
            }
            return rules;
        }
        int idx = tableKey.indexOf(':');
        if (idx <= 0 || idx == tableKey.length() - 1) {
            return Collections.emptyList();
        }
        String dsId = tableKey.substring(0, idx);
        List<Map<String, Object>> rules = new ArrayList<>();
        for (RoleGrant g : perm.roleGrants.values()) {
            if (g.tableRowFilters.containsKey(tableKey)) {
                String rf = g.tableRowFilters.get(tableKey);
                if (rf == null || rf.isBlank()) {
                    return Collections.emptyList();
                }
                Map<String, Object> rule = parseStoredRowFilter(rf, tableKey);
                if (rule != null) {
                    rules.add(substituteRowRule(rule, perm.variables));
                }
            } else if (g.datasourceKeys.contains(dsId)) {
                return Collections.emptyList();
            }
        }
        return rules;
    }

    private Map<String, Object> parseStoredRowFilter(String json, String tableKey) {
        try {
            Map<String, Object> m = objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
            return m == null ? null : m;
        } catch (Exception e) {
            throw new IllegalArgumentException("行级权限配置格式错误（" + tableKey + "）：" + e.getMessage());
        }
    }

    /** 复制规则并把条件取值中的 ${变量} 替换为当前登录用户属性；变量无法解析时直接报错 */
    private Map<String, Object> substituteRowRule(Map<String, Object> rule, Map<String, Object> vars) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("logic", "OR".equalsIgnoreCase(str(rule.get("logic"))) ? "OR" : "AND");
        List<Map<String, Object>> conds = new ArrayList<>();
        for (Map<String, Object> c : AiModelingSqlCompiler.asMapList(rule.get("conditions"))) {
            Map<String, Object> nc = new LinkedHashMap<>();
            nc.put("field", str(c.get("field")));
            nc.put("op", str(c.get("op")));
            nc.put("value", substituteRowVars(str(c.get("value")), vars));
            conds.add(nc);
        }
        out.put("conditions", conds);
        return out;
    }

    private String substituteRowVars(String value, Map<String, Object> vars) {
        if (value == null || value.indexOf("${") < 0) {
            return value == null ? "" : value;
        }
        Matcher m = ROW_FILTER_VAR.matcher(value);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String name = m.group(1).toLowerCase(Locale.ROOT);
            Object v = vars == null ? null : vars.get(name);
            if (v == null || String.valueOf(v).isEmpty()) {
                throw new IllegalArgumentException("行级权限条件中的变量 ${" + m.group(1) + "} 无法解析：当前用户未配置该属性");
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(String.valueOf(v)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** 非超管按当前登录用户角色复查资源权限；拉取字段/预览/血缘/发布前调用 */
    private void checkGraphPermission(Map<String, Object> graph, Long fallbackDatasourceId, UserPerm perm) {
        if (perm == null || perm.anonymous || perm.superAdmin) {
            return;
        }
        if (perm.noRole) {
            throw new IllegalArgumentException("尚未获得该数据表的访问权限");
        }
        Set<String> keys = perm.keys;
        for (Map<String, Object> n : AiModelingSqlCompiler.nodesOf(graph)) {
            String type = str(n.get("type"));
            Map<String, Object> data = AiModelingSqlCompiler.asMap(n.get("data"));
            if (data == null) {
                data = Collections.emptyMap();
            }
            if ("table".equals(type)) {
                Long dsId = AiModelingSqlCompiler.longVal(data.get("datasourceId"));
                if (dsId == null) {
                    dsId = fallbackDatasourceId;
                }
                String tableName = str(data.get("tableName"));
                if (!keys.contains("table|" + dsId + ":" + tableName) && !keys.contains("datasource|" + dsId)) {
                    throw new IllegalArgumentException("尚未获得该数据表的访问权限：" + (tableName.isEmpty() ? "数据表" : tableName));
                }
            } else if ("excel".equals(type)) {
                Long sid = AiModelingSqlCompiler.longVal(data.get("sourceId"));
                if (!keys.contains("excel|" + sid)) {
                    throw new IllegalArgumentException("尚未获得该 Excel 注册表的访问权限：" + str(data.get("label")));
                }
            } else if ("rest".equals(type)) {
                Long sid = AiModelingSqlCompiler.longVal(data.get("sourceId"));
                if (!keys.contains("rest|" + sid)) {
                    throw new IllegalArgumentException("尚未获得该 REST 接口的访问权限：" + str(data.get("label")));
                }
            } else if ("model".equals(type)) {
                Long mid = AiModelingSqlCompiler.longVal(data.get("modelId"));
                if (!keys.contains("model|" + mid)) {
                    throw new IllegalArgumentException("尚未获得该已发布模型的访问权限：" + str(data.get("label")));
                }
            }
        }
    }

    /** 规整并校验保存的行级过滤条件：支持数据表 / Excel 注册表 / 已发布模型；字段必须真实存在 */
    private String normalizeRowFilter(String resourceType, Object raw, String tableKey) {
        if (raw == null) {
            return "";
        }
        Map<String, Object> m;
        if (raw instanceof Map) {
            m = AiModelingSqlCompiler.asMap(raw);
        } else {
            String text = str(raw).trim();
            if (text.isEmpty()) {
                return "";
            }
            try {
                m = objectMapper.readValue(text, new TypeReference<Map<String, Object>>() {
                });
            } catch (Exception e) {
                throw new IllegalArgumentException("行级权限条件格式不正确（" + tableKey + "）：需要 JSON 对象");
            }
        }
        if (m == null) {
            return "";
        }
        String logic = "OR".equalsIgnoreCase(str(m.get("logic"))) ? "OR" : "AND";
        List<Map<String, Object>> rawConds = AiModelingSqlCompiler.asMapList(m.get("conditions"));
        if (rawConds.isEmpty()) {
            return "";
        }
        if (rawConds.size() > MAX_ROW_FILTER_CONDS) {
            throw new IllegalArgumentException("行级权限条件最多支持 " + MAX_ROW_FILTER_CONDS + " 条");
        }
        List<Map<String, Object>> conds = new ArrayList<>();
        for (Map<String, Object> c : rawConds) {
            String field = str(c.get("field")).trim();
            if (field.isEmpty()) {
                throw new IllegalArgumentException("行级权限条件缺少字段名（" + tableKey + "）");
            }
            String opRaw = str(c.get("op")).trim().toUpperCase(Locale.ROOT);
            String op = ROW_FILTER_OPS.get(opRaw);
            if (op == null) {
                throw new IllegalArgumentException("行级权限条件运算符不支持：" + str(c.get("op")) + "（字段 " + field + "）");
            }
            String value = str(c.get("value")).trim();
            if (value.length() > 500) {
                throw new IllegalArgumentException("行级权限条件取值过长（字段 " + field + "，最多 500 字符）");
            }
            if (!"IS NULL".equals(op) && !"IS NOT NULL".equals(op) && value.isEmpty()) {
                throw new IllegalArgumentException("行级权限条件缺少取值：" + field);
            }
            if ("IN".equals(op) || "NOT IN".equals(op)) {
                boolean any = false;
                for (String part : value.split(",")) {
                    if (!part.trim().isEmpty()) {
                        any = true;
                        break;
                    }
                }
                if (!any) {
                    throw new IllegalArgumentException("行级权限条件 IN 至少需要一个取值：" + field);
                }
            }
            if ("BETWEEN".equals(op)) {
                String[] parts = value.split(",|\\s+AND\\s+", 2);
                if (parts.length < 2 || parts[0].trim().isEmpty() || parts[1].trim().isEmpty()) {
                    throw new IllegalArgumentException("行级权限条件 BETWEEN 需填写「起始值,结束值」：" + field);
                }
            }
            if (!"IS NULL".equals(op) && !"IS NOT NULL".equals(op) && value.contains("${")) {
                Matcher vm = ROW_FILTER_VAR.matcher(value);
                while (vm.find()) {
                    String vn = vm.group(1).toLowerCase(Locale.ROOT);
                    if (!Set.of("userid", "deptid", "username", "nickname", "tenantid").contains(vn)) {
                        throw new IllegalArgumentException("行级权限条件使用了不支持的变量：${" + vm.group(1) + "}（支持 userId、deptId、username、nickname、tenantId）");
                    }
                }
            }
            Map<String, Object> nc = new LinkedHashMap<>();
            nc.put("field", field);
            nc.put("op", op);
            nc.put("value", "IS NULL".equals(op) || "IS NOT NULL".equals(op) ? "" : value);
            conds.add(nc);
        }
        validateRowFilterFields(resourceType, tableKey, conds);
        Map<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("logic", logic);
        canonical.put("conditions", conds);
        try {
            return objectMapper.writeValueAsString(canonical);
        } catch (Exception e) {
            throw new IllegalArgumentException("行级权限条件序列化失败：" + e.getMessage());
        }
    }

    /** 校验行级条件字段确实存在于数据表 / Excel 注册表 / 已发布模型输出字段中 */
    private void validateRowFilterFields(String resourceType, String tableKey, List<Map<String, Object>> conds) {
        Set<String> cols = new HashSet<>();
        String label;
        if ("excel".equals(resourceType)) {
            Long sid = AiModelingSqlCompiler.longVal(tableKey);
            AiModelingSourceDO s = sid == null ? null : sourceMapper.selectById(sid);
            if (s == null || !"EXCEL".equalsIgnoreCase(s.getSourceType())) {
                throw new IllegalArgumentException("行级权限校验失败：Excel 注册表不存在（" + tableKey + "）");
            }
            label = nvl(s.getName());
            for (Map<String, Object> c : parseJsonList(s.getColumnsJson())) {
                String n = str(c.get("name"));
                if (!n.isEmpty()) {
                    cols.add(n.toLowerCase(Locale.ROOT));
                }
            }
        } else if ("model".equals(resourceType)) {
            Long mid = AiModelingSqlCompiler.longVal(tableKey);
            AiModelingModelDO m = mid == null ? null : modelMapper.selectById(mid);
            if (m == null || !"PUBLISHED".equals(m.getStatus())) {
                throw new IllegalArgumentException("行级权限校验失败：已发布模型不存在（" + tableKey + "）");
            }
            label = nvl(m.getName());
            for (AiModelingSqlCompiler.Col c : publishedModelColumns(m)) {
                if (c.name != null && !c.name.isEmpty()) {
                    cols.add(c.name.toLowerCase(Locale.ROOT));
                }
            }
        } else {
            int idx = tableKey.indexOf(':');
            if (idx <= 0 || idx == tableKey.length() - 1) {
                throw new IllegalArgumentException("表级授权标识格式不正确：" + tableKey);
            }
            Long dsId = AiModelingSqlCompiler.longVal(tableKey.substring(0, idx));
            String tableName = tableKey.substring(idx + 1);
            if (dsId == null || tableName.isEmpty()) {
                throw new IllegalArgumentException("表级授权标识格式不正确：" + tableKey);
            }
            label = tableName;
            try {
                for (Map<String, Object> c : datasourceService.columns(dsId, tableName)) {
                    String n = str(c.get("name"));
                    if (!n.isEmpty()) {
                        cols.add(n.toLowerCase(Locale.ROOT));
                    }
                }
            } catch (Exception e) {
                throw new IllegalArgumentException("行级权限校验失败：无法读取数据表字段（" + tableName + "）：" + e.getMessage());
            }
            if (cols.isEmpty()) {
                throw new IllegalArgumentException("行级权限校验失败：数据表没有可用字段（" + tableName + "）");
            }
        }
        if (cols.isEmpty()) {
            throw new IllegalArgumentException("行级权限校验失败：资源没有可用字段（" + label + "）");
        }
        for (Map<String, Object> c : conds) {
            String field = str(c.get("field"));
            if (!cols.contains(field.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("行级权限字段不存在：" + field + "（" + label + "）");
            }
        }
    }

    /** 已发布模型输出字段：编译其发布快照（不注入行级权限）获取 */
    private List<AiModelingSqlCompiler.Col> publishedModelColumns(AiModelingModelDO m) {
        Map<String, Object> graph = parseGraph(m.getPublishedGraphJson() == null ? m.getGraphJson() : m.getPublishedGraphJson());
        Map<String, Object> prepared = prepareGraph(graph, m.getDatasourceId());
        AiModelingSqlCompiler.CompileOutcome outcome = compileGraph(prepared, m.getDialect());
        if (!outcome.ok) {
            throw new IllegalArgumentException("已发布模型编译失败：" + stripCode(outcome.errors.isEmpty() ? "未知错误" : outcome.errors.get(0)));
        }
        return outcome.columns == null ? Collections.emptyList() : outcome.columns;
    }

    @Override
    public Map<String, Object> permRowColumns(String resourceType, String resourceKey) {
        String type = str(resourceType);
        String key = str(resourceKey);
        List<Map<String, Object>> cols = new ArrayList<>();
        if ("excel".equals(type)) {
            Long sid = AiModelingSqlCompiler.longVal(key);
            AiModelingSourceDO s = sid == null ? null : sourceMapper.selectById(sid);
            if (s == null || !"EXCEL".equalsIgnoreCase(s.getSourceType())) {
                throw new IllegalArgumentException("Excel 注册表不存在：" + key);
            }
            for (Map<String, Object> c : parseJsonList(s.getColumnsJson())) {
                String name = str(c.get("name"));
                if (name.isEmpty()) {
                    continue;
                }
                Map<String, Object> cm = new LinkedHashMap<>();
                cm.put("name", name);
                cm.put("typeName", str(c.get("type") != null ? c.get("type") : c.get("typeName")));
                String remark = str(c.get("remark"));
                if (remark.isEmpty()) {
                    remark = str(c.get("comment"));
                }
                cm.put("remark", remark);
                cols.add(cm);
            }
        } else if ("model".equals(type)) {
            Long mid = AiModelingSqlCompiler.longVal(key);
            AiModelingModelDO m = mid == null ? null : modelMapper.selectById(mid);
            if (m == null || !"PUBLISHED".equals(m.getStatus())) {
                throw new IllegalArgumentException("已发布模型不存在：" + key);
            }
            for (AiModelingSqlCompiler.Col c : publishedModelColumns(m)) {
                if (c.name == null || c.name.isEmpty()) {
                    continue;
                }
                Map<String, Object> cm = new LinkedHashMap<>();
                cm.put("name", c.name);
                cm.put("typeName", c.type == null ? "" : c.type);
                cm.put("remark", "");
                cols.add(cm);
            }
        } else {
            throw new IllegalArgumentException("仅支持查询 Excel 注册表 / 已发布模型的行级条件字段：" + type);
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("resourceType", type);
        res.put("resourceKey", key);
        res.put("columns", cols);
        return res;
    }

    private List<Object> parseJsonAnyList(String json) {
        if (json == null || json.isBlank()) {
            return new ArrayList<>();
        }
        try {
            List<Object> list = objectMapper.readValue(json, new TypeReference<List<Object>>() {
            });
            return list == null ? new ArrayList<>() : list;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    @Override
    public List<Map<String, Object>> listPublishedModels() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (AiModelingModelDO m : modelMapper.selectPublishedList()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", m.getId());
            row.put("code", m.getCode());
            row.put("name", m.getName());
            row.put("version", m.getVersion());
            row.put("dialect", m.getDialect());
            row.put("publishedTime", fmt(m.getPublishedTime()));
            row.put("remark", nvl(m.getRemark()));
            row.put("modelType", nvl(m.getModelType()));
            out.add(row);
        }
        return out;
    }

    @Override
    public Map<String, Object> modelColumns(Long id) {
        AiModelingModelDO m = requireModel(id);
        Map<String, Object> graph = "PUBLISHED".equals(m.getStatus()) && m.getPublishedGraphJson() != null
                ? parseGraph(m.getPublishedGraphJson()) : parseGraph(m.getGraphJson());
        Map<String, Object> prepared = prepareGraph(graph, m.getDatasourceId());
        UserPerm userPerm = loadUserPerm();
        checkGraphPermission(prepared, m.getDatasourceId(), userPerm);
        AiModelingSqlCompiler.CompileOutcome outcome = compileGraph(prepared, m.getDialect(), userPerm);
        Map<String, Object> res = new LinkedHashMap<>();
        if (!outcome.ok) {
            throw new IllegalArgumentException("模型编译失败：" + stripCode(outcome.errors.isEmpty() ? "未知错误" : outcome.errors.get(0)));
        }
        res.put("modelId", id);
        res.put("outputNodeId", outcome.outputNodeId);
        res.put("columns", colsToMaps(outcome.columns));
        return res;
    }

    // ==================== 校验 / 编译 / 预览 / 血缘 ====================

    @Override
    public Map<String, Object> validateGraph(Map<String, Object> graph) {
        Map<String, Object> g = graph == null ? new LinkedHashMap<>() : graph;
        return compiler.validate(g);
    }

    @Override
    public Map<String, Object> compileModel(Map<String, Object> req) {
        Resolved r = resolve(req);
        Map<String, Object> graph = prepareGraph(r.graph, r.datasourceId);
        UserPerm userPerm = loadUserPerm();
        checkGraphPermission(graph, r.datasourceId, userPerm);
        assertValid(graph);
        AiModelingSqlCompiler.CompileOutcome outcome = compileGraph(graph, r.dialect, userPerm);
        if (!outcome.ok) {
            throw new IllegalArgumentException("编译失败：" + stripCode(outcome.errors.isEmpty() ? "未知错误" : outcome.errors.get(0)));
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("ok", true);
        res.put("dialect", outcome.dialect);
        res.put("outputNodeId", outcome.outputNodeId);
        res.put("sql", outcome.sql);
        res.put("params", outcome.params);
        res.put("columns", colsToMaps(outcome.columns));
        res.put("entityTables", outcome.entityTables);
        res.put("rowFilters", outcome.rowFilters);
        return res;
    }

    /** 停止正在执行的数据预览任务：取消 JDBC 语句并关闭连接，使查询立即结束 */
    @Override
    public Map<String, Object> cancelPreview(Map<String, Object> req) {
        String taskId = str(req == null ? null : req.get("taskId"));
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("ok", true);
        PreviewTask task = taskId.isEmpty() ? null : PREVIEW_TASKS.get(taskId);
        if (task == null) {
            res.put("stopped", false);
            res.put("taskId", taskId);
            res.put("message", "当前没有正在执行的数据预览任务（可能已结束）");
            return res;
        }
        task.cancel();
        res.put("stopped", true);
        res.put("taskId", taskId);
        res.put("message", "已停止数据预览任务");
        return res;
    }

    /** 校验硬闸门：查看 SQL / 数据预览 / 发布前必须通过校验 */
    private void assertValid(Map<String, Object> graph) {
        Map<String, Object> vr = compiler.validate(graph);
        if (Boolean.TRUE.equals(vr.get("ok"))) {
            return;
        }
        List<Map<String, Object>> errors = AiModelingSqlCompiler.asMapList(vr.get("errors"));
        String first = errors.isEmpty() ? "未知校验错误" : stripCode(str(errors.get(0).get("message")));
        throw new IllegalArgumentException("校验未通过：" + first);
    }

    @Override
    public Map<String, Object> previewModel(Map<String, Object> req) {
        Resolved r = resolve(req);
        Map<String, Object> graph = prepareGraph(r.graph, r.datasourceId);
        UserPerm userPerm = loadUserPerm();
        checkGraphPermission(graph, r.datasourceId, userPerm);
        assertValid(graph);
        AiModelingSqlCompiler.CompileOutcome outcome = compileGraph(graph, r.dialect, userPerm);
        if (!outcome.ok) {
            throw new IllegalArgumentException("编译失败：" + stripCode(outcome.errors.isEmpty() ? "未知错误" : outcome.errors.get(0)));
        }
        Long dsId = AiModelingSqlCompiler.longVal(req.get("datasourceId"));
        if (dsId == null) {
            dsId = r.datasourceId;
        }
        if (dsId == null) {
            dsId = firstTableDatasourceId(graph);
        }
        // 预览闸门 1：单一数据源（全业务表 / 全注册数据，不支持跨源拼装）
        Set<Long> tableDsIds = new LinkedHashSet<>();
        boolean hasRegistered = false;
        for (Map<String, Object> n : AiModelingSqlCompiler.nodesOf(graph)) {
            String type = str(n.get("type"));
            Map<String, Object> data = AiModelingSqlCompiler.asMap(n.get("data"));
            if (data == null) {
                continue;
            }
            if ("table".equals(type)) {
                Long tid = AiModelingSqlCompiler.longVal(data.get("datasourceId"));
                if (tid == null) {
                    tid = dsId;
                }
                if (tid != null) {
                    tableDsIds.add(tid);
                }
            } else if ("excel".equals(type) || "rest".equals(type)) {
                hasRegistered = true;
            }
        }
        if (tableDsIds.size() > 1) {
            throw new IllegalArgumentException("数据预览不支持跨数据源查询：画布引用了多个数据库数据源");
        }
        if (hasRegistered && !tableDsIds.isEmpty()) {
            throw new IllegalArgumentException("数据预览不支持跨数据源查询：画布混合了数据库表与 Excel/REST 注册数据");
        }
        // 预览闸门 2：行数上限钳制到 1000（默认 100）
        int requestedLimit = AiModelingSqlCompiler.intVal(req.get("limit"), 100);
        if (requestedLimit <= 0) {
            requestedLimit = 100;
        }
        boolean clamped = requestedLimit > 1000;
        int limit = Math.min(requestedLimit, 1000);
        boolean platformConfigDb = dsId == null || hasRegistered;
        long t0 = System.currentTimeMillis();
        String taskId = str(req.get("taskId"));
        PreviewTask task = taskId.isEmpty() ? null : new PreviewTask(taskId);
        if (task != null) {
            PREVIEW_TASKS.put(taskId, task);
        }
        boolean cancelled = false;
        List<String> colNames = new ArrayList<>();
        List<String> colTypes = new ArrayList<>();
        List<List<Object>> rows = new ArrayList<>();
        boolean truncated = false;
        Exception error = null;
        Connection conn = null;
        try {
            if (task != null && task.cancelled) {
                throw new java.sql.SQLException("statement cancelled");
            }
            conn = platformConfigDb ? dataSource.getConnection() : datasourceService.connection(dsId);
            if (task != null) {
                task.conn = conn;
            }
            // 预览闸门 3：只读连接；闸门 4：180 秒超时；闸门 5：PreparedStatement 参数绑定
            try {
                conn.setReadOnly(true);
            } catch (Exception ignore) {
                // 部分驱动不支持 setReadOnly，忽略
            }
            // 大表自关联/聚合预览会产生大量临时分组，默认 16MB max_heap_table_size 会强制落盘导致极慢；
            // 仅提升当前会话的临时表/连接缓冲内存（非 MySQL 或不支持的驱动忽略）。
            try (Statement tune = conn.createStatement()) {
                tune.execute("SET SESSION tmp_table_size = 1073741824");
                tune.execute("SET SESSION max_heap_table_size = 1073741824");
                tune.execute("SET SESSION join_buffer_size = 16777216");
                tune.execute("SET SESSION sort_buffer_size = 16777216");
            } catch (Exception ignore) {
                // ignore
            }
            try (PreparedStatement ps = conn.prepareStatement(outcome.sql)) {
                if (task != null) {
                    task.ps = ps;
                    if (task.cancelled) {
                        throw new java.sql.SQLException("statement cancelled");
                    }
                }
                ps.setMaxRows(limit + 1);
                ps.setQueryTimeout(180);
                bindParams(ps, outcome.params);
                try (ResultSet rs = ps.executeQuery()) {
                    ResultSetMetaData md = rs.getMetaData();
                    int n = md.getColumnCount();
                    for (int i = 1; i <= n; i++) {
                        colNames.add(md.getColumnLabel(i));
                        colTypes.add(md.getColumnTypeName(i));
                    }
                    while (rs.next()) {
                        if (rows.size() >= limit) {
                            truncated = true;
                            break;
                        }
                        List<Object> row = new ArrayList<>();
                        for (int i = 1; i <= n; i++) {
                            row.add(normalizeJdbcValue(rs.getObject(i)));
                        }
                        rows.add(row);
                    }
                }
            }
        } catch (Exception e) {
            error = e;
            String m = e.getMessage() == null ? "" : e.getMessage().toLowerCase(Locale.ROOT);
            if (task != null && (task.cancelled || m.contains("cancel") || m.contains("interrupt")
                    || m.contains("killed") || m.contains("connection is closed") || m.contains("connection closed"))) {
                cancelled = true;
            }
        } finally {
            if (task != null) {
                task.conn = null;
                task.ps = null;
                PREVIEW_TASKS.remove(taskId, task);
            }
            if (conn != null) {
                try {
                    conn.close();
                } catch (Exception ignore) {
                    // ignore
                }
            }
        }
        if (cancelled) {
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("ok", false);
            res.put("cancelled", true);
            res.put("message", "已停止数据预览任务");
            res.put("durationMs", System.currentTimeMillis() - t0);
            return res;
        }
        if (error != null) {
            String msg = error.getMessage() == null ? error.toString() : error.getMessage();
            if (error instanceof java.sql.SQLTimeoutException || msg.toLowerCase().contains("timeout")) {
                throw new IllegalArgumentException("数据预览执行超时（超过 180 秒）：该模型关联/聚合计算量较大，"
                        + "建议先减少参与自关联的数据表或增加筛选条件缩小范围后重试");
            }
            if (msg.length() > 800) {
                msg = msg.substring(0, 800) + "…";
            }
            throw new IllegalArgumentException("数据预览执行失败：" + msg);
        }
        long cost = System.currentTimeMillis() - t0;
        List<Map<String, Object>> cols = new ArrayList<>();
        for (int i = 0; i < colNames.size(); i++) {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("name", colNames.get(i));
            c.put("type", colTypes.get(i));
            cols.add(c);
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("ok", true);
        res.put("sql", outcome.sql);
        res.put("params", outcome.params);
        res.put("dialect", outcome.dialect);
        res.put("datasourceId", platformConfigDb ? null : dsId);
        res.put("columns", cols);
        res.put("rows", rows);
        res.put("rowCount", rows.size());
        res.put("truncated", truncated);
        res.put("limit", limit);
        res.put("requestedLimit", requestedLimit);
        res.put("clamped", clamped);
        res.put("gates", List.of("单一数据源", "行数上限 1000（默认 100）", "只读连接", "180 秒超时", "PreparedStatement 参数绑定"));
        res.put("entityTables", outcome.entityTables);
        res.put("rowFilters", outcome.rowFilters);
        res.put("durationMs", cost);
        return res;
    }

    private void bindParams(PreparedStatement ps, List<Object> params) throws Exception {
        if (params == null) {
            return;
        }
        for (int i = 0; i < params.size(); i++) {
            Object v = params.get(i);
            int idx = i + 1;
            if (v == null) {
                ps.setNull(idx, Types.VARCHAR);
            } else if (v instanceof Long) {
                ps.setLong(idx, (Long) v);
            } else if (v instanceof Integer) {
                ps.setInt(idx, (Integer) v);
            } else if (v instanceof java.math.BigDecimal) {
                ps.setBigDecimal(idx, (java.math.BigDecimal) v);
            } else if (v instanceof Number) {
                ps.setDouble(idx, ((Number) v).doubleValue());
            } else {
                ps.setString(idx, String.valueOf(v));
            }
        }
    }

    @Override
    public Map<String, Object> lineageModel(Map<String, Object> req) {
        Resolved r = resolve(req);
        Map<String, Object> graph = prepareGraph(r.graph, r.datasourceId);
        UserPerm userPerm = loadUserPerm();
        checkGraphPermission(graph, r.datasourceId, userPerm);
        AiModelingSqlCompiler.CompileOutcome outcome = compileGraph(graph, r.dialect, userPerm);
        if (!outcome.ok) {
            throw new IllegalArgumentException("编译失败：" + stripCode(outcome.errors.isEmpty() ? "未知错误" : outcome.errors.get(0)));
        }
        Map<String, Object> res = new LinkedHashMap<>(outcome.lineage);
        res.put("dialect", outcome.dialect);
        res.put("sql", outcome.sql);
        res.put("params", outcome.params);
        res.put("rowFilters", outcome.rowFilters);
        return res;
    }

    @Override
    public Map<String, Object> whitepaper(Long id) {
        AiModelingModelDO m = requireModel(id);
        Map<String, Object> graph = parseGraph(m.getGraphJson());
        Map<String, Object> prepared = prepareGraph(graph, m.getDatasourceId());
        AiModelingSqlCompiler.CompileOutcome outcome = compileGraph(prepared, m.getDialect());
        if (!outcome.ok) {
            throw new IllegalArgumentException("模型尚未通过编译，无法生成白皮书：" + stripCode(outcome.errors.isEmpty() ? "未知错误" : outcome.errors.get(0)));
        }
        LocalDateTime now = LocalDateTime.now();
        List<Map<String, Object>> nodes = AiModelingSqlCompiler.nodesOf(graph);
        List<Map<String, Object>> edges = AiModelingSqlCompiler.edgesOf(graph);
        List<Map<String, Object>> steps = new ArrayList<>();
        int idx = 1;
        for (Map<String, Object> n : nodes) {
            String type = str(n.get("type"));
            Map<String, Object> data = AiModelingSqlCompiler.asMap(n.get("data"));
            Map<String, Object> step = new LinkedHashMap<>();
            step.put("index", idx++);
            step.put("id", n.get("id"));
            step.put("type", type);
            step.put("typeLabel", AiModelingSqlCompiler.TYPE_LABELS.getOrDefault(type, type));
            step.put("label", AiModelingSqlCompiler.nodeLabel(n));
            step.put("description", describeNode(type, data));
            steps.add(step);
        }
        List<Map<String, Object>> tables = AiModelingSqlCompiler.asMapList(outcome.lineage.get("tables"));
        List<Map<String, Object>> outCols = AiModelingSqlCompiler.asMapList(outcome.lineage.get("outputColumns"));
        StringBuilder md = new StringBuilder();
        md.append("# ").append(m.getName()).append(" 模型白皮书\n\n");
        md.append("- 模型编码：").append(m.getCode()).append("\n");
        md.append("- 版本：v").append(m.getVersion()).append("（").append(m.getStatus()).append("）\n");
        md.append("- SQL 方言：").append(outcome.dialect).append("\n");
        md.append("- 生成时间：").append(now.format(DT)).append("\n");
        md.append("- 节点数：").append(nodes.size()).append("，连线数：").append(edges.size()).append("\n\n");
        md.append("## 一、数据来源\n\n");
        if (tables.isEmpty()) {
            md.append("（无外部数据源，全部来自注册数据）\n\n");
        } else {
            md.append("| 节点 | 类型 | 名称 | 表 / 注册源 |\n|---|---|---|---|\n");
            for (Map<String, Object> t : tables) {
                md.append("| ").append(t.get("nodeId")).append(" | ").append(t.get("kind")).append(" | ")
                        .append(t.get("label")).append(" | ").append(t.get("tableName")).append(" |\n");
            }
            md.append("\n");
        }
        md.append("## 二、加工步骤\n\n");
        for (Map<String, Object> s : steps) {
            md.append(s.get("index")).append(". **").append(s.get("label")).append("**（")
                    .append(s.get("typeLabel")).append("，节点 ").append(s.get("id")).append("）：")
                    .append(s.get("description")).append("\n");
        }
        md.append("\n## 三、输出字段与血缘\n\n");
        md.append("| 输出字段 | 类型 | 来源字段 |\n|---|---|---|\n");
        for (Map<String, Object> c : outCols) {
            md.append("| ").append(c.get("name")).append(" | ").append(nvl(c.get("type"))).append(" | ")
                    .append(sourcesText(c.get("sources"))).append(" |\n");
        }
        md.append("\n## 四、最终 SQL\n\n```sql\n").append(outcome.sql).append("\n```\n");

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("id", m.getId());
        res.put("name", m.getName());
        res.put("code", m.getCode());
        res.put("version", m.getVersion());
        res.put("status", m.getStatus());
        res.put("dialect", outcome.dialect);
        res.put("generatedAt", now.format(DT));
        res.put("markdown", md.toString());
        res.put("html", buildWhitepaperHtml(m, now.format(DT), outcome.dialect, tables, steps, outCols, outcome.sql));
        res.put("sql", outcome.sql);
        res.put("outputColumns", outCols);
        res.put("tables", tables);
        res.put("steps", steps);
        return res;
    }

    // ==================== 注册数据源 ====================

    @Override
    public List<Map<String, Object>> listSources(String type) {
        String t = str(type).toUpperCase(Locale.ROOT);
        List<AiModelingSourceDO> list = sourceMapper.selectListByType(t.isEmpty() ? null : t);
        List<Map<String, Object>> out = new ArrayList<>();
        for (AiModelingSourceDO s : list) {
            out.add(sourceToMap(s, true));
        }
        return out;
    }

    @Override
    public Map<String, Object> saveSource(Map<String, Object> req) {
        String type = str(req.get("sourceType")).toUpperCase(Locale.ROOT);
        if (!"EXCEL".equals(type) && !"REST".equals(type)) {
            throw new IllegalArgumentException("sourceType 仅支持 EXCEL / REST");
        }
        String name = str(req.get("name"));
        if (name.isEmpty()) {
            throw new IllegalArgumentException("注册名称不能为空");
        }
        Map<String, Object> config = AiModelingSqlCompiler.asMap(req.get("config"));
        if (config == null) {
            config = new LinkedHashMap<>();
            for (String k : new String[]{"method", "url", "headers", "responsePath", "body", "fileName"}) {
                if (req.get(k) != null) {
                    config.put(k, req.get(k));
                }
            }
        }
        List<Map<String, Object>> columns = AiModelingSqlCompiler.asMapList(req.get("columns"));
        List<Map<String, Object>> rows = AiModelingSqlCompiler.asMapList(req.get("rows"));
        if (rows.isEmpty() && req.get("rows") instanceof Collection) {
            rows = new ArrayList<>();
            for (Object o : (Collection<?>) req.get("rows")) {
                Map<String, Object> m = AiModelingSqlCompiler.asMap(o);
                if (m != null) {
                    rows.add(m);
                }
            }
        }
        if ("REST".equals(type) && columns.isEmpty()) {
            Map<String, Object> test = testRest(config);
            columns = AiModelingSqlCompiler.asMapList(test.get("columns"));
            rows = AiModelingSqlCompiler.asMapList(test.get("rows"));
        }
        if (columns.isEmpty()) {
            throw new IllegalArgumentException("缺少字段定义（columns），请先上传/测试解析");
        }
        List<Map<String, Object>> cleanRows = new ArrayList<>();
        for (int i = 0; i < rows.size() && i < MAX_INLINE_ROWS; i++) {
            Map<String, Object> row = rows.get(i);
            Map<String, Object> clean = new LinkedHashMap<>();
            for (Map<String, Object> c : columns) {
                String cn = str(c.get("name"));
                if (!cn.isEmpty()) {
                    clean.put(cn, row == null ? null : row.get(cn));
                }
            }
            cleanRows.add(clean);
        }
        Long id = AiModelingSqlCompiler.longVal(req.get("id"));
        String remark = str(req.get("remark"));
        AiModelingSourceDO s;
        if (id != null) {
            s = requireSource(id);
            if (!type.equals(s.getSourceType())) {
                throw new IllegalArgumentException("不能修改注册类型");
            }
        } else {
            s = new AiModelingSourceDO();
            s.setSourceType(type);
            s.setStatus(0);
        }
        s.setName(truncate(name, 120));
        s.setConfigJson(toJson(config));
        s.setColumnsJson(toJson(columns));
        s.setDataJson(toJson(cleanRows));
        s.setRowCount(cleanRows.size());
        s.setRemark(remark);
        if (id != null) {
            sourceMapper.updateById(s);
        } else {
            s.setTableName("");
            sourceMapper.insert(s);
            s.setTableName("src_" + s.getId());
            sourceMapper.updateById(s);
        }
        return sourceToMap(s, true);
    }

    @Override
    public Boolean deleteSource(Long id) {
        requireSource(id);
        sourceMapper.deleteById(id);
        return true;
    }

    @Override
    public Map<String, Object> testRest(Map<String, Object> req) {
        Map<String, Object> config = AiModelingSqlCompiler.asMap(req.get("config"));
        if (config == null) {
            config = req;
        }
        String url = str(config.get("url"));
        if (url.isEmpty()) {
            throw new IllegalArgumentException("接口地址不能为空");
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw new IllegalArgumentException("接口地址需以 http:// 或 https:// 开头");
        }
        String method = str(config.get("method")).toUpperCase(Locale.ROOT);
        if (method.isEmpty()) {
            method = "GET";
        }
        String body = config.get("body") == null ? "" : (config.get("body") instanceof String ? (String) config.get("body") : toJson(config.get("body")));
        Map<String, Object> headers = parseHeaders(config.get("headers"));
        String responsePath = str(config.get("responsePath"));
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NORMAL).build();
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20));
        for (Map.Entry<String, Object> h : headers.entrySet()) {
            builder.header(h.getKey(), str(h.getValue()));
        }
        if ("POST".equals(method) || "PUT".equals(method) || "PATCH".equals(method)) {
            builder.method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        HttpResponse<String> resp;
        try {
            resp = client.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalArgumentException("接口请求失败：" + e.getMessage());
        }
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IllegalArgumentException("接口返回 HTTP " + resp.statusCode() + "：" + truncate(resp.body(), 300));
        }
        List<Map<String, Object>> rows = parseRestRows(resp.body(), responsePath);
        List<Map<String, Object>> columns = inferColumns(rows);
        List<Map<String, Object>> sample = new ArrayList<>();
        for (int i = 0; i < rows.size() && i < 50; i++) {
            sample.add(rows.get(i));
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("ok", true);
        res.put("httpStatus", resp.statusCode());
        res.put("columns", columns);
        res.put("rows", sample);
        res.put("totalRows", rows.size());
        res.put("message", "接口请求成功，解析到 " + rows.size() + " 行、" + columns.size() + " 个字段");
        return res;
    }

    @Override
    public Map<String, Object> parseExcel(MultipartFile file, Integer headerStartRow, Integer headerEndRow, String skipRows, String sheetName) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("请选择要上传的 Excel / CSV 文件");
        }
        int startRow = headerStartRow == null || headerStartRow < 1 ? 1 : headerStartRow;
        int endRow = headerEndRow == null || headerEndRow < 1 ? startRow : headerEndRow;
        if (endRow < startRow) {
            throw new IllegalArgumentException("表头结束行不能小于表头起始行");
        }
        Set<Integer> skippedRows = parseSkipRows(skipRows);
        String fileName = file.getOriginalFilename() == null ? "upload.xlsx" : file.getOriginalFilename();
        String lower = fileName.toLowerCase(Locale.ROOT);
        try {
            if (lower.endsWith(".csv") || lower.endsWith(".txt")) {
                return parseCsv(file, fileName, startRow, endRow, skippedRows, skipRows);
            }
            return parseWorkbook(file, fileName, sheetName, startRow, endRow, skippedRows, skipRows);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("解析文件失败：" + e.getMessage());
        }
    }

    /** 解析「跳过行」配置：支持 3 / 3,5,8 / 3,5-7，行号从 1 开始 */
    private Set<Integer> parseSkipRows(String skipRows) {
        Set<Integer> rows = new TreeSet<>();
        if (skipRows == null || skipRows.trim().isEmpty()) {
            return rows;
        }
        String normalized = skipRows.replace('，', ',').replace('、', ',').replace('；', ',')
                .replace(';', ',').replace(' ', ',').replace('\t', ',').replace('\n', ',');
        for (String part : normalized.split(",")) {
            String s = part.trim();
            if (s.isEmpty()) {
                continue;
            }
            if (s.contains("-")) {
                String[] ab = s.split("-", -1);
                if (ab.length != 2) {
                    throw new IllegalArgumentException("跳过行格式不正确：" + skipRows + "（示例：3 或 3,5-7）");
                }
                int a = parsePositiveRow(ab[0].trim(), skipRows);
                int b = parsePositiveRow(ab[1].trim(), skipRows);
                if (a > b) {
                    throw new IllegalArgumentException("跳过行范围不正确：" + s + "（起始行不能大于结束行）");
                }
                if (b - a > 10000) {
                    throw new IllegalArgumentException("跳过行范围过大：" + s);
                }
                for (int r = a; r <= b; r++) {
                    rows.add(r);
                }
            } else {
                rows.add(parsePositiveRow(s, skipRows));
            }
        }
        return rows;
    }

    private int parsePositiveRow(String s, String raw) {
        try {
            int v = Integer.parseInt(s);
            if (v < 1) {
                throw new NumberFormatException();
            }
            return v;
        } catch (Exception e) {
            throw new IllegalArgumentException("跳过行格式不正确：" + raw + "（示例：3 或 3,5-7）");
        }
    }

    private void validateSkipRows(Set<Integer> skippedRows, int maxRow) {
        if (skippedRows.isEmpty()) {
            return;
        }
        int maxSkip = Collections.max(skippedRows);
        if (maxSkip > maxRow) {
            throw new IllegalArgumentException("跳过行 " + maxSkip + " 超出文件有效行数（共 " + maxRow + " 行）");
        }
    }

    /**
     * 读取单元格文本：公式单元格只返回计算结果（按单元格格式显示，如数值/百分比/日期），不保留公式原文；
     * 普通单元格返回格式化后的展示值。
     */
    private String formatCellValue(Cell cell, DataFormatter formatter, FormulaEvaluator evaluator) {
        if (cell == null) {
            return "";
        }
        if (cell.getCellType() != CellType.FORMULA) {
            return formatter.formatCellValue(cell);
        }
        try {
            CellValue cv = evaluator.evaluate(cell);
            return formatEvaluatedValue(cv, cell, formatter);
        } catch (Exception e) {
            // 公式无法求值（如外部链接、不支持的函数）时，退回 Excel 保存时写入的缓存结果
            try {
                CellType cached = cell.getCachedFormulaResultType();
                if (cached == CellType.NUMERIC) {
                    return formatter.formatRawCellContents(cell.getNumericCellValue(),
                            cell.getCellStyle().getDataFormat(), cell.getCellStyle().getDataFormatString());
                }
                if (cached == CellType.STRING) {
                    return cell.getStringCellValue();
                }
                if (cached == CellType.BOOLEAN) {
                    return cell.getBooleanCellValue() ? "TRUE" : "FALSE";
                }
                if (cached == CellType.ERROR) {
                    return FormulaError.forInt(cell.getErrorCellValue()).getString();
                }
            } catch (Exception ignored) {
                // 缓存结果也读不到时按空值处理
            }
            log.warn("[formatCellValue][公式单元格 {} 求值失败，已按空值处理: {}]", safeCellAddress(cell), e.getMessage());
            return "";
        }
    }

    private String formatEvaluatedValue(CellValue cv, Cell cell, DataFormatter formatter) {
        if (cv == null) {
            return "";
        }
        CellType rt = cv.getCellType();
        if (rt == CellType.NUMERIC) {
            return formatter.formatRawCellContents(cv.getNumberValue(),
                    cell.getCellStyle().getDataFormat(), cell.getCellStyle().getDataFormatString());
        }
        if (rt == CellType.STRING) {
            return cv.getStringValue();
        }
        if (rt == CellType.BOOLEAN) {
            return cv.getBooleanValue() ? "TRUE" : "FALSE";
        }
        if (rt == CellType.ERROR) {
            return FormulaError.forInt(cv.getErrorValue()).getString();
        }
        return "";
    }

    private String safeCellAddress(Cell cell) {
        try {
            return cell.getAddress() == null ? "?" : cell.getAddress().toString();
        } catch (Exception e) {
            return "?";
        }
    }

    private Map<String, Object> parseWorkbook(MultipartFile file, String fileName, String sheetName,
                                              int headerStartRow, int headerEndRow,
                                              Set<Integer> skippedRows, String skipRowsRaw) throws Exception {
        DataFormatter formatter = new DataFormatter();
        List<List<String>> matrix;
        int lastRowIndex;
        int colCount;
        int mergedRegions = 0;
        int mergedDataFilled = 0;
        List<String> sheetNames = new ArrayList<>();
        String activeSheetName;
        try (InputStream in = file.getInputStream(); Workbook wb = WorkbookFactory.create(in)) {
            // 公式单元格只取计算结果（数值/文本），不再保留 "=SUM(...)" 这类公式原文
            FormulaEvaluator evaluator = wb.getCreationHelper().createFormulaEvaluator();
            evaluator.setIgnoreMissingWorkbooks(true);
            for (int i = 0; i < wb.getNumberOfSheets(); i++) {
                sheetNames.add(wb.getSheetName(i));
            }
            // 指定了工作表名称则按名称读取，否则默认第一个工作表
            Sheet sheet;
            String wanted = sheetName == null ? "" : sheetName.trim();
            if (!wanted.isEmpty()) {
                sheet = wb.getSheet(wanted);
                if (sheet == null) {
                    throw new IllegalArgumentException("未找到工作表「" + wanted + "」，可选工作表："
                            + (sheetNames.isEmpty() ? "无" : String.join("、", sheetNames)));
                }
            } else {
                sheet = wb.getNumberOfSheets() > 0 ? wb.getSheetAt(0) : null;
            }
            if (sheet == null) {
                throw new IllegalArgumentException("Excel 中没有工作表");
            }
            activeSheetName = sheet.getSheetName();
            lastRowIndex = sheet.getLastRowNum();
            List<CellRangeAddress> regions = new ArrayList<>(sheet.getMergedRegions());
            // 有效列数：只统计有实际内容的单元格/合并区域，避免带格式的空列变成多余字段
            colCount = 0;
            for (int r = 0; r <= lastRowIndex; r++) {
                Row row = sheet.getRow(r);
                if (row == null) {
                    continue;
                }
                int lastCell = row.getLastCellNum();
                for (int c = 0; c < lastCell; c++) {
                    Cell cell = row.getCell(c);
                    if (cell != null && !formatCellValue(cell, formatter, evaluator).trim().isEmpty()) {
                        colCount = Math.max(colCount, c + 1);
                    }
                }
            }
            for (CellRangeAddress range : regions) {
                if (range.getFirstRow() <= lastRowIndex) {
                    colCount = Math.max(colCount, range.getLastColumn() + 1);
                }
            }
            if (colCount <= 0) {
                throw new IllegalArgumentException("Excel 中没有可读取的内容");
            }
            List<List<String>> grid = new ArrayList<>();
            for (int r = 0; r <= lastRowIndex; r++) {
                List<String> vals = new ArrayList<>(Collections.nCopies(colCount, ""));
                Row row = sheet.getRow(r);
                if (row != null) {
                    for (int c = 0; c < colCount; c++) {
                        Cell cell = row.getCell(c);
                        vals.set(c, cell == null ? "" : formatCellValue(cell, formatter, evaluator).trim());
                    }
                }
                grid.add(vals);
            }
            // 拆分合并单元格：仅把合并区域左上角的值填充到同一合并区域内的空白单元格（横向/纵向都展开）；
            // 未参与合并的单元格保持原值（空白仍为空），不做跨行沿用
            for (CellRangeAddress range : regions) {
                int fr = Math.max(0, range.getFirstRow());
                int lr = Math.min(lastRowIndex, range.getLastRow());
                int fc = Math.max(0, range.getFirstColumn());
                int lc = Math.min(colCount - 1, range.getLastColumn());
                if (fr > lr || fc > lc) {
                    continue;
                }
                String mergedVal = grid.get(fr).get(fc);
                boolean touched = false;
                for (int r = fr; r <= lr; r++) {
                    for (int c = fc; c <= lc; c++) {
                        if (r == fr && c == fc) {
                            continue;
                        }
                        if (grid.get(r).get(c).isEmpty()) {
                            grid.get(r).set(c, mergedVal);
                            if (!mergedVal.isEmpty()) {
                                touched = true;
                                if (r >= headerEndRow && !skippedRows.contains(r + 1)) {
                                    mergedDataFilled++;
                                }
                            }
                        }
                    }
                }
                if (touched) {
                    mergedRegions++;
                }
            }
            matrix = grid;
        }
        // 去掉尾部空行，得到有效行数
        int maxRow = 0;
        for (int r = 0; r < matrix.size(); r++) {
            for (String v : matrix.get(r)) {
                if (!v.isEmpty()) {
                    maxRow = r + 1;
                    break;
                }
            }
        }
        if (maxRow == 0) {
            throw new IllegalArgumentException("Excel 中没有可读取的内容");
        }
        if (headerStartRow > maxRow) {
            throw new IllegalArgumentException("表头起始行 " + headerStartRow + " 超出文件有效行数（共 " + maxRow + " 行）");
        }
        if (headerEndRow > maxRow) {
            throw new IllegalArgumentException("表头结束行 " + headerEndRow + " 超出文件有效行数（共 " + maxRow + " 行）");
        }
        validateSkipRows(skippedRows, maxRow);
        // 多行表头按列拼接：跳过跳过的行，从起始行到结束行逐行取值，跳过空白与相邻重复（纵向合并），用下划线连接
        List<String> headers = new ArrayList<>();
        boolean anyHeader = false;
        for (int c = 0; c < colCount; c++) {
            StringBuilder sb = new StringBuilder();
            String prev = null;
            for (int r = headerStartRow - 1; r <= headerEndRow - 1; r++) {
                if (skippedRows.contains(r + 1)) {
                    continue;
                }
                String v = matrix.get(r).get(c);
                if (v.isEmpty()) {
                    continue;
                }
                anyHeader = true;
                if (v.equals(prev)) {
                    continue;
                }
                if (sb.length() > 0) {
                    sb.append('_');
                }
                sb.append(v);
                prev = v;
            }
            String h = sb.length() == 0 ? "column_" + (c + 1) : sb.toString();
            headers.add(uniqueName(headers, h));
        }
        if (!anyHeader) {
            String range = headerStartRow == headerEndRow ? String.valueOf(headerStartRow) : headerStartRow + "-" + headerEndRow;
            String skipTip = skippedRows.isEmpty() ? "" : "（跳过行：" + skipRowsRaw.trim() + "）";
            throw new IllegalArgumentException("表头第 " + range + " 行未读取到内容，请调整表头行范围或跳过行" + skipTip);
        }
        // 数据行：跳过配置的跳过行与整行为空的记录；单元格保持原值（仅合并区域已被拆分填充）
        List<List<String>> rawRows = new ArrayList<>();
        int totalRows = 0;
        for (int r = headerEndRow; r <= maxRow - 1; r++) {
            if (skippedRows.contains(r + 1)) {
                continue;
            }
            List<String> vals = matrix.get(r);
            boolean any = false;
            for (String v : vals) {
                if (!v.isEmpty()) {
                    any = true;
                    break;
                }
            }
            if (!any) {
                continue;
            }
            totalRows++;
            if (rawRows.size() < MAX_INLINE_ROWS) {
                rawRows.add(vals);
            }
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (List<String> vals : rawRows) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (int i = 0; i < headers.size(); i++) {
                String v = i < vals.size() ? vals.get(i) : "";
                row.put(headers.get(i), v.isEmpty() ? null : v);
            }
            rows.add(row);
        }
        List<Map<String, Object>> columns = inferColumns(rows, headers);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("fileName", fileName);
        res.put("columns", columns);
        res.put("rows", rows);
        res.put("totalRows", totalRows);
        res.put("truncated", totalRows > rawRows.size());
        res.put("headerStartRow", headerStartRow);
        res.put("headerEndRow", headerEndRow);
        res.put("skipRows", skipRowsRaw == null ? "" : skipRowsRaw.trim());
        res.put("skipRowCount", skippedRows.size());
        res.put("maxRow", maxRow);
        res.put("mergedCells", mergedRegions);
        res.put("filledCells", mergedDataFilled);
        res.put("sheets", sheetNames);
        res.put("sheetName", activeSheetName);
        String range = headerStartRow == headerEndRow ? "第 " + headerStartRow + " 行" : "第 " + headerStartRow + "-" + headerEndRow + " 行";
        String skippedTip = skippedRows.isEmpty() ? "" : "，已跳过 " + skippedRows.size() + " 行";
        res.put("message", "解析成功：" + range + "表头" + skippedTip + "，共 " + totalRows + " 行、" + columns.size() + " 个字段");
        return res;
    }

    private Map<String, Object> parseCsv(MultipartFile file, String fileName, int headerStartRow, int headerEndRow,
                                         Set<Integer> skippedRows, String skipRowsRaw) throws Exception {
        List<List<String>> all = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            boolean first = true;
            while ((line = reader.readLine()) != null) {
                if (first && line.startsWith("\uFEFF")) {
                    line = line.substring(1);
                }
                first = false;
                if (line.trim().isEmpty()) {
                    continue;
                }
                List<String> vals = new ArrayList<>();
                for (String v : parseCsvLine(line)) {
                    vals.add(v.trim());
                }
                all.add(vals);
            }
        }
        if (all.isEmpty()) {
            throw new IllegalArgumentException("CSV 文件为空");
        }
        int maxRow = all.size();
        if (headerStartRow > maxRow) {
            throw new IllegalArgumentException("表头起始行 " + headerStartRow + " 超出文件有效行数（共 " + maxRow + " 行）");
        }
        if (headerEndRow > maxRow) {
            throw new IllegalArgumentException("表头结束行 " + headerEndRow + " 超出文件有效行数（共 " + maxRow + " 行）");
        }
        validateSkipRows(skippedRows, maxRow);
        int colCount = 0;
        for (List<String> row : all) {
            colCount = Math.max(colCount, row.size());
        }
        if (colCount == 0) {
            throw new IllegalArgumentException("CSV 中没有可读取的内容");
        }
        List<String> headers = new ArrayList<>();
        boolean anyHeader = false;
        for (int c = 0; c < colCount; c++) {
            StringBuilder sb = new StringBuilder();
            String prev = null;
            for (int r = headerStartRow - 1; r <= headerEndRow - 1; r++) {
                if (skippedRows.contains(r + 1)) {
                    continue;
                }
                List<String> row = all.get(r);
                String v = c < row.size() ? row.get(c) : "";
                if (v.isEmpty()) {
                    continue;
                }
                anyHeader = true;
                if (v.equals(prev)) {
                    continue;
                }
                if (sb.length() > 0) {
                    sb.append('_');
                }
                sb.append(v);
                prev = v;
            }
            String h = sb.length() == 0 ? "column_" + (c + 1) : sb.toString();
            headers.add(uniqueName(headers, h));
        }
        if (!anyHeader) {
            String range = headerStartRow == headerEndRow ? String.valueOf(headerStartRow) : headerStartRow + "-" + headerEndRow;
            String skipTip = skippedRows.isEmpty() ? "" : "（跳过行：" + skipRowsRaw.trim() + "）";
            throw new IllegalArgumentException("表头第 " + range + " 行未读取到内容，请调整表头行范围或跳过行" + skipTip);
        }
        List<List<String>> rawRows = new ArrayList<>();
        int totalRows = 0;
        for (int r = headerEndRow; r < all.size(); r++) {
            if (skippedRows.contains(r + 1)) {
                continue;
            }
            List<String> vals = all.get(r);
            boolean any = false;
            for (String v : vals) {
                if (!v.isEmpty()) {
                    any = true;
                    break;
                }
            }
            if (!any) {
                continue;
            }
            totalRows++;
            if (rawRows.size() < MAX_INLINE_ROWS) {
                List<String> padded = new ArrayList<>(colCount);
                for (int c = 0; c < colCount; c++) {
                    padded.add(c < vals.size() ? vals.get(c) : "");
                }
                rawRows.add(padded);
            }
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (List<String> vals : rawRows) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (int i = 0; i < headers.size(); i++) {
                String v = i < vals.size() ? vals.get(i) : "";
                row.put(headers.get(i), v.isEmpty() ? null : v);
            }
            rows.add(row);
        }
        List<Map<String, Object>> columns = inferColumns(rows, headers);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("fileName", fileName);
        res.put("columns", columns);
        res.put("rows", rows);
        res.put("totalRows", totalRows);
        res.put("truncated", totalRows > rawRows.size());
        res.put("headerStartRow", headerStartRow);
        res.put("headerEndRow", headerEndRow);
        res.put("skipRows", skipRowsRaw == null ? "" : skipRowsRaw.trim());
        res.put("skipRowCount", skippedRows.size());
        res.put("maxRow", maxRow);
        res.put("mergedCells", 0);
        res.put("filledCells", 0);
        res.put("sheets", Collections.emptyList());
        res.put("sheetName", "");
        String range = headerStartRow == headerEndRow ? "第 " + headerStartRow + " 行" : "第 " + headerStartRow + "-" + headerEndRow + " 行";
        String skippedTip = skippedRows.isEmpty() ? "" : "，已跳过 " + skippedRows.size() + " 行";
        res.put("message", "解析成功：" + range + "表头" + skippedTip + "，共 " + totalRows + " 行、" + columns.size() + " 个字段");
        return res;
    }

    private List<String> parseCsvLine(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuote = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (inQuote) {
                if (ch == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        cur.append('"');
                        i++;
                    } else {
                        inQuote = false;
                    }
                } else {
                    cur.append(ch);
                }
            } else if (ch == '"') {
                inQuote = true;
            } else if (ch == ',') {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(ch);
            }
        }
        out.add(cur.toString());
        return out;
    }

    // ==================== 内部辅助 ====================

    private static class Resolved {
        Map<String, Object> graph;
        String dialect;
        Long datasourceId;
        Long modelId;
    }

    private Resolved resolve(Map<String, Object> req) {
        Resolved r = new Resolved();
        Map<String, Object> graph = AiModelingSqlCompiler.asMap(req.get("graph"));
        Long modelId = AiModelingSqlCompiler.longVal(req.get("modelId"));
        AiModelingModelDO model = null;
        if (modelId != null) {
            model = requireModel(modelId);
        }
        if (graph == null) {
            if (model == null) {
                throw new IllegalArgumentException("缺少画布数据（graph 或 modelId）");
            }
            graph = parseGraph(model.getGraphJson());
        }
        r.graph = graph;
        r.modelId = modelId;
        String dialect = str(req.get("dialect"));
        if (dialect.isEmpty() && model != null) {
            dialect = model.getDialect();
        }
        r.dialect = AiModelingSqlCompiler.normalizeDialect(dialect);
        r.datasourceId = AiModelingSqlCompiler.longVal(req.get("datasourceId"));
        if (r.datasourceId == null && model != null) {
            r.datasourceId = model.getDatasourceId();
        }
        return r;
    }

    private Map<String, Object> prepareGraph(Map<String, Object> graph, Long defaultDatasourceId) {
        Map<String, Object> copy = deepCopy(graph == null ? new LinkedHashMap<>() : graph);
        Object nodesObj = copy.get("nodes");
        if (!(nodesObj instanceof Collection)) {
            copy.put("nodes", new ArrayList<>());
            copy.put("edges", new ArrayList<>());
            return copy;
        }
        if (!(copy.get("edges") instanceof Collection)) {
            copy.put("edges", new ArrayList<>());
        }
        for (Object no : (Collection<?>) nodesObj) {
            Map<String, Object> node = AiModelingSqlCompiler.asMap(no);
            if (node == null) {
                continue;
            }
            String type = str(node.get("type"));
            Map<String, Object> data = AiModelingSqlCompiler.asMap(node.get("data"));
            if (data == null) {
                data = new LinkedHashMap<>();
                node.put("data", data);
            }
            try {
                if ("table".equals(type)) {
                    Long dsId = AiModelingSqlCompiler.longVal(data.get("datasourceId"));
                    if (dsId == null) {
                        dsId = defaultDatasourceId;
                        data.put("datasourceId", dsId);
                    }
                    if (AiModelingSqlCompiler.asMapList(data.get("columns")).isEmpty() && dsId != null) {
                        String tableName = str(data.get("tableName"));
                        if (!tableName.isEmpty()) {
                            List<Map<String, Object>> cols = datasourceService.columns(dsId, tableName);
                            List<Map<String, Object>> converted = new ArrayList<>();
                            for (Map<String, Object> c : cols) {
                                Map<String, Object> m = new LinkedHashMap<>();
                                m.put("name", str(c.get("name")));
                                m.put("type", str(c.get("typeName")));
                                converted.add(m);
                            }
                            data.put("columns", converted);
                        }
                    }
                } else if ("excel".equals(type) || "rest".equals(type)) {
                    if (AiModelingSqlCompiler.asMapList(data.get("columns")).isEmpty()) {
                        Long sourceId = AiModelingSqlCompiler.longVal(data.get("sourceId"));
                        if (sourceId != null) {
                            AiModelingSourceDO s = sourceMapper.selectById(sourceId);
                            if (s != null) {
                                data.put("columns", parseJsonList(s.getColumnsJson()));
                                if (str(data.get("tableName")).isEmpty()) {
                                    data.put("tableName", s.getName());
                                }
                            }
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("[prepareGraph] 补全节点字段失败 node={} err={}", node.get("id"), e.getMessage());
            }
        }
        return copy;
    }

    private AiModelingSqlCompiler.CompileOutcome compileGraph(Map<String, Object> graph, String dialect) {
        return compileGraph(graph, dialect, null);
    }

    /** 编译画布；userPerm 不为空时按当前用户角色注入表级行级过滤条件（null 表示不注入，用于发布快照/白皮书） */
    private AiModelingSqlCompiler.CompileOutcome compileGraph(Map<String, Object> graph, String dialect, UserPerm userPerm) {
        Map<Long, Map<String, Object>> sourceCache = new HashMap<>();
        Map<Long, Map<String, Object>> modelCache = new HashMap<>();
        return compiler.compile(graph, dialect, id -> sourceCache.computeIfAbsent(id, sid -> {
            AiModelingSourceDO s = sourceMapper.selectById(sid);
            if (s == null) {
                return null;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", s.getId());
            m.put("name", s.getName());
            m.put("sourceType", s.getSourceType());
            m.put("columns", parseJsonList(s.getColumnsJson()));
            m.put("data", parseJsonList(s.getDataJson()));
            return m;
        }), id -> modelCache.computeIfAbsent(id, mid -> {
            AiModelingModelDO m = modelMapper.selectById(mid);
            if (m == null) {
                return null;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", m.getId());
            row.put("name", m.getName());
            row.put("code", m.getCode());
            row.put("status", m.getStatus());
            row.put("dialect", m.getDialect());
            row.put("publishedGraph", "PUBLISHED".equals(m.getStatus()) ? parseGraph(m.getPublishedGraphJson()) : null);
            return row;
        }), userPerm == null ? null : key -> rowRulesFor(userPerm, key));
    }

    private Long firstTableDatasourceId(Map<String, Object> graph) {
        for (Map<String, Object> n : AiModelingSqlCompiler.nodesOf(graph)) {
            if ("table".equals(str(n.get("type")))) {
                Map<String, Object> data = AiModelingSqlCompiler.asMap(n.get("data"));
                Long dsId = data == null ? null : AiModelingSqlCompiler.longVal(data.get("datasourceId"));
                if (dsId != null) {
                    return dsId;
                }
            }
        }
        return null;
    }

    private AiModelingModelDO requireModel(Long id) {
        if (id == null) {
            throw new IllegalArgumentException("模型编号不能为空");
        }
        AiModelingModelDO m = modelMapper.selectById(id);
        if (m == null) {
            throw new IllegalArgumentException("模型不存在：" + id);
        }
        return m;
    }

    private AiModelingSourceDO requireSource(Long id) {
        if (id == null) {
            throw new IllegalArgumentException("注册数据源编号不能为空");
        }
        AiModelingSourceDO s = sourceMapper.selectById(id);
        if (s == null) {
            throw new IllegalArgumentException("注册数据源不存在：" + id);
        }
        return s;
    }

    private Map<String, Object> modelToMap(AiModelingModelDO m, boolean detail) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", m.getId());
        row.put("code", m.getCode());
        row.put("name", m.getName());
        row.put("status", m.getStatus());
        row.put("version", m.getVersion());
        row.put("dialect", m.getDialect());
        row.put("datasourceId", m.getDatasourceId());
        row.put("remark", nvl(m.getRemark()));
        row.put("modelType", nvl(m.getModelType()));
        row.put("bizCategory", nvl(m.getBizCategory()));
        row.put("topicCategory", nvl(m.getTopicCategory()));
        row.put("clueThought", nvl(m.getClueThought()));
        row.put("publishedTime", fmt(m.getPublishedTime()));
        row.put("createTime", fmt(m.getCreateTime()));
        row.put("updateTime", fmt(m.getUpdateTime()));
        Map<String, Object> graph = parseGraph(m.getGraphJson());
        row.put("nodeCount", AiModelingSqlCompiler.nodesOf(graph).size());
        row.put("edgeCount", AiModelingSqlCompiler.edgesOf(graph).size());
        row.put("downstreamCount", countDownstream(m.getId()));
        row.put("thumbnail", buildThumbnail(graph));
        if (detail) {
            row.put("graph", graph);
            row.put("publishedGraph", parseGraph(m.getPublishedGraphJson()));
            row.put("versions", listModelVersions(m.getId()));
        }
        return row;
    }

    /** 模型卡片缩略图数据：节点 type/标签/坐标 + 连线（前端按 IR 实时重画 SVG） */
    private Map<String, Object> buildThumbnail(Map<String, Object> graph) {
        List<Map<String, Object>> ns = new ArrayList<>();
        for (Map<String, Object> n : AiModelingSqlCompiler.nodesOf(graph)) {
            Map<String, Object> p = AiModelingSqlCompiler.asMap(n.get("position"));
            double x = p != null && p.get("x") instanceof Number ? ((Number) p.get("x")).doubleValue() : 0;
            double y = p != null && p.get("y") instanceof Number ? ((Number) p.get("y")).doubleValue() : 0;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", str(n.get("id")));
            item.put("type", str(n.get("type")));
            item.put("label", AiModelingSqlCompiler.nodeLabel(n));
            item.put("x", x);
            item.put("y", y);
            ns.add(item);
        }
        List<Map<String, Object>> es = new ArrayList<>();
        for (Map<String, Object> e : AiModelingSqlCompiler.edgesOf(graph)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("source", str(e.get("source")));
            item.put("target", str(e.get("target")));
            es.add(item);
        }
        Map<String, Object> th = new LinkedHashMap<>();
        th.put("nodes", ns);
        th.put("edges", es);
        return th;
    }

    private int countDownstream(Long modelId) {
        int count = 0;
        for (AiModelingModelDO other : modelMapper.selectList()) {
            if (other.getId().equals(modelId)) {
                continue;
            }
            Map<String, Object> graph = parseGraph(other.getGraphJson());
            for (Map<String, Object> node : AiModelingSqlCompiler.nodesOf(graph)) {
                if (!"model".equals(str(node.get("type")))) {
                    continue;
                }
                Map<String, Object> data = AiModelingSqlCompiler.asMap(node.get("data"));
                if (data != null && modelId.equals(AiModelingSqlCompiler.longVal(data.get("modelId")))) {
                    count++;
                    break;
                }
            }
        }
        return count;
    }

    private Map<String, Object> sourceToMap(AiModelingSourceDO s, boolean withData) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", s.getId());
        row.put("sourceType", s.getSourceType());
        row.put("name", s.getName());
        row.put("tableName", nvl(s.getTableName()));
        row.put("config", parseJsonMap(s.getConfigJson()));
        row.put("columns", parseJsonList(s.getColumnsJson()));
        row.put("rowCount", s.getRowCount() == null ? 0 : s.getRowCount());
        row.put("remark", nvl(s.getRemark()));
        row.put("createTime", fmt(s.getCreateTime()));
        row.put("updateTime", fmt(s.getUpdateTime()));
        if (withData) {
            row.put("data", parseJsonList(s.getDataJson()));
        }
        return row;
    }

    private Map<String, Object> parseGraph(String json) {
        Map<String, Object> empty = new LinkedHashMap<>();
        empty.put("nodes", new ArrayList<>());
        empty.put("edges", new ArrayList<>());
        if (json == null || json.isBlank()) {
            return empty;
        }
        try {
            Map<String, Object> g = objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
            if (!(g.get("nodes") instanceof Collection)) {
                g.put("nodes", new ArrayList<>());
            }
            if (!(g.get("edges") instanceof Collection)) {
                g.put("edges", new ArrayList<>());
            }
            return g;
        } catch (Exception e) {
            return empty;
        }
    }

    private Map<String, Object> graphFromReq(Map<String, Object> req) {
        Map<String, Object> graph = AiModelingSqlCompiler.asMap(req.get("graph"));
        if (graph == null) {
            graph = new LinkedHashMap<>();
            graph.put("nodes", new ArrayList<>());
            graph.put("edges", new ArrayList<>());
        }
        if (!(graph.get("nodes") instanceof Collection)) {
            graph.put("nodes", new ArrayList<>());
        }
        if (!(graph.get("edges") instanceof Collection)) {
            graph.put("edges", new ArrayList<>());
        }
        return deepCopy(graph);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> deepCopy(Map<String, Object> map) {
        try {
            return objectMapper.readValue(objectMapper.writeValueAsString(map), new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception e) {
            return new LinkedHashMap<>(map);
        }
    }

    private String toJson(Object obj) {
        if (obj == null) {
            return "null";
        }
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return JSONUtil.toJsonStr(obj);
        }
    }

    private List<Map<String, Object>> parseJsonList(String json) {
        if (json == null || json.isBlank()) {
            return new ArrayList<>();
        }
        try {
            List<Map<String, Object>> list = objectMapper.readValue(json, new TypeReference<List<Map<String, Object>>>() {
            });
            return list == null ? new ArrayList<>() : list;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private Map<String, Object> parseJsonMap(String json) {
        if (json == null || json.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Object> m = objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
            return m == null ? new LinkedHashMap<>() : m;
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    private void validateCode(String code) {
        if (!CODE_PATTERN.matcher(code).matches()) {
            throw new IllegalArgumentException("模型编码需以字母开头，2-64 位字母/数字/下划线/中划线");
        }
    }

    private List<Map<String, Object>> colsToMaps(List<AiModelingSqlCompiler.Col> cols) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (AiModelingSqlCompiler.Col c : cols) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", c.name);
            m.put("type", nvl(c.type));
            m.put("sources", c.sources);
            out.add(m);
        }
        return out;
    }

    private Object normalizeJdbcValue(Object v) throws Exception {
        if (v == null) {
            return null;
        }
        if (v instanceof java.sql.Timestamp) {
            return v.toString();
        }
        if (v instanceof java.sql.Date || v instanceof java.sql.Time) {
            return v.toString();
        }
        if (v instanceof java.sql.Clob) {
            java.sql.Clob clob = (java.sql.Clob) v;
            return clob.getSubString(1, (int) Math.min(clob.length(), 2000));
        }
        if (v instanceof byte[]) {
            return Base64.getEncoder().encodeToString((byte[]) v);
        }
        if (v instanceof Number || v instanceof Boolean || v instanceof String) {
            return v;
        }
        return String.valueOf(v);
    }

    private String stripCode(String msg) {
        if (msg == null) {
            return "";
        }
        int i = msg.indexOf('|');
        return i >= 0 ? msg.substring(i + 1) : msg;
    }

    private String describeNode(String type, Map<String, Object> data) {
        if (data == null) {
            return "—";
        }
        switch (type) {
            case "table":
                return "数据表 " + str(data.get("tableName")) + "（数据源 " + nvl(data.get("datasourceId")) + "）";
            case "excel":
            case "rest":
                return (("excel".equals(type)) ? "Excel 注册表 " : "RESTful 接口 ") + str(data.get("tableName"));
            case "model":
                return "引用已发布模型（id=" + nvl(data.get("modelId")) + "）";
            case "filter": {
                List<Map<String, Object>> conds = AiModelingSqlCompiler.asMapList(data.get("conditions"));
                StringBuilder sb = new StringBuilder("按 ").append(str(data.get("logic")).isEmpty() ? "AND" : str(data.get("logic"))).append(" 过滤：");
                for (int i = 0; i < conds.size(); i++) {
                    if (i > 0) {
                        sb.append("；");
                    }
                    sb.append(conds.get(i).get("field")).append(" ").append(conds.get(i).get("op")).append(" ").append(nvl(conds.get(i).get("value")));
                }
                return sb.toString();
            }
            case "project": {
                List<Map<String, Object>> fields = AiModelingSqlCompiler.asMapList(data.get("fields"));
                List<String> names = new ArrayList<>();
                for (Map<String, Object> f : fields) {
                    String alias = str(f.get("alias"));
                    names.add(str(f.get("field")) + (alias.isEmpty() || alias.equals(str(f.get("field"))) ? "" : " AS " + alias));
                }
                return "选择字段：" + String.join("、", names);
            }
            case "aggregate": {
                List<String> gs = AiModelingSqlCompiler.asStringList(data.get("groupBy"));
                List<String> ms = new ArrayList<>();
                for (Map<String, Object> m : AiModelingSqlCompiler.asMapList(data.get("measures"))) {
                    ms.add(str(m.get("func")) + "(" + (str(m.get("field")).isEmpty() ? "*" : str(m.get("field"))) + ") AS " + str(m.get("alias")));
                }
                return "分组字段：" + (gs.isEmpty() ? "无" : String.join("、", gs)) + "；度量：" + String.join("、", ms);
            }
            case "sort": {
                List<String> os = new ArrayList<>();
                for (Map<String, Object> o : AiModelingSqlCompiler.asMapList(data.get("orders"))) {
                    os.add(str(o.get("field")) + " " + ("DESC".equalsIgnoreCase(str(o.get("direction"))) ? "DESC" : "ASC"));
                }
                return "排序：" + String.join("、", os);
            }
            case "join": {
                List<String> cs = new ArrayList<>();
                for (Map<String, Object> c : AiModelingSqlCompiler.asMapList(data.get("conditions"))) {
                    cs.add(str(c.get("leftField")) + " " + nvl(c.get("op")) + " " + str(c.get("rightField")));
                }
                return "关联（" + (str(data.get("joinType")).isEmpty() ? "INNER" : str(data.get("joinType"))) + "），条件：" + String.join("、", cs);
            }
            case "union":
                return Boolean.TRUE.equals(data.get("unionAll")) ? "合并（UNION ALL）" : "合并（UNION 去重）";
            case "intersect":
                return "交集（两侧按字段位置比较）";
            case "except":
                return "差集（左表有、右表无）";
            case "distinct":
                return "去除重复行";
            case "arithmetic":
                return "新增计算字段 " + str(data.get("alias")) + " = " + str(data.get("expression"));
            case "date":
                return "日期函数 " + str(data.get("func")) + "(" + str(data.get("field")) + ") AS " + str(data.get("alias"));
            case "limit":
                return "最多返回 " + nvl(data.get("limit")) + " 行" + (AiModelingSqlCompiler.intVal(data.get("offset"), 0) > 0 ? "，偏移 " + data.get("offset") : "");
            case "sql":
                return "自定义 SQL：" + truncate(str(data.get("sql")).replaceAll("\\s+", " "), 120);
            default:
                return "—";
        }
    }

    private String buildWhitepaperHtml(AiModelingModelDO m, String generatedAt, String dialect,
                                       List<Map<String, Object>> tables, List<Map<String, Object>> steps,
                                       List<Map<String, Object>> outCols, String sql) {
        StringBuilder sb = new StringBuilder();
        sb.append("<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\"><title>")
                .append(esc(m.getName())).append(" 模型白皮书</title><style>")
                .append("body{font-family:'Microsoft YaHei',Arial,sans-serif;max-width:960px;margin:32px auto;padding:0 20px;color:#1f2937;line-height:1.7}")
                .append("h1{font-size:26px;border-bottom:2px solid #2563eb;padding-bottom:10px}h2{font-size:18px;margin-top:28px;color:#1e40af}")
                .append("table{border-collapse:collapse;width:100%;margin:12px 0;font-size:13px}th,td{border:1px solid #d1d5db;padding:6px 10px;text-align:left;vertical-align:top}")
                .append("th{background:#eff6ff;color:#1e3a8a}pre{background:#0f172a;color:#e2e8f0;padding:14px;border-radius:8px;overflow:auto;font-size:12.5px;line-height:1.6}")
                .append(".meta{color:#475569;font-size:13px;margin:8px 0 18px}</style></head><body>");
        sb.append("<h1>").append(esc(m.getName())).append(" 模型白皮书</h1>");
        sb.append("<div class=\"meta\">模型编码：").append(esc(m.getCode())).append(" · 版本 v").append(m.getVersion())
                .append(" · ").append(esc(m.getStatus())).append(" · 方言 ").append(esc(dialect))
                .append(" · 生成时间 ").append(esc(generatedAt)).append("</div>");
        sb.append("<h2>一、数据来源</h2>");
        if (tables.isEmpty()) {
            sb.append("<p>无外部数据源，全部来自注册数据。</p>");
        } else {
            sb.append("<table><tr><th>节点</th><th>类型</th><th>名称</th><th>表 / 注册源</th></tr>");
            for (Map<String, Object> t : tables) {
                sb.append("<tr><td>").append(esc(t.get("nodeId"))).append("</td><td>").append(esc(t.get("kind")))
                        .append("</td><td>").append(esc(t.get("label"))).append("</td><td>").append(esc(t.get("tableName"))).append("</td></tr>");
            }
            sb.append("</table>");
        }
        sb.append("<h2>二、加工步骤</h2><ol>");
        for (Map<String, Object> s : steps) {
            sb.append("<li><b>").append(esc(s.get("label"))).append("</b>（").append(esc(s.get("typeLabel")))
                    .append("，节点 ").append(esc(s.get("id"))).append("）：").append(esc(s.get("description"))).append("</li>");
        }
        sb.append("</ol><h2>三、输出字段与血缘</h2><table><tr><th>输出字段</th><th>类型</th><th>来源字段</th></tr>");
        for (Map<String, Object> c : outCols) {
            sb.append("<tr><td>").append(esc(c.get("name"))).append("</td><td>").append(esc(c.get("type")))
                    .append("</td><td>").append(esc(sourcesText(c.get("sources")))).append("</td></tr>");
        }
        sb.append("</table><h2>四、最终 SQL</h2><pre>").append(esc(sql)).append("</pre></body></html>");
        return sb.toString();
    }

    private String sourcesText(Object sources) {
        if (sources instanceof Collection) {
            List<String> list = new ArrayList<>();
            for (Object o : (Collection<?>) sources) {
                list.add(str(o));
            }
            return String.join(", ", list);
        }
        return nvl(sources);
    }

    private String esc(Object o) {
        String s = o == null ? "" : String.valueOf(o);
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private Map<String, Object> parseHeaders(Object raw) {
        Map<String, Object> headers = new LinkedHashMap<>();
        if (raw == null) {
            return headers;
        }
        Map<String, Object> m = AiModelingSqlCompiler.asMap(raw);
        if (m != null) {
            for (Map.Entry<String, Object> e : m.entrySet()) {
                if (!str(e.getKey()).isEmpty()) {
                    headers.put(str(e.getKey()), e.getValue());
                }
            }
            return headers;
        }
        String s = str(raw);
        if (s.isEmpty()) {
            return headers;
        }
        try {
            JSONObject obj = JSONUtil.parseObj(s);
            for (String k : obj.keySet()) {
                headers.put(k, obj.get(k));
            }
        } catch (Exception e) {
            throw new IllegalArgumentException("请求头需为 JSON 对象，如 {\"Authorization\":\"Bearer xxx\"}");
        }
        return headers;
    }

    private List<Map<String, Object>> parseRestRows(String body, String responsePath) {
        Object root;
        try {
            root = JSONUtil.parse(body);
        } catch (Exception e) {
            throw new IllegalArgumentException("接口返回内容不是合法 JSON：" + truncate(body, 200));
        }
        if (!(root instanceof Map) && !(root instanceof Collection) && !(root instanceof JSONObject) && !(root instanceof JSONArray)) {
            throw new IllegalArgumentException("接口返回内容不是合法 JSON（对象或数组）：" + truncate(body, 120));
        }
        Object data;
        if (!responsePath.isEmpty()) {
            data = navigate(root, responsePath);
        } else {
            data = autoDetectRows(root, 0);
            if (data == null) {
                data = root;
            }
        }
        if (data == null && root instanceof Map) {
            Map<?, ?> rm = (Map<?, ?>) root;
            if (rm.get("data") instanceof Collection) {
                data = rm.get("data");
            } else if (rm.get("rows") instanceof Collection) {
                data = rm.get("rows");
            } else if (rm.get("list") instanceof Collection) {
                data = rm.get("list");
            }
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        if (data instanceof Collection) {
            for (Object item : (Collection<?>) data) {
                if (rows.size() >= MAX_INLINE_ROWS) {
                    break;
                }
                rows.add(flattenRow(item));
            }
        } else if (data instanceof Map) {
            rows.add(flattenRow(data));
        }
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("接口返回中未解析到数据行，请检查响应路径（responsePath）");
        }
        return rows;
    }

    /**
     * 未指定 responsePath 时自动识别数据行：根数组，或常见包装字段 data/rows/list/records/items/result（支持嵌套，如 data.rows）
     */
    private Object autoDetectRows(Object node, int depth) {
        if (node instanceof Collection) {
            return node;
        }
        if (node == null || depth >= 4 || !(node instanceof Map)) {
            return null;
        }
        Map<?, ?> m = (Map<?, ?>) node;
        for (String key : new String[]{"data", "rows", "list", "records", "items", "result"}) {
            Object v = m.get(key);
            if (v instanceof Collection) {
                return v;
            }
        }
        for (String key : new String[]{"data", "result", "response", "payload"}) {
            Object v = m.get(key);
            if (v instanceof Map) {
                Object found = autoDetectRows(v, depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private Object navigate(Object root, String path) {
        Object cur = root;
        for (String seg : path.split("\\.")) {
            if (seg.isEmpty() || cur == null) {
                continue;
            }
            if (cur instanceof Map) {
                cur = ((Map<?, ?>) cur).get(seg);
            } else if (cur instanceof List && seg.matches("\\d+")) {
                List<?> list = (List<?>) cur;
                int idx = Integer.parseInt(seg);
                cur = idx < list.size() ? list.get(idx) : null;
            } else {
                return null;
            }
        }
        return cur;
    }

    private Map<String, Object> flattenRow(Object item) {
        Map<String, Object> row = new LinkedHashMap<>();
        if (item instanceof Map) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) item).entrySet()) {
                row.put(str(e.getKey()), plainValue(e.getValue()));
            }
        } else if (item != null) {
            row.put("value", plainValue(item));
        }
        return row;
    }

    private Object plainValue(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Map || v instanceof Collection) {
            return JSONUtil.toJsonStr(v);
        }
        if (v instanceof JSONObject || v instanceof JSONArray) {
            return JSONUtil.toJsonStr(v);
        }
        return v;
    }

    private List<Map<String, Object>> inferColumns(List<Map<String, Object>> rows) {
        Set<String> keys = new LinkedHashSet<>();
        for (int i = 0; i < rows.size() && i < 100; i++) {
            keys.addAll(rows.get(i).keySet());
        }
        return inferColumns(rows, new ArrayList<>(keys));
    }

    private List<Map<String, Object>> inferColumns(List<Map<String, Object>> rows, List<String> keys) {
        List<Map<String, Object>> cols = new ArrayList<>();
        for (String key : keys) {
            boolean any = false;
            boolean allInt = true;
            boolean allNum = true;
            for (Map<String, Object> row : rows) {
                Object v = row.get(key);
                if (v == null || String.valueOf(v).trim().isEmpty()) {
                    continue;
                }
                any = true;
                String s = String.valueOf(v).trim();
                if (!s.matches("-?\\d+")) {
                    allInt = false;
                }
                if (!s.matches("-?\\d+(\\.\\d+)?")) {
                    allNum = false;
                }
            }
            String type = !any ? "varchar" : allInt ? "bigint" : allNum ? "decimal" : "varchar";
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("name", key);
            c.put("type", type);
            cols.add(c);
        }
        return cols;
    }

    private String uniqueName(List<String> existing, String name) {
        String base = name;
        String candidate = base;
        int i = 2;
        while (existing.contains(candidate)) {
            candidate = base + "_" + i++;
        }
        return candidate;
    }

    private String fmt(LocalDateTime t) {
        return t == null ? "" : t.format(DT);
    }

    private String str(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }

    /** 建模类型：显式传入优先（AI/MANUAL），否则按线索思路或备注推断 */
    private String resolveModelType(Object explicit, String remark, String clueThought) {
        String t = str(explicit).toUpperCase();
        if ("AI".equals(t) || "MANUAL".equals(t)) {
            return t;
        }
        if ((clueThought != null && !clueThought.isEmpty())
                || (remark != null && (remark.startsWith("AI 建模") || remark.startsWith("AI建模")))) {
            return "AI";
        }
        return "MANUAL";
    }

    private String nvl(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
