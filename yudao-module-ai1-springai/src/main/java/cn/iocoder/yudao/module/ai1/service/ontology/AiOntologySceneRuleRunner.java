package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * 本体场景规则异步执行器
 *
 * <p>独立 Bean 承载 {@link Async}，避免同类自调用失效；提交后在线程池内以
 * {@link TenantUtils#execute(Long, Runnable)} 恢复租户上下文再执行规则。</p>
 *
 * @author yudao
 */
@Component
@Slf4j
public class AiOntologySceneRuleRunner {

    @Async
    public void submit(Long tenantId, Runnable task) {
        try {
            TenantUtils.execute(tenantId == null ? 1L : tenantId, task);
        } catch (Exception ex) {
            log.warn("[ontology-scene] 异步规则任务执行失败 msg={}", ex.getMessage());
        }
    }
}
