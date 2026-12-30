package cn.iocoder.yudao.module.ai1.enums.ontology;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 本体属性数据类型枚举
 *
 * @author yudao
 */
@Getter
@AllArgsConstructor
public enum AiOntologyDataTypeEnum {

    TEXT("TEXT", "文本"),
    NUMBER("NUMBER", "数值"),
    DATE("DATE", "日期"),
    DATETIME("DATETIME", "日期时间"),
    BOOL("BOOL", "布尔"),
    ENUM("ENUM", "枚举"),
    REF("REF", "引用对象");

    /**
     * 类型
     */
    private final String type;
    /**
     * 名称
     */
    private final String name;

    public static boolean isValid(String type) {
        for (AiOntologyDataTypeEnum value : values()) {
            if (value.getType().equals(type)) {
                return true;
            }
        }
        return false;
    }

}
