package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyObjectTypeDO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.AiOntologyPropertyDO;

import java.util.List;
import java.util.Map;

/**
 * AI 本体-源表取值 Service 接口
 *
 * 对象类型若来自数据库表（反向建模），就能按属性的源字段取库里真实存在的值，
 * 让用户在下拉里选，而不是手打；同时可以为 AI 造数提供格式样本与兜底抽样。
 *
 * @author yudao
 */
public interface AiOntologySourceService {

    /**
     * 获得属性的可选值（来自源表 distinct 取值）
     *
     * @param objectTypeId  对象类型编号
     * @param propertyCodes 需要的属性编码；为空表示该类型下所有带源字段的属性
     * @return 属性编码 → 值列表；没有源表或没有源字段的属性不会出现在结果里
     */
    Map<String, List<String>> getPropertyOptions(Long objectTypeId, List<String> propertyCodes);

    /**
     * 获得每个属性的真实样本值（少量），用于给 AI 提示数据格式
     *
     * @param props     属性列表
     * @param perColumn 每个属性最多取几个值
     * @return 属性编码 → 样本值
     */
    Map<String, List<String>> getSampleValues(AiOntologyObjectTypeDO type, List<AiOntologyPropertyDO> props,
                                              int perColumn);

    /**
     * 从源表读取真实数据行，并按属性的源字段映射成属性值
     *
     * <p>源表解析顺序：主库 → 数据管理配置的启用外部数据源；表中有数据时随机取最多 count 条。</p>
     *
     * @param type  对象类型
     * @param props 属性列表
     * @param count 最多读取条数
     * @return 属性编码 → 值 的列表；无源表或表中无数据时返回空列表
     */
    List<Map<String, Object>> sampleRows(AiOntologyObjectTypeDO type, List<AiOntologyPropertyDO> props, int count);

}
