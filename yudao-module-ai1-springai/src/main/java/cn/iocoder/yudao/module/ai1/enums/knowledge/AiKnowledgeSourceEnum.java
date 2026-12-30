package cn.iocoder.yudao.module.ai1.enums.knowledge;

import cn.hutool.core.util.ObjUtil;
import cn.iocoder.yudao.framework.common.core.ArrayValuable;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;

/**
 * AI 知识库来源枚举
 *
 * LOCAL：本地知识库，文档、分段、向量与全文索引均存储在平台内
 * IMA：腾讯 ima 知识库，通过 ima OpenAPI 授权后引用，检索实时转发至 ima 云端
 *
 * @author yudao
 */
@Getter
@AllArgsConstructor
public enum AiKnowledgeSourceEnum implements ArrayValuable<String> {

    LOCAL("LOCAL", "本地知识库"),
    IMA("IMA", "IMA 知识库");

    public static final String[] ARRAYS = Arrays.stream(values()).map(AiKnowledgeSourceEnum::getValue).toArray(String[]::new);

    /**
     * 来源值
     */
    private final String value;
    /**
     * 来源名称
     */
    private final String name;

    @Override
    public String[] array() {
        return ARRAYS;
    }

    public static AiKnowledgeSourceEnum ofValue(String value) {
        return Arrays.stream(values()).filter(item -> ObjUtil.equal(item.getValue(), value)).findFirst().orElse(null);
    }

    /**
     * 是否为 IMA 知识库（为空按本地处理）
     */
    public static boolean isIma(String sourceType) {
        return ObjUtil.equal(IMA.value, sourceType);
    }

}
