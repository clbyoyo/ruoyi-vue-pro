package cn.iocoder.yudao.module.ai1.service.modeling;

import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * 可视化建模（DragModeler 风格画布）Service
 *
 * @author yudao
 */
public interface AiModelingService {

    // ==================== 模型 ====================

    List<Map<String, Object>> listModels(String keyword, String status);

    Map<String, Object> getModel(Long id);

    Map<String, Object> saveModel(Map<String, Object> req);

    Boolean deleteModel(Long id);

    Map<String, Object> copyModel(Long id);

    /** 更新模型分类（业务 / 主题，取值为数据字典 modeling_biz_category / modeling_topic_category 的字典值） */
    Map<String, Object> updateModelCategory(Long id, String bizCategory, String topicCategory);

    Map<String, Object> publishModel(Long id, String remark);

    /** 取消发布：已发布模型回到草稿可编辑；存在下游引用时拦截 */
    Map<String, Object> unpublishModel(Long id);

    List<Map<String, Object>> listPublishedModels();

    Map<String, Object> modelColumns(Long id);

    /** 模型发布历史版本快照 */
    List<Map<String, Object>> listModelVersions(Long modelId);

    /** 回滚指定版本为草稿（已发布模型会另建草稿，不影响已发布版本与下游引用） */
    Map<String, Object> rollbackModelVersion(Long modelId, Integer version);

    // ==================== 资源权限 ====================

    /** 某角色已勾选的资源权限 */
    Map<String, Object> getPermissions(Long roleId);

    /** 覆盖式保存角色资源权限：{roleId, items:[{resourceType, resourceKey, resourceName}]} */
    Map<String, Object> savePermissions(Map<String, Object> req);

    /** 权限页所需的角色与五类资源清单；refresh=true 强制刷新数据源表清单缓存 */
    Map<String, Object> permResources(boolean refresh);

    /** 行级权限配置弹窗所需字段：resourceType=excel（Excel 注册表）/ model（已发布模型） */
    Map<String, Object> permRowColumns(String resourceType, String resourceKey);

    // ==================== 校验 / 编译 / 预览 / 血缘 ====================

    Map<String, Object> validateGraph(Map<String, Object> graph);

    Map<String, Object> compileModel(Map<String, Object> req);

    Map<String, Object> previewModel(Map<String, Object> req);

    /** 强制停止正在执行的数据预览任务（取消 JDBC 查询并关闭连接） */
    Map<String, Object> cancelPreview(Map<String, Object> req);

    Map<String, Object> lineageModel(Map<String, Object> req);

    Map<String, Object> whitepaper(Long id);

    // ==================== 注册数据源（Excel / REST） ====================

    List<Map<String, Object>> listSources(String type);

    Map<String, Object> saveSource(Map<String, Object> req);

    Boolean deleteSource(Long id);

    Map<String, Object> testRest(Map<String, Object> req);

    Map<String, Object> parseExcel(MultipartFile file, Integer headerStartRow, Integer headerEndRow, String skipRows, String sheetName);
}
