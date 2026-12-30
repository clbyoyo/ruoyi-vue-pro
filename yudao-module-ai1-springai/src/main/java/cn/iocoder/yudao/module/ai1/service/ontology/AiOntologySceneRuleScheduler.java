package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 本体场景规则定时调度
 *
 * <p>读取场景应用 config.ruleAutoRun = {enabled, intervalMinutes, ruleCode}：
 * 每 60 秒巡检一次，按「上次 SCHEDULE 运行时间 + intervalMinutes」判断是否到期，
 * 到期后提交异步执行（trigger_type = SCHEDULE），避免阻塞调度线程。</p>
 *
 * @author yudao
 */
@Component
@Slf4j
public class AiOntologySceneRuleScheduler {

    @Resource
    private DataSource dataSource;
    @Resource
    private AiOntologySceneRuleRunner runner;
    @Resource
    private AiOntologySceneService sceneService;

    @Scheduled(fixedDelay = 60000, initialDelay = 30000)
    public void tick() {
        List<long[]> dueOntologyIds = new ArrayList<>();
        List<String> dueRuleCodes = new ArrayList<>();
        String sql = "SELECT id, ontology_id, config FROM ai1_ontology_scene_app "
                + "WHERE deleted = 0 AND status = 0 AND config LIKE '%ruleAutoRun%'";
        LocalDateTime now = LocalDateTime.now();
        try (Connection c = dataSource.getConnection();
             PreparedStatement ps = c.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                long ontologyId = rs.getLong("ontology_id");
                String configText = rs.getString("config");
                JSONObject auto;
                try {
                    JSONObject config = JSONUtil.parseObj(configText == null ? "{}" : configText);
                    auto = config.getJSONObject("ruleAutoRun");
                } catch (Exception ex) {
                    continue;
                }
                if (auto == null) continue;
                boolean enabled = auto.getBool("enabled", false);
                if (!enabled) continue;
                int interval = auto.getInt("intervalMinutes", 60);
                if (interval < 1) interval = 60;
                LocalDateTime last = lastScheduleTime(c, ontologyId);
                if (last != null && Duration.between(last, now).toMinutes() < interval) continue;
                String ruleCode = auto.getStr("ruleCode", "");
                dueOntologyIds.add(new long[]{ontologyId});
                dueRuleCodes.add(ruleCode.trim());
            }
        } catch (Exception ex) {
            log.debug("[ontology-scene] 规则调度巡检跳过：{}", ex.getMessage());
            return;
        }
        for (int i = 0; i < dueOntologyIds.size(); i++) {
            long ontologyId = dueOntologyIds.get(i)[0];
            String ruleCode = dueRuleCodes.get(i);
            try {
                runner.submit(1L, () -> {
                    try {
                        sceneService.runScheduledRules(ontologyId, ruleCode.isEmpty() ? null : ruleCode);
                    } catch (Exception ex) {
                        log.warn("[ontology-scene] 定时执行规则失败 ontologyId={} msg={}", ontologyId, ex.getMessage());
                    }
                });
            } catch (Exception ex) {
                log.warn("[ontology-scene] 提交定时规则任务失败 ontologyId={} msg={}", ontologyId, ex.getMessage());
            }
        }
    }

    private LocalDateTime lastScheduleTime(Connection c, long ontologyId) throws Exception {
        String sql = "SELECT MAX(start_time) FROM ai1_ontology_rule_run "
                + "WHERE ontology_id = ? AND trigger_type = 'SCHEDULE'";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, ontologyId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    Timestamp ts = rs.getTimestamp(1);
                    return ts == null ? null : ts.toLocalDateTime();
                }
            }
        }
        return null;
    }
}
