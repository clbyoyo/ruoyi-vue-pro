package cn.iocoder.yudao.module.ai1.enums.ontology;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 本体关系基数枚举
 *
 * @author yudao
 */
@Getter
@AllArgsConstructor
public enum AiOntologyCardinalityEnum {

    ONE_TO_ONE("1:1", "一对一"),
    ONE_TO_MANY("1:N", "一对多"),
    MANY_TO_ONE("N:1", "多对一"),
    MANY_TO_MANY("N:N", "多对多");

    /**
     * 基数
     */
    private final String cardinality;
    /**
     * 名称
     */
    private final String name;

    public static boolean isValid(String cardinality) {
        for (AiOntologyCardinalityEnum value : values()) {
            if (value.getCardinality().equals(cardinality)) {
                return true;
            }
        }
        return false;
    }

}
