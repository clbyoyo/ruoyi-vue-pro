package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyCheckRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyPageReqVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyRespVO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.*;
import cn.iocoder.yudao.module.ai1.dal.mysql.ontology.*;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.ai1.enums.ErrorCodeConstants.*;

/**
 * AI 本体 Service 实现类
 *
 * @author yudao
 */
@Service
@Validated
@Slf4j
public class AiOntologyServiceImpl implements AiOntologyService {

    @Resource
    private AiOntologyMapper ontologyMapper;
    @Resource
    private AiOntologyObjectTypeMapper objectTypeMapper;
    @Resource
    private AiOntologyPropertyMapper propertyMapper;
    @Resource
    private AiOntologyLinkTypeMapper linkTypeMapper;
    @Resource
    private AiOntologyObjectMapper objectMapper;
    @Resource
    private AiOntologyLinkMapper linkMapper;
    @Resource
    private AiOntologyEnumMapper enumMapper;
    @Resource
    private AiOntologyEnumValueMapper enumValueMapper;

    @Override
    public Long createOntology(AiOntologyDO createReqVO) {
        // 校验编码唯一
        if (ontologyMapper.selectByCode(createReqVO.getCode()) != null) {
            throw exception(ONTOLOGY_CODE_DUPLICATE, createReqVO.getCode());
        }
        createReqVO.setId(null);
        if (createReqVO.getStatus() == null) {
            createReqVO.setStatus(0);
        }
        ontologyMapper.insert(createReqVO);
        return createReqVO.getId();
    }

    @Override
    public void updateOntology(AiOntologyDO updateReqVO) {
        validateOntologyExists(updateReqVO.getId());
        AiOntologyDO byCode = ontologyMapper.selectByCode(updateReqVO.getCode());
        if (byCode != null && !byCode.getId().equals(updateReqVO.getId())) {
            throw exception(ONTOLOGY_CODE_DUPLICATE, updateReqVO.getCode());
        }
        ontologyMapper.updateById(updateReqVO);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteOntology(Long id) {
        validateOntologyExists(id);
        // 级联删除：实例关系 -> 实例 -> 关系类型 -> 属性 -> 对象类型 -> 枚举值 -> 枚举 -> 本体
        linkMapper.deleteByOntologyId(id);
        objectMapper.deleteByOntologyId(id);
        linkTypeMapper.deleteByOntologyId(id);
        propertyMapper.deleteByOntologyId(id);
        objectTypeMapper.delete(AiOntologyObjectTypeDO::getOntologyId, id);
        enumValueMapper.deleteByOntologyId(id);
        enumMapper.deleteByOntologyId(id);
        ontologyMapper.deleteById(id);
    }

    @Override
    public AiOntologyDO getOntology(Long id) {
        return ontologyMapper.selectById(id);
    }

    @Override
    public AiOntologyDO validateOntologyExists(Long id) {
        AiOntologyDO ontology = id == null ? null : ontologyMapper.selectById(id);
        if (ontology == null) {
            throw exception(ONTOLOGY_NOT_EXISTS);
        }
        return ontology;
    }

    @Override
    public PageResult<AiOntologyDO> getOntologyPage(AiOntologyPageReqVO reqVO) {
        return ontologyMapper.selectPage(reqVO);
    }

    @Override
    public List<AiOntologyRespVO> getOntologyList() {
        return CollUtil.emptyIfNull(ontologyMapper.selectListAll()).stream()
                .map(this::buildOntologyResp).collect(Collectors.toList());
    }

    @Override
    public AiOntologyRespVO getOntologyInfo(Long id) {
        return buildOntologyResp(validateOntologyExists(id));
    }

    private AiOntologyRespVO buildOntologyResp(AiOntologyDO ontology) {
        AiOntologyRespVO respVO = BeanUtils.toBean(ontology, AiOntologyRespVO.class);
        respVO.setObjectTypeCount(objectTypeMapper.selectCountByOntologyId(ontology.getId()));
        respVO.setLinkTypeCount(linkTypeMapper.selectCountByOntologyId(ontology.getId()));
        respVO.setObjectCount(objectMapper.selectCountByOntologyId(ontology.getId()));
        respVO.setLinkCount(linkMapper.selectCount(AiOntologyLinkDO::getOntologyId, ontology.getId()));
        return respVO;
    }

    // ==================== 模型校验 ====================

    @Override
    public AiOntologyCheckRespVO checkOntology(Long id) {
        validateOntologyExists(id);
        List<AiOntologyObjectTypeDO> types = objectTypeMapper.selectListByOntologyId(id);
        List<AiOntologyLinkTypeDO> linkTypes = linkTypeMapper.selectListByOntologyId(id);
        List<AiOntologyPropertyDO> properties = propertyMapper.selectListByOntologyId(id);
        Map<Long, List<AiOntologyPropertyDO>> propsByType = properties.stream()
                .collect(Collectors.groupingBy(AiOntologyPropertyDO::getObjectTypeId));
        Set<Long> typeIds = types.stream().map(AiOntologyObjectTypeDO::getId).collect(Collectors.toSet());

        List<AiOntologyCheckRespVO.Item> issues = new ArrayList<>();
        // 1. 没有任何对象类型
        if (types.isEmpty()) {
            issues.add(new AiOntologyCheckRespVO.Item("ERROR", "本体为空", "当前本体还没有任何对象类型，至少需要定义 1 个对象类型", null));
        }
        // 2. 逐个对象类型检查
        for (AiOntologyObjectTypeDO type : types) {
            List<AiOntologyPropertyDO> typeProps = propsByType.getOrDefault(type.getId(), Collections.emptyList());
            if (typeProps.isEmpty()) {
                issues.add(new AiOntologyCheckRespVO.Item("WARN", "对象类型无属性",
                        StrUtil.format("「{}」没有定义任何属性，无法录入实例数据", type.getName()), type.getId()));
            } else if (typeProps.stream().noneMatch(p -> "TEXT".equals(p.getDataType()))) {
                issues.add(new AiOntologyCheckRespVO.Item("WARN", "缺少文本属性",
                        StrUtil.format("「{}」没有文本类型属性，无法自动生成实例名称", type.getName()), type.getId()));
            }
            // 孤立类型
            if (types.size() > 1 && linkTypes.stream().noneMatch(lt ->
                    type.getId().equals(lt.getSourceObjectTypeId()) || type.getId().equals(lt.getTargetObjectTypeId()))) {
                issues.add(new AiOntologyCheckRespVO.Item("WARN", "孤立对象类型",
                        StrUtil.format("「{}」没有与任何其他类型建立关系，在图谱中会成为孤岛", type.getName()), type.getId()));
            }
            // 实例数与必填缺失
            List<AiOntologyObjectDO> objects = objectMapper.selectListByObjectTypeId(type.getId());
            if (objects.isEmpty()) {
                issues.add(new AiOntologyCheckRespVO.Item("INFO", "暂无实例",
                        StrUtil.format("「{}」还没有录入实例数据", type.getName()), type.getId()));
            } else {
                List<AiOntologyPropertyDO> requiredProps = typeProps.stream()
                        .filter(p -> Boolean.TRUE.equals(p.getRequired())).collect(Collectors.toList());
                long missing = objects.stream().filter(obj -> requiredProps.stream().anyMatch(p ->
                        obj.getProperties() == null || obj.getProperties().get(p.getCode()) == null
                                || StrUtil.isEmptyIfStr(obj.getProperties().get(p.getCode())))).count();
                if (missing > 0) {
                    issues.add(new AiOntologyCheckRespVO.Item("WARN", "必填属性缺失",
                            StrUtil.format("「{}」有 {} 条实例缺少必填属性", type.getName(), missing), type.getId()));
                }
            }
        }
        // 3. 关系类型的源/目标是否存在
        for (AiOntologyLinkTypeDO linkType : linkTypes) {
            if (!typeIds.contains(linkType.getSourceObjectTypeId()) || !typeIds.contains(linkType.getTargetObjectTypeId())) {
                issues.add(new AiOntologyCheckRespVO.Item("ERROR", "关系类型引用已失效",
                        StrUtil.format("「{}」的源或目标对象类型已不存在，请修复该关系", linkType.getName()), null));
            }
        }

        AiOntologyCheckRespVO respVO = new AiOntologyCheckRespVO();
        respVO.setIssues(issues);
        respVO.setErrorCount((int) issues.stream().filter(i -> "ERROR".equals(i.getLevel())).count());
        respVO.setWarnCount((int) issues.stream().filter(i -> "WARN".equals(i.getLevel())).count());
        respVO.setInfoCount((int) issues.stream().filter(i -> "INFO".equals(i.getLevel())).count());
        return respVO;
    }

}
