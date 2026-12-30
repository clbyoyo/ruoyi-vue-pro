package cn.iocoder.yudao.module.ai1.dal.dataobject.ima;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * AI IMA 知识库引用快照 DO
 *
 * IMA 检索命中的条目在本地留一份快照，用于会话来源展示：对外用 {@code CITATION_ID_OFFSET + id} 作为分段编号，
 * 与本地 ai1_knowledge_chunk 的编号空间隔离；同一知识库同一 media_id 复用同一行
 *
 * @author yudao
 */
@TableName("ai1_ima_citation")
@KeySequence("ai1_ima_citation_seq")
@Data
public class AiImaCitationDO extends TenantBaseDO {

    /**
     * 引用快照编号
     */
    public static final long CITATION_ID_OFFSET = 1_000_000_000_000L;

    /**
     * 编号
     */
    @TableId
    private Long id;
    /**
     * 知识库编号（ai1_knowledge.id）
     */
    private Long knowledgeId;
    /**
     * ima 侧条目标识 media_id
     */
    private String externalMediaId;
    /**
     * 条目标题
     */
    private String title;
    /**
     * 条目访问地址（可能为空）
     */
    private String url;
    /**
     * 命中片段内容
     */
    private String content;
    /**
     * 命中得分（按 ima 返回顺序递减，仅用于排序展示）
     */
    private Double score;

    public static Long toChunkId(Long id) {
        return id == null ? null : id + CITATION_ID_OFFSET;
    }

    public static Long fromChunkId(Long chunkId) {
        if (chunkId == null || chunkId < CITATION_ID_OFFSET) {
            return null;
        }
        return chunkId - CITATION_ID_OFFSET;
    }

}
