package cn.iocoder.yudao.module.ai1.dal.dataobject.modeling;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 可视化建模模型 DO（画布 IR + 发布快照）
 *
 * @author yudao
 */
@TableName("ai1_modeling_model")
@Data
public class AiModelingModelDO extends TenantBaseDO {

    @TableId
    private Long id;
    private String code;
    private String name;
    /** DRAFT / PUBLISHED */
    private String status;
    private Integer version;
    /** mysql / postgresql / duckdb */
    private String dialect;
    private Long datasourceId;
    /** 画布 IR：{nodes:[],edges:[]} */
    private String graphJson;
    /** 发布快照，供下游模型引用与血缘追溯 */
    private String publishedGraphJson;
    private String remark;
    /** 建模类型：MANUAL 手动建模 / AI 智能建模 */
    private String modelType;
    /** 业务分类：取值来自数据字典 modeling_biz_category（可自定义） */
    private String bizCategory;
    /** 主题分类：取值来自数据字典 modeling_topic_category（可自定义） */
    private String topicCategory;
    /** 线索思路：AI 建模输出的疑点线索思路详细说明（字段统一命名「线索思路」） */
    private String clueThought;
    private LocalDateTime publishedTime;
}
