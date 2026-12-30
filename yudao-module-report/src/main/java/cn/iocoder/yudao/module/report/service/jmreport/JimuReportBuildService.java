package cn.iocoder.yudao.module.report.service.jmreport;

import java.util.List;
import java.util.Map;

/**
 * 积木报表构建 Service：把宽表 / SQL 转成积木报表（jimu_report + jimu_report_db + 字段）并落库
 *
 * 1. 生成的报表为标准积木报表，可在积木设计器（/jmreport/index/{id}）与预览页（/jmreport/view/{id}）打开
 * 2. 报表编码全局唯一（jimu_report.code 唯一索引）；名称、编码、说明均做长度校验
 * 3. 写入走平台主数据源（与积木报表默认数据源一致）
 *
 * @author yudao
 */
public interface JimuReportBuildService {

    /**
     * 基于建模宽表构建积木报表
     *
     * @param req 参数：modelId（必填）、name、code、description、fieldLabels（字段名 → 显示名）
     * @param userId 操作人编号
     * @return 报表信息：id、code、name、designerUrl、viewUrl 等
     */
    Map<String, Object> buildFromModel(Map<String, Object> req, Long userId);

    /**
     * 基于 SQL 构建积木报表
     *
     * @param req 参数：sql（必填，只读 SELECT）、name、code、description、fieldLabels
     * @param userId 操作人编号
     * @return 报表信息
     */
    Map<String, Object> buildFromSql(Map<String, Object> req, Long userId);

    /**
     * 报表编码是否已存在
     */
    boolean isCodeExists(String code);

    /**
     * 积木报表列表（当前租户、未删除、非模板）
     */
    List<Map<String, Object>> listReports(String keyword);

    /**
     * 积木报表详情：含数据集与字段
     */
    Map<String, Object> getReport(String id);

    /**
     * 预览报表首个数据集的数据（只读、限行数）
     */
    Map<String, Object> previewData(String id, Integer limit);

    /**
     * 删除积木报表（含数据集与字段）
     */
    void deleteReport(String id);

}
