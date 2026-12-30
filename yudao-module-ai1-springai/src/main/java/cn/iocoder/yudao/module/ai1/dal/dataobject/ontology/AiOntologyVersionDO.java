package cn.iocoder.yudao.module.ai1.dal.dataobject.ontology;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI 本体-版本 DO
 *
 * 版本即一次 Schema 全量快照，用于对比与发布，不参与运行时查询。
 *
 * @author yudao
 */
@TableName(value = "ai1_ontology_version", autoResultMap = true)
@Data
public class AiOntologyVersionDO extends TenantBaseDO {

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
     * 版本号，如 v1、v2
     */
    private String version;
    /**
     * Schema 全量快照（JSON）
     */
    private String snapshot;
    /**
     * 变更摘要（JSON）：相对上一版本的新增 / 删除 / 修改
     */
    private String changeLog;
    /**
     * 发布人（用户编号）
     */
    private String publisher;
    /**
     * 发布时间；为空表示尚未发布（草稿快照）
     */
    private LocalDateTime publishTime;

}
