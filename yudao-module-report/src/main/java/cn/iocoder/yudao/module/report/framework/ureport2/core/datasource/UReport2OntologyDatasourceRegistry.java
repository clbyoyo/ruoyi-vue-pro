package cn.iocoder.yudao.module.report.framework.ureport2.core.datasource;

import cn.iocoder.yudao.module.ai1.service.ontology.AiOntologyDatasourceService;
import com.bstek.ureport.Utils;
import com.bstek.ureport.definition.datasource.BuildinDatasource;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;

import java.lang.reflect.Field;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * UReport2「数据管理」内置数据源注册表
 *
 * <p>把本体「数据管理」中启用状态的 JDBC 配置动态注册为 UReport2 的 {@link BuildinDatasource}，
 * 设计器「添加内置数据源」与报表运行时均通过 {@link Utils#getBuildinConnection(String)} 取连接，
 * 因此不需要把业务库注册为 Spring 主数据源，也不会把密码下发到浏览器。</p>
 *
 * <p>UReport2 在容器启动时把 Spring 中的 BuildinDatasource bean 快照到 {@code Utils.buildinDatasources}，
 * 这里把该集合替换为线程安全的 {@link CopyOnWriteArrayList}，即可在配置新增/修改/删除后热刷新，
 * 同时保证报表构建线程迭代集合时不会出现并发修改异常。</p>
 *
 * @author yudao
 */
@Slf4j
@RequiredArgsConstructor
public class UReport2OntologyDatasourceRegistry implements ApplicationRunner {

    /** 内置数据源名称前缀，用于与系统自带的其它内置数据源区分、并只清理本注册表的条目 */
    public static final String PREFIX = "数据管理-";

    private final AiOntologyDatasourceService datasourceService;

    /** 展示名 -> 数据管理配置编号 */
    private final Map<String, Long> index = new LinkedHashMap<>();

    @Override
    public void run(ApplicationArguments args) {
        try {
            refresh();
        } catch (Exception ex) {
            // 启动阶段不因业务库配置异常阻断服务，设计器打开时会再次刷新
            log.warn("[run][UReport2 数据管理数据源注册失败，将在设计器打开时重试：{}]", ex.getMessage());
        }
    }

    /**
     * 重新读取数据管理配置并同步内置数据源集合
     *
     * @return 可供设计器选择的连接清单（不含密码）
     */
    public synchronized List<Map<String, Object>> refresh() {
        Collection<BuildinDatasource> target = registry();
        List<Map<String, Object>> out = new ArrayList<>();
        if (target == null) {
            return out; // Utils 尚未初始化，等下一次请求
        }
        target.removeIf(ds -> ds.name() != null && ds.name().startsWith(PREFIX));
        index.clear();
        for (Map<String, Object> cfg : datasourceService.list()) {
            if (!Boolean.TRUE.equals(cfg.get("statusOn"))) {
                continue; // 只暴露启用状态的数据源
            }
            Object idObj = cfg.get("id");
            if (!(idObj instanceof Number)) {
                continue;
            }
            long id = ((Number) idObj).longValue();
            String code = str(cfg.get("code"));
            String name = PREFIX + str(cfg.get("name")) + "（" + code + "）";
            target.add(new OntologyBuildinDatasource(name, id));
            index.put(name, id);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", name);
            item.put("label", str(cfg.get("name")) + "（" + code + "）");
            item.put("code", code);
            item.put("dbTypeName", str(cfg.get("dbTypeName")));
            item.put("jdbcUrl", str(cfg.get("jdbcUrl")));
            item.put("id", id);
            out.add(item);
        }
        return out;
    }

    /** 当前注册的内置数据源名称，便于排障与验收 */
    public List<String> names() {
        return new ArrayList<>(index.keySet());
    }

    /** 获取 UReport2 内置数据源集合，并一次性升级为 CopyOnWriteArrayList */
    private Collection<BuildinDatasource> registry() {
        Collection<BuildinDatasource> current = Utils.getBuildinDatasources();
        if (current == null) {
            return null;
        }
        if (current instanceof CopyOnWriteArrayList) {
            return current;
        }
        try {
            Field field = Utils.class.getDeclaredField("buildinDatasources");
            field.setAccessible(true);
            CopyOnWriteArrayList<BuildinDatasource> safe = new CopyOnWriteArrayList<>(current);
            field.set(null, safe);
            return safe;
        } catch (Exception ex) {
            log.warn("[registry][无法升级 UReport2 内置数据源集合，退化为同步更新：{}]", ex.getMessage());
            return current;
        }
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    /** 单个数据管理配置对应的内置数据源 */
    @RequiredArgsConstructor
    private class OntologyBuildinDatasource implements BuildinDatasource {

        private final String name;
        private final Long datasourceId;

        @Override
        public String name() {
            return name;
        }

        @Override
        public Connection getConnection() {
            return datasourceService.connection(datasourceId);
        }
    }
}
