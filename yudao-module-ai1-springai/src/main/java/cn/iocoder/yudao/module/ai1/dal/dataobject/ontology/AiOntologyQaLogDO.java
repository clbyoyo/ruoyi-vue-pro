package cn.iocoder.yudao.module.ai1.dal.dataobject.ontology;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * AI 本体-问答日志 DO
 *
 * @author yudao
 */
@TableName(value = "ai1_ontology_qa_log", autoResultMap = true)
@Data
public class AiOntologyQaLogDO extends TenantBaseDO {

    /**
     * 编号
     */
    @TableId
    private Long id;
    /**
     * 本体编号
     */
    private Long ontologyId;
    /**
     * 提问用户编号
     */
    private Long userId;
    /**
     * 问题
     */
    private String question;
    /**
     * 回答
     */
    private String answer;
    /**
     * 生成的查询 DSL（JSON）
     */
    private String dsl;
    /**
     * 执行轨迹（JSON）
     */
    private String trace;
    /**
     * 耗时（毫秒）
     */
    private Long latencyMs;

}
