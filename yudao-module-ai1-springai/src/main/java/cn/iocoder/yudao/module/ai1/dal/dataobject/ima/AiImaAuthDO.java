package cn.iocoder.yudao.module.ai1.dal.dataobject.ima;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI IMA 知识库授权 DO
 *
 * 每个用户一条记录：保存 ima OpenAPI 的 Client ID 与 API Key（AES 加密存储，接口不回显明文）
 *
 * @author yudao
 */
@TableName("ai1_ima_auth")
@KeySequence("ai1_ima_auth_seq")
@Data
public class AiImaAuthDO extends TenantBaseDO {

    /**
     * 编号
     */
    @TableId
    private Long id;
    /**
     * 所属用户编号
     */
    private Long userId;
    /**
     * ima OpenAPI Client ID
     */
    private String clientId;
    /**
     * ima OpenAPI API Key（AES 加密存储）
     */
    private String apiKey;
    /**
     * 最近一次验证成功时间
     */
    private LocalDateTime lastCheckTime;

}
