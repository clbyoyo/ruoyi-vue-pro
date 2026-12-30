package cn.iocoder.yudao.module.ai1.service.ontology;

import java.util.List;
import java.util.Map;

/**
 * 本体应用场景 Service 接口
 *
 * <p>支持以已有场景为模板复制初始化新场景（如从「招采监督」派生「财务监督」），
 * 自定义场景配置，并挂载到指定菜单目录。</p>
 *
 * @author yudao
 */
public interface AiOntologySceneAppService {

    /** 场景应用列表（含本体规模、挂载目录、访问路径） */
    List<Map<String, Object>> list();

    /** 场景应用详情 */
    Map<String, Object> get(Long id);

    /** 按当前前端路由地址解析场景上下文（返回 ontologyId / config / basePath） */
    Map<String, Object> resolveByPath(String path);

    /** 可作为挂载目录的菜单树选项 */
    List<Map<String, Object>> mountOptions();

    /** 场景页面清单与复制选项元数据 */
    Map<String, Object> meta();

    /** 复制初始化新场景 */
    Map<String, Object> copy(Map<String, Object> req);

    /** 自定义配置（名称/图标/主题/描述/页面开关/挂载目录/启停） */
    Map<String, Object> update(Map<String, Object> req);

    /** 删除派生场景（模板场景不可删） */
    Boolean delete(Long id);

    /** 从来源场景重新复制数据到已有派生场景（数据构建页「一键重建」） */
    Map<String, Object> rebuild(Long ontologyId);

    /** 将场景的数据绑定到指定本体（主题）；模板场景不可更换 */
    Map<String, Object> bindOntology(Long appId, Long ontologyId);
}
