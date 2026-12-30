package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.NumberUtil;
import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.*;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.*;
import cn.iocoder.yudao.module.ai1.dal.mysql.ontology.*;
import cn.iocoder.yudao.module.ai1.enums.ontology.AiOntologyDataTypeEnum;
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
 * AI 本体-数据 Service 实现类
 *
 * @author yudao
 */
@Service
@Validated
@Slf4j
public class AiOntologyDataServiceImpl implements AiOntologyDataService {

    @Resource
    private AiOntologyService ontologyService;
    @Resource
    private AiOntologySchemaService schemaService;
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
    private AiOntologyEnumValueMapper enumValueMapper;

    // ==================== 查询 ====================

    @Override
    public PageResult<AiOntologyObjectRespVO> getObjectPage(AiOntologyObjectPageReqVO reqVO) {
        ontologyService.validateOntologyExists(reqVO.getOntologyId());
        PageResult<AiOntologyObjectDO> pageResult = objectMapper.selectPage(reqVO);
        Map<Long, String> typeNameMap = objectTypeMapper.selectListByOntologyId(reqVO.getOntologyId()).stream()
                .collect(Collectors.toMap(AiOntologyObjectTypeDO::getId, AiOntologyObjectTypeDO::getName, (a, b) -> a));
        List<AiOntologyObjectRespVO> list = pageResult.getList().stream()
                .map(obj -> buildResp(obj, typeNameMap.get(obj.getObjectTypeId()), null)).collect(Collectors.toList());
        return new PageResult<>(list, pageResult.getTotal());
    }

    @Override
    public AiOntologyObjectRespVO getObject(Long id) {
        AiOntologyObjectDO object = validateObjectExists(id);
        AiOntologyObjectTypeDO type = objectTypeMapper.selectById(object.getObjectTypeId());
        return buildResp(object, type == null ? null : type.getName(), buildLinks(id));
    }

    // ==================== 360 视图 ====================

    @Override
    public AiOntologyObject360RespVO getObject360(Long id) {
        AiOntologyObjectDO object = validateObjectExists(id);
        AiOntologyObjectTypeDO type = objectTypeMapper.selectById(object.getObjectTypeId());
        AiOntologyObject360RespVO resp = new AiOntologyObject360RespVO();
        resp.setId(object.getId());
        resp.setOntologyId(object.getOntologyId());
        resp.setObjectTypeId(object.getObjectTypeId());
        resp.setTypeName(type == null ? null : type.getName());
        resp.setTypeCode(type == null ? null : type.getCode());
        resp.setTypeIcon(type == null ? null : type.getIcon());
        resp.setTypeColor(type == null ? null : type.getColor());
        resp.setName(object.getName());
        resp.setCode(object.getCode());
        resp.setSource(object.getSource());
        resp.setStatus(object.getStatus());
        resp.setCreateTime(object.getCreateTime());
        resp.setSyncTime(object.getSyncTime());

        // 1. 属性分组
        List<AiOntologyPropertyDO> props = object.getObjectTypeId() == null ? Collections.emptyList()
                : propertyMapper.selectListByObjectTypeId(object.getObjectTypeId());
        Map<String, Object> values = object.getProperties() == null ? Collections.emptyMap() : object.getProperties();
        Map<Long, Map<String, String>> enumLabelMap = loadEnumLabelMap(props);
        Map<Long, String> objectTypeNameMap = objectTypeMapper.selectListByOntologyId(object.getOntologyId()).stream()
                .collect(Collectors.toMap(AiOntologyObjectTypeDO::getId, AiOntologyObjectTypeDO::getName, (a, b) -> a));

        Map<String, List<AiOntologyObject360RespVO.PropertyItem>> grouped = new LinkedHashMap<>();
        grouped.put("基本信息", new ArrayList<>());
        grouped.put("业务属性", new ArrayList<>());
        grouped.put("时间信息", new ArrayList<>());
        grouped.put("关联引用", new ArrayList<>());
        int filled = 0;
        for (AiOntologyPropertyDO prop : props) {
            AiOntologyObject360RespVO.PropertyItem item = new AiOntologyObject360RespVO.PropertyItem();
            item.setCode(prop.getCode());
            item.setName(prop.getName());
            item.setDataType(prop.getDataType());
            item.setRequired(prop.getRequired());
            item.setEnumId(prop.getEnumId());
            item.setRefObjectTypeId(prop.getRefObjectTypeId());
            if (prop.getRefObjectTypeId() != null) {
                item.setRefObjectTypeName(objectTypeNameMap.get(prop.getRefObjectTypeId()));
            }
            Object raw = values.get(prop.getCode());
            boolean isFilled = raw != null && StrUtil.isNotBlank(String.valueOf(raw));
            item.setFilled(isFilled);
            item.setValue(raw);
            item.setDisplayValue(buildDisplayValue(prop, raw, enumLabelMap));
            if (isFilled) {
                filled++;
            }
            grouped.get(resolveGroupName(prop, type)).add(item);
        }
        resp.setTotalProperties(props.size());
        resp.setFilledProperties(filled);
        resp.setCompleteness(props.isEmpty() ? 100 : Math.round(filled * 100f / props.size()));
        resp.setPropertyGroups(grouped.entrySet().stream()
                .filter(e -> CollUtil.isNotEmpty(e.getValue()))
                .map(e -> {
                    AiOntologyObject360RespVO.PropertyGroup group = new AiOntologyObject360RespVO.PropertyGroup();
                    group.setGroupName(e.getKey());
                    group.setProperties(e.getValue());
                    return group;
                }).collect(Collectors.toList()));

        // 2. 关联对象分组
        List<AiOntologyLinkDO> links = linkMapper.selectListByObjectId(id);
        resp.setLinkCount(links.size());
        resp.setLinkGroups(buildLinkGroups(object, links, objectTypeNameMap));
        return resp;
    }

    /**
     * 属性分组：主键与必填项归「基本信息」，引用类型归「关联引用」，日期时间归「时间信息」，其余归「业务属性」
     */
    private String resolveGroupName(AiOntologyPropertyDO prop, AiOntologyObjectTypeDO type) {
        if (Objects.equals(prop.getCode(), type == null ? null : type.getPrimaryPropertyCode()) || Boolean.TRUE.equals(prop.getRequired())) {
            return "基本信息";
        }
        if (AiOntologyDataTypeEnum.REF.getType().equals(prop.getDataType())) {
            return "关联引用";
        }
        if (AiOntologyDataTypeEnum.DATE.getType().equals(prop.getDataType())
                || AiOntologyDataTypeEnum.DATETIME.getType().equals(prop.getDataType())) {
            return "时间信息";
        }
        return "业务属性";
    }

    private Map<Long, Map<String, String>> loadEnumLabelMap(List<AiOntologyPropertyDO> props) {
        Set<Long> enumIds = props.stream().map(AiOntologyPropertyDO::getEnumId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, Map<String, String>> result = new HashMap<>();
        for (Long enumId : enumIds) {
            Map<String, String> labels = new HashMap<>();
            for (AiOntologyEnumValueDO value : enumValueMapper.selectListByEnumId(enumId)) {
                labels.put(value.getValue(), value.getLabel());
            }
            result.put(enumId, labels);
        }
        return result;
    }

    private String buildDisplayValue(AiOntologyPropertyDO prop, Object raw, Map<Long, Map<String, String>> enumLabelMap) {
        if (raw == null) {
            return "";
        }
        if (prop.getEnumId() != null && enumLabelMap.containsKey(prop.getEnumId())) {
            String label = enumLabelMap.get(prop.getEnumId()).get(String.valueOf(raw));
            if (StrUtil.isNotBlank(label)) {
                return label;
            }
        }
        return String.valueOf(raw);
    }

    private List<AiOntologyObject360RespVO.LinkGroup> buildLinkGroups(AiOntologyObjectDO object, List<AiOntologyLinkDO> links,
                                                                      Map<Long, String> objectTypeNameMap) {
        if (CollUtil.isEmpty(links)) {
            return Collections.emptyList();
        }
        Map<Long, AiOntologyLinkTypeDO> linkTypeMap = linkTypeMapper.selectListByOntologyId(object.getOntologyId()).stream()
                .collect(Collectors.toMap(AiOntologyLinkTypeDO::getId, t -> t, (a, b) -> a));
        Set<Long> peerIds = links.stream()
                .map(l -> Objects.equals(l.getSourceObjectId(), object.getId()) ? l.getTargetObjectId() : l.getSourceObjectId())
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, AiOntologyObjectDO> peerMap = peerIds.stream()
                .map(objectMapper::selectById).filter(Objects::nonNull)
                .collect(Collectors.toMap(AiOntologyObjectDO::getId, o -> o, (a, b) -> a));
        Map<Long, AiOntologyObjectTypeDO> typeMap = peerMap.values().stream()
                .map(AiOntologyObjectDO::getObjectTypeId).filter(Objects::nonNull).distinct()
                .map(objectTypeMapper::selectById).filter(Objects::nonNull)
                .collect(Collectors.toMap(AiOntologyObjectTypeDO::getId, t -> t, (a, b) -> a));

        Map<Long, AiOntologyObject360RespVO.LinkGroup> groupMap = new LinkedHashMap<>();
        Map<Long, Set<String>> directionMap = new HashMap<>();
        for (AiOntologyLinkDO link : links) {
            boolean out = Objects.equals(link.getSourceObjectId(), object.getId());
            Long peerId = out ? link.getTargetObjectId() : link.getSourceObjectId();
            AiOntologyObjectDO peer = peerMap.get(peerId);
            AiOntologyLinkTypeDO linkType = linkTypeMap.get(link.getLinkTypeId());
            AiOntologyObject360RespVO.LinkGroup group = groupMap.computeIfAbsent(link.getLinkTypeId(), k -> {
                AiOntologyObject360RespVO.LinkGroup g = new AiOntologyObject360RespVO.LinkGroup();
                g.setLinkTypeId(k);
                g.setLinkTypeName(linkType == null ? null : linkType.getName());
                g.setLinkTypeCode(linkType == null ? null : linkType.getCode());
                g.setCardinality(linkType == null ? null : linkType.getCardinality());
                g.setItems(new ArrayList<>());
                return g;
            });
            directionMap.computeIfAbsent(link.getLinkTypeId(), k -> new HashSet<>()).add(out ? "OUT" : "IN");
            AiOntologyObject360RespVO.LinkItem item = new AiOntologyObject360RespVO.LinkItem();
            item.setLinkId(link.getId());
            item.setPeerId(peerId);
            item.setPeerName(peer == null ? null : peer.getName());
            item.setPeerCode(peer == null ? null : peer.getCode());
            item.setDirection(out ? "OUT" : "IN");
            if (peer != null) {
                AiOntologyObjectTypeDO peerType = typeMap.get(peer.getObjectTypeId());
                item.setPeerTypeName(peerType == null ? null : peerType.getName());
                item.setPeerTypeIcon(peerType == null ? null : peerType.getIcon());
                item.setPeerTypeColor(peerType == null ? null : peerType.getColor());
            } else if (objectTypeNameMap != null) {
                item.setPeerTypeName(null);
            }
            group.getItems().add(item);
        }
        List<AiOntologyObject360RespVO.LinkGroup> result = new ArrayList<>(groupMap.values());
        result.forEach(g -> {
            Set<String> dirs = directionMap.getOrDefault(g.getLinkTypeId(), Collections.emptySet());
            g.setDirection(dirs.size() > 1 ? "MIXED" : dirs.iterator().next());
            g.setCount(g.getItems().size());
        });
        return result;
    }

    @Override
    public List<AiOntologyObjectRespVO> getObjectSimpleList(Long objectTypeId, String keyword) {
        List<AiOntologyObjectDO> objects = objectMapper.selectListByObjectTypeId(objectTypeId);
        AiOntologyObjectTypeDO type = objectTypeMapper.selectById(objectTypeId);
        String typeName = type == null ? null : type.getName();
        return objects.stream()
                .filter(obj -> StrUtil.isBlank(keyword)
                        || StrUtil.containsIgnoreCase(obj.getName(), keyword)
                        || StrUtil.containsIgnoreCase(obj.getCode(), keyword))
                .limit(50)
                .map(obj -> buildResp(obj, typeName, null)).collect(Collectors.toList());
    }

    private AiOntologyObjectRespVO buildResp(AiOntologyObjectDO object, String typeName,
                                             List<AiOntologyObjectRespVO.LinkVO> links) {
        AiOntologyObjectRespVO respVO = new AiOntologyObjectRespVO();
        respVO.setId(object.getId());
        respVO.setOntologyId(object.getOntologyId());
        respVO.setObjectTypeId(object.getObjectTypeId());
        respVO.setTypeName(typeName);
        respVO.setName(object.getName());
        respVO.setCode(object.getCode());
        respVO.setProperties(object.getProperties());
        respVO.setSource(object.getSource());
        respVO.setStatus(object.getStatus());
        respVO.setSyncTime(object.getSyncTime());
        respVO.setCreateTime(object.getCreateTime());
        respVO.setLinks(links);
        return respVO;
    }

    /**
     * 组装实例的关联关系（含对端信息），用于详情抽屉
     */
    private List<AiOntologyObjectRespVO.LinkVO> buildLinks(Long objectId) {
        List<AiOntologyLinkDO> links = linkMapper.selectListByObjectId(objectId);
        if (CollUtil.isEmpty(links)) {
            return Collections.emptyList();
        }
        Set<Long> linkTypeIds = links.stream().map(AiOntologyLinkDO::getLinkTypeId).collect(Collectors.toSet());
        Map<Long, AiOntologyLinkTypeDO> linkTypeMap = linkTypeIds.stream()
                .map(linkTypeMapper::selectById).filter(Objects::nonNull)
                .collect(Collectors.toMap(AiOntologyLinkTypeDO::getId, t -> t));
        Set<Long> peerIds = new HashSet<>();
        links.forEach(l -> {
            peerIds.add(l.getSourceObjectId());
            peerIds.add(l.getTargetObjectId());
        });
        Map<Long, AiOntologyObjectDO> peerMap = peerIds.stream()
                .map(objectMapper::selectById).filter(Objects::nonNull)
                .collect(Collectors.toMap(AiOntologyObjectDO::getId, o -> o));
        // 对端类型名称
        Map<Long, String> typeNameMap = peerMap.values().stream()
                .map(AiOntologyObjectDO::getObjectTypeId).distinct()
                .map(objectTypeMapper::selectById).filter(Objects::nonNull)
                .collect(Collectors.toMap(AiOntologyObjectTypeDO::getId, AiOntologyObjectTypeDO::getName));

        List<AiOntologyObjectRespVO.LinkVO> result = new ArrayList<>();
        for (AiOntologyLinkDO link : links) {
            AiOntologyLinkTypeDO linkType = linkTypeMap.get(link.getLinkTypeId());
            boolean out = Objects.equals(link.getSourceObjectId(), objectId);
            Long peerId = out ? link.getTargetObjectId() : link.getSourceObjectId();
            AiOntologyObjectDO peer = peerMap.get(peerId);
            AiOntologyObjectRespVO.LinkVO vo = new AiOntologyObjectRespVO.LinkVO();
            vo.setId(link.getId());
            vo.setLinkTypeId(link.getLinkTypeId());
            vo.setLinkTypeName(linkType == null ? null : linkType.getName());
            vo.setCardinality(linkType == null ? null : linkType.getCardinality());
            vo.setDirection(out ? "OUT" : "IN");
            vo.setPeerId(peerId);
            vo.setPeerName(peer == null ? null : peer.getName());
            vo.setPeerTypeName(peer == null ? null : typeNameMap.get(peer.getObjectTypeId()));
            result.add(vo);
        }
        return result;
    }

    // ==================== 新增 / 更新 / 删除 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createObject(AiOntologyObjectSaveReqVO reqVO) {
        ontologyService.validateOntologyExists(reqVO.getOntologyId());
        AiOntologyObjectTypeDO type = schemaService.validateObjectTypeExists(reqVO.getObjectTypeId());
        List<AiOntologyPropertyDO> props = propertyMapper.selectListByObjectTypeId(type.getId());
        Map<String, Object> properties = normalizeProperties(reqVO.getProperties(), props);
        validateRequired(properties, props);
        validateCodeUnique(type.getId(), reqVO.getCode(), null);

        AiOntologyObjectDO object = new AiOntologyObjectDO();
        object.setOntologyId(reqVO.getOntologyId());
        object.setObjectTypeId(type.getId());
        object.setCode(StrUtil.trim(reqVO.getCode()));
        object.setProperties(properties);
        object.setName(buildName(type, props, properties, object.getCode()));
        object.setSource(StrUtil.blankToDefault(StrUtil.trim(reqVO.getSource()), "MANUAL"));
        object.setStatus(0);
        objectMapper.insert(object);
        saveLinks(object, reqVO.getLinks());
        return object.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateObject(AiOntologyObjectSaveReqVO reqVO) {
        AiOntologyObjectDO old = validateObjectExists(reqVO.getId());
        AiOntologyObjectTypeDO type = schemaService.validateObjectTypeExists(old.getObjectTypeId());
        if (!Objects.equals(old.getObjectTypeId(), reqVO.getObjectTypeId())) {
            throw exception(ONTOLOGY_OBJECT_TYPE_NOT_EXISTS);
        }
        List<AiOntologyPropertyDO> props = propertyMapper.selectListByObjectTypeId(type.getId());
        Map<String, Object> properties = normalizeProperties(reqVO.getProperties(), props);
        validateRequired(properties, props);
        validateCodeUnique(type.getId(), reqVO.getCode(), old.getId());

        AiOntologyObjectDO updateObj = new AiOntologyObjectDO();
        updateObj.setId(old.getId());
        updateObj.setCode(StrUtil.trim(reqVO.getCode()));
        updateObj.setProperties(properties);
        updateObj.setName(buildName(type, props, properties, reqVO.getCode()));
        objectMapper.updateById(updateObj);
        // 关系：只补增，不删除。原因：同一条关系可能由两端实例共同呈现，
        // 若在保存时按当前实例全量覆盖，会误删对端维护的关系。删除请在实例详情里逐条操作。
        saveLinks(old, reqVO.getLinks());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteObject(Long id) {
        validateObjectExists(id);
        linkMapper.deleteByObjectId(id);
        objectMapper.deleteById(id);
    }

    @Override
    public void deleteLink(Long id) {
        if (id == null || linkMapper.selectById(id) == null) {
            return;
        }
        linkMapper.deleteById(id);
    }

    private AiOntologyObjectDO validateObjectExists(Long id) {
        AiOntologyObjectDO object = id == null ? null : objectMapper.selectById(id);
        if (object == null) {
            throw exception(ONTOLOGY_OBJECT_NOT_EXISTS);
        }
        return object;
    }

    private void validateCodeUnique(Long objectTypeId, String code, Long excludeId) {
        if (StrUtil.isBlank(code)) {
            return;
        }
        List<AiOntologyObjectDO> exists = objectMapper.selectListByObjectTypeId(objectTypeId);
        boolean duplicated = exists.stream().anyMatch(o -> Objects.equals(StrUtil.trim(code), o.getCode())
                && !Objects.equals(o.getId(), excludeId));
        if (duplicated) {
            throw exception(ONTOLOGY_OBJECT_CODE_DUPLICATE, StrUtil.trim(code));
        }
    }

    /**
     * 按属性定义转换值：NUMBER 转数值、BOOL 转布尔、其余转字符串；未定义的键丢弃
     */
    private Map<String, Object> normalizeProperties(Map<String, Object> raw, List<AiOntologyPropertyDO> props) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) {
            return result;
        }
        Map<String, AiOntologyPropertyDO> propMap = props.stream()
                .collect(Collectors.toMap(AiOntologyPropertyDO::getCode, p -> p, (a, b) -> a));
        for (Map.Entry<String, Object> entry : raw.entrySet()) {
            AiOntologyPropertyDO prop = propMap.get(entry.getKey());
            if (prop == null) {
                continue;
            }
            Object value = entry.getValue();
            if (value == null || StrUtil.isEmptyIfStr(value)) {
                continue;
            }
            String dataType = prop.getDataType();
            if (AiOntologyDataTypeEnum.NUMBER.getType().equals(dataType)) {
                String text = String.valueOf(value).trim();
                result.put(entry.getKey(), NumberUtil.isNumber(text) ? NumberUtil.parseNumber(text) : text);
            } else if (AiOntologyDataTypeEnum.BOOL.getType().equals(dataType)) {
                result.put(entry.getKey(), "true".equalsIgnoreCase(String.valueOf(value)) || "1".equals(String.valueOf(value)));
            } else {
                result.put(entry.getKey(), String.valueOf(value).trim());
            }
        }
        return result;
    }

    private void validateRequired(Map<String, Object> properties, List<AiOntologyPropertyDO> props) {
        for (AiOntologyPropertyDO prop : props) {
            if (Boolean.TRUE.equals(prop.getRequired()) && StrUtil.isEmptyIfStr(properties.get(prop.getCode()))) {
                throw exception(ONTOLOGY_PROPERTY_REQUIRED_MISSING, 0, prop.getName());
            }
        }
    }

    /**
     * 实例名称：标题属性 -> 第一个文本属性 -> 业务主键 -> 类型名
     */
    private String buildName(AiOntologyObjectTypeDO type, List<AiOntologyPropertyDO> props,
                             Map<String, Object> properties, String code) {
        String primary = type.getPrimaryPropertyCode();
        if (StrUtil.isNotBlank(primary) && properties.get(primary) != null) {
            return String.valueOf(properties.get(primary));
        }
        for (AiOntologyPropertyDO prop : props) {
            if (AiOntologyDataTypeEnum.TEXT.getType().equals(prop.getDataType())
                    && properties.get(prop.getCode()) != null) {
                return String.valueOf(properties.get(prop.getCode()));
            }
        }
        if (StrUtil.isNotBlank(code)) {
            return code;
        }
        return type.getName();
    }

    @Override
    public void createLinks(Long ontologyId, Long objectId, List<AiOntologyObjectSaveReqVO.LinkItem> links) {
        if (objectId == null) {
            return;
        }
        saveLinks(ontologyId, objectId, links);
    }

    private void saveLinks(AiOntologyObjectDO object, List<AiOntologyObjectSaveReqVO.LinkItem> links) {
        saveLinks(object.getOntologyId(), object.getId(), links);
    }

    private void saveLinks(Long ontologyId, Long objectId, List<AiOntologyObjectSaveReqVO.LinkItem> links) {
        if (CollUtil.isEmpty(links)) {
            return;
        }
        for (AiOntologyObjectSaveReqVO.LinkItem item : links) {
            if (item.getLinkTypeId() == null || item.getObjectId() == null
                    || Objects.equals(item.getObjectId(), objectId)) {
                continue;
            }
            AiOntologyLinkTypeDO linkType = linkTypeMapper.selectById(item.getLinkTypeId());
            if (linkType == null) {
                continue;
            }
            Long sourceId = Boolean.TRUE.equals(item.getPeerAsSource()) ? item.getObjectId() : objectId;
            Long targetId = Boolean.TRUE.equals(item.getPeerAsSource()) ? objectId : item.getObjectId();
            // 已存在同一三元组则跳过，保证重复保存不产生重复关系
            if (linkMapper.selectByTriple(item.getLinkTypeId(), sourceId, targetId) != null) {
                continue;
            }
            AiOntologyLinkDO link = new AiOntologyLinkDO();
            link.setOntologyId(ontologyId);
            link.setLinkTypeId(item.getLinkTypeId());
            link.setSourceObjectId(sourceId);
            link.setTargetObjectId(targetId);
            linkMapper.insert(link);
        }
    }

    // ==================== 图谱 ====================

    @Override
    public AiOntologyGraphRespVO getGraph(Long ontologyId, List<Long> objectTypeIds, Integer limit) {
        ontologyService.validateOntologyExists(ontologyId);
        int max = limit == null || limit <= 0 ? 500 : Math.min(limit, 2000);
        List<AiOntologyObjectDO> objects = objectMapper.selectListByOntologyId(ontologyId, max * 3);
        if (CollUtil.isNotEmpty(objectTypeIds)) {
            Set<Long> typeIdSet = new HashSet<>(objectTypeIds);
            objects = objects.stream().filter(o -> typeIdSet.contains(o.getObjectTypeId())).collect(Collectors.toList());
        }
        boolean truncated = objects.size() > max;
        if (truncated) {
            objects = objects.subList(0, max);
        }
        Map<Long, AiOntologyObjectTypeDO> typeMap = objectTypeMapper.selectListByOntologyId(ontologyId).stream()
                .collect(Collectors.toMap(AiOntologyObjectTypeDO::getId, t -> t, (a, b) -> a));

        List<AiOntologyGraphRespVO.Node> nodes = new ArrayList<>(objects.size());
        Set<Long> nodeIds = new HashSet<>();
        for (AiOntologyObjectDO object : objects) {
            AiOntologyObjectTypeDO type = typeMap.get(object.getObjectTypeId());
            AiOntologyGraphRespVO.Node node = new AiOntologyGraphRespVO.Node();
            node.setId(object.getId());
            node.setLabel(StrUtil.blankToDefault(object.getName(), StrUtil.blankToDefault(object.getCode(), "#" + object.getId())));
            node.setTypeId(object.getObjectTypeId());
            node.setTypeName(type == null ? null : type.getName());
            node.setTypeCode(type == null ? null : type.getCode());
            node.setColor(type == null ? "#409eff" : StrUtil.blankToDefault(type.getColor(), "#409eff"));
            node.setProperties(object.getProperties());
            nodes.add(node);
            nodeIds.add(object.getId());
        }

        List<AiOntologyGraphRespVO.Edge> edges = new ArrayList<>();
        for (AiOntologyLinkDO link : linkMapper.selectListByOntologyId(ontologyId)) {
            if (!nodeIds.contains(link.getSourceObjectId()) || !nodeIds.contains(link.getTargetObjectId())) {
                continue;
            }
            AiOntologyLinkTypeDO linkType = linkTypeMapper.selectById(link.getLinkTypeId());
            AiOntologyGraphRespVO.Edge edge = new AiOntologyGraphRespVO.Edge();
            edge.setId(link.getId());
            edge.setSource(link.getSourceObjectId());
            edge.setTarget(link.getTargetObjectId());
            edge.setLinkTypeId(link.getLinkTypeId());
            edge.setLabel(linkType == null ? "关联" : linkType.getName());
            edge.setCardinality(linkType == null ? null : linkType.getCardinality());
            edges.add(edge);
        }

        AiOntologyGraphRespVO respVO = new AiOntologyGraphRespVO();
        respVO.setNodes(nodes);
        respVO.setEdges(edges);
        respVO.setTotalNodes(objectMapper.selectCountByOntologyId(ontologyId));
        respVO.setTruncated(truncated);
        return respVO;
    }

    // ==================== 导入 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiOntologyImportRespVO importObjects(AiOntologyImportReqVO reqVO) {
        ontologyService.validateOntologyExists(reqVO.getOntologyId());
        AiOntologyObjectTypeDO type = schemaService.validateObjectTypeExists(reqVO.getObjectTypeId());
        List<AiOntologyPropertyDO> props = propertyMapper.selectListByObjectTypeId(type.getId());
        if (props.isEmpty()) {
            return new AiOntologyImportRespVO(0, 0, Collections.singletonList("该对象类型没有定义属性，无法导入"));
        }
        List<List<String>> rows = parseCsv(reqVO.getContent());
        if (rows.size() < 2) {
            throw exception(ONTOLOGY_IMPORT_HEADER_INVALID);
        }
        List<String> header = rows.get(0).stream().map(String::trim).collect(Collectors.toList());
        Map<String, AiOntologyPropertyDO> propMap = props.stream()
                .collect(Collectors.toMap(AiOntologyPropertyDO::getCode, p -> p, (a, b) -> a));
        // code 为业务主键列，不算未知表头
        List<String> unknown = header.stream()
                .filter(h -> StrUtil.isNotBlank(h) && !"code".equalsIgnoreCase(h) && !propMap.containsKey(h))
                .collect(Collectors.toList());

        int success = 0;
        List<String> errors = new ArrayList<>();
        List<AiOntologyObjectDO> exists = objectMapper.selectListByObjectTypeId(type.getId());
        Map<String, AiOntologyObjectDO> codeMap = exists.stream().filter(o -> StrUtil.isNotBlank(o.getCode()))
                .collect(Collectors.toMap(AiOntologyObjectDO::getCode, o -> o, (a, b) -> a));

        for (int i = 1; i < rows.size(); i++) {
            List<String> row = rows.get(i);
            if (row.stream().allMatch(StrUtil::isBlank)) {
                continue;
            }
            Map<String, Object> raw = new HashMap<>();
            for (int j = 0; j < header.size(); j++) {
                if (StrUtil.isBlank(header.get(j))) {
                    continue;
                }
                raw.put(header.get(j), j < row.size() ? row.get(j) : null);
            }
            Map<String, Object> properties = normalizeProperties(raw, props);
            // 必填校验
            AiOntologyPropertyDO missing = props.stream()
                    .filter(p -> Boolean.TRUE.equals(p.getRequired()) && StrUtil.isEmptyIfStr(properties.get(p.getCode())))
                    .findFirst().orElse(null);
            if (missing != null) {
                errors.add(StrUtil.format("第 {} 行：属性「{}」不能为空", i + 1, missing.getName()));
                continue;
            }
            String code = StrUtil.trimToEmpty(String.valueOf(raw.getOrDefault("code", "")));
            AiOntologyObjectDO exist = StrUtil.isBlank(code) ? null : codeMap.get(code);
            try {
                if (exist != null) {
                    if (!Boolean.TRUE.equals(reqVO.getOverwrite())) {
                        errors.add(StrUtil.format("第 {} 行：业务主键「{}」已存在，未覆盖", i + 1, code));
                        continue;
                    }
                    AiOntologyObjectDO updateObj = new AiOntologyObjectDO();
                    updateObj.setId(exist.getId());
                    updateObj.setCode(code);
                    updateObj.setProperties(properties);
                    updateObj.setName(buildName(type, props, properties, code));
                    objectMapper.updateById(updateObj);
                } else {
                    AiOntologyObjectDO object = new AiOntologyObjectDO();
                    object.setOntologyId(reqVO.getOntologyId());
                    object.setObjectTypeId(type.getId());
                    object.setCode(StrUtil.isBlank(code) ? null : code);
                    object.setProperties(properties);
                    object.setName(buildName(type, props, properties, object.getCode()));
                    object.setSource("IMPORT");
                    object.setStatus(0);
                    objectMapper.insert(object);
                    // 同步到内存索引，保证同批次内的重复主键也能被识别
                    if (StrUtil.isNotBlank(code)) {
                        codeMap.put(code, object);
                    }
                }
                success++;
            } catch (Exception e) {
                errors.add(StrUtil.format("第 {} 行：{}", i + 1, e.getMessage()));
            }
        }
        if (!unknown.isEmpty()) {
            errors.add(0, "以下表头不是该对象类型的属性，已忽略：" + String.join("、", unknown));
        }
        List<String> limited = errors.size() > 30 ? errors.subList(0, 30) : errors;
        return new AiOntologyImportRespVO(success, errors.size(), limited);
    }

    /**
     * 极简 CSV 解析：支持逗号分隔、双引号包裹、引号内逗号与换行
     */
    private List<List<String>> parseCsv(String content) {
        List<List<String>> rows = new ArrayList<>();
        if (StrUtil.isBlank(content)) {
            return rows;
        }
        String text = content.replace("\r\n", "\n").replace("\r", "\n");
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean inQuote = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inQuote) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        inQuote = false;
                    }
                } else {
                    cell.append(c);
                }
            } else if (c == '"') {
                inQuote = true;
            } else if (c == ',') {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (c == '\n') {
                row.add(cell.toString());
                cell.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
            } else {
                cell.append(c);
            }
        }
        if (cell.length() > 0 || !row.isEmpty()) {
            row.add(cell.toString());
            rows.add(row);
        }
        return rows;
    }

}
