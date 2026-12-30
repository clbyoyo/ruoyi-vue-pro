package cn.iocoder.yudao.module.ai1.service.ontology;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyVersionDiffRespVO;
import cn.iocoder.yudao.module.ai1.controller.admin.ontology.vo.AiOntologyVersionRespVO;
import cn.iocoder.yudao.module.ai1.dal.dataobject.ontology.*;
import cn.iocoder.yudao.module.ai1.dal.mysql.ontology.*;
import jakarta.annotation.Resource;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId;
import static cn.iocoder.yudao.module.ai1.enums.ErrorCodeConstants.*;

/**
 * AI 本体-版本 Service 实现类
 *
 * 快照只做只读冻结，不参与运行时查询；对比基于两份快照的编码逐层比对。
 *
 * @author yudao
 */
@Service
@Validated
@Slf4j
public class AiOntologyVersionServiceImpl implements AiOntologyVersionService {

    @Resource
    private AiOntologyService ontologyService;
    @Resource
    private AiOntologyVersionMapper versionMapper;
    @Resource
    private AiOntologyObjectTypeMapper objectTypeMapper;
    @Resource
    private AiOntologyPropertyMapper propertyMapper;
    @Resource
    private AiOntologyLinkTypeMapper linkTypeMapper;
    @Resource
    private AiOntologyEnumMapper enumMapper;
    @Resource
    private AiOntologyEnumValueMapper enumValueMapper;
    @Resource
    private AiOntologyObjectMapper objectMapper;
    @Resource
    private AiOntologyLinkMapper linkMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiOntologyVersionRespVO createSnapshot(Long ontologyId) {
        ontologyService.validateOntologyExists(ontologyId);
        Snapshot snapshot = buildSnapshot(ontologyId);

        AiOntologyVersionDO previous = versionMapper.selectLatest(ontologyId);
        AiOntologyVersionDiffRespVO diff = null;
        if (previous != null && StrUtil.isNotBlank(previous.getSnapshot())) {
            diff = computeDiff(readSnapshot(previous.getSnapshot()), snapshot);
        }

        long count = versionMapper.selectCountByOntologyId(ontologyId);
        AiOntologyVersionDO version = new AiOntologyVersionDO();
        version.setOntologyId(ontologyId);
        version.setVersion("v" + (count + 1));
        version.setSnapshot(JsonUtils.toJsonString(snapshot));
        version.setChangeLog(diff == null ? null : JsonUtils.toJsonString(diff));
        versionMapper.insert(version);

        AiOntologyVersionRespVO resp = buildResp(version, snapshot);
        resp.setChangeSummary(diff == null ? "首个版本（全量冻结）" : diff.getSummary());
        return resp;
    }

    @Override
    public List<AiOntologyVersionRespVO> getVersionList(Long ontologyId) {
        ontologyService.validateOntologyExists(ontologyId);
        List<AiOntologyVersionDO> versions = versionMapper.selectListByOntologyId(ontologyId);
        // 列表不需要返回快照正文，只解析统计与变更摘要
        return versions.stream().map(v -> {
            Snapshot snapshot = StrUtil.isBlank(v.getSnapshot()) ? null : readSnapshot(v.getSnapshot());
            AiOntologyVersionRespVO resp = buildResp(v, snapshot);
            resp.setSnapshot(null);
            if (StrUtil.isNotBlank(v.getChangeLog())) {
                AiOntologyVersionDiffRespVO diff = JsonUtils.parseObjectQuietly(v.getChangeLog(), AiOntologyVersionDiffRespVO.class);
                resp.setChangeSummary(diff == null ? null : diff.getSummary());
            } else {
                resp.setChangeSummary("首个版本（全量冻结）");
            }
            return resp;
        }).collect(Collectors.toList());
    }

    @Override
    public AiOntologyVersionRespVO getVersion(Long id) {
        AiOntologyVersionDO version = validateVersionExists(id);
        Snapshot snapshot = StrUtil.isBlank(version.getSnapshot()) ? null : readSnapshot(version.getSnapshot());
        AiOntologyVersionRespVO resp = buildResp(version, snapshot);
        resp.setSnapshot(version.getSnapshot());
        if (StrUtil.isNotBlank(version.getChangeLog())) {
            AiOntologyVersionDiffRespVO diff = JsonUtils.parseObjectQuietly(version.getChangeLog(), AiOntologyVersionDiffRespVO.class);
            resp.setChangeSummary(diff == null ? null : diff.getSummary());
        }
        return resp;
    }

    @Override
    public AiOntologyVersionDiffRespVO compare(Long versionId, Long baseVersionId) {
        AiOntologyVersionDO target = validateVersionExists(versionId);
        AiOntologyVersionDO base;
        if (baseVersionId != null) {
            base = validateVersionExists(baseVersionId);
            if (!Objects.equals(base.getOntologyId(), target.getOntologyId())) {
                throw exception(ONTOLOGY_VERSION_NOT_EXISTS);
            }
        } else {
            // 默认对比上一版本（id 更大者为新）
            List<AiOntologyVersionDO> versions = versionMapper.selectListByOntologyId(target.getOntologyId());
            base = versions.stream()
                    .filter(v -> v.getId() < target.getId())
                    .max(Comparator.comparing(AiOntologyVersionDO::getId))
                    .orElse(null);
        }
        if (base == null) {
            AiOntologyVersionDiffRespVO empty = new AiOntologyVersionDiffRespVO();
            empty.setTargetVersion(target.getVersion());
            empty.setSummary("没有更早的版本可对比");
            empty.setChanged(false);
            return empty;
        }
        AiOntologyVersionDiffRespVO diff = computeDiff(readSnapshot(base.getSnapshot()), readSnapshot(target.getSnapshot()));
        diff.setBaseVersion(base.getVersion());
        diff.setTargetVersion(target.getVersion());
        return diff;
    }

    @Override
    public void publish(Long id) {
        AiOntologyVersionDO version = validateVersionExists(id);
        version.setPublisher(String.valueOf(getLoginUserId()));
        version.setPublishTime(LocalDateTime.now());
        versionMapper.updateById(version);
    }

    @Override
    public void deleteVersion(Long id) {
        validateVersionExists(id);
        versionMapper.deleteById(id);
    }

    // ==================== 快照构建 ====================

    private Snapshot buildSnapshot(Long ontologyId) {
        List<AiOntologyObjectTypeDO> types = objectTypeMapper.selectListByOntologyId(ontologyId);
        List<AiOntologyObjectTypeDO> sortedTypes = types.stream()
                .sorted(Comparator.comparing(t -> t.getSort() == null ? 0 : t.getSort())).collect(Collectors.toList());
        Map<Long, String> typeCodeMap = sortedTypes.stream()
                .collect(Collectors.toMap(AiOntologyObjectTypeDO::getId, AiOntologyObjectTypeDO::getCode, (a, b) -> a));
        Map<Long, List<AiOntologyPropertyDO>> propertyMap = propertyMapper
                .selectListByObjectTypeIds(sortedTypes.stream().map(AiOntologyObjectTypeDO::getId).collect(Collectors.toList()))
                .stream().collect(Collectors.groupingBy(AiOntologyPropertyDO::getObjectTypeId));

        Snapshot snapshot = new Snapshot();
        List<SnapshotObjectType> snapshotTypes = new ArrayList<>();
        int propertyCount = 0;
        for (AiOntologyObjectTypeDO type : sortedTypes) {
            SnapshotObjectType item = new SnapshotObjectType();
            item.setCode(type.getCode());
            item.setName(type.getName());
            item.setIcon(type.getIcon());
            item.setColor(type.getColor());
            item.setPrimaryPropertyCode(type.getPrimaryPropertyCode());
            item.setSourceTable(type.getSourceTable());
            List<SnapshotProperty> properties = new ArrayList<>();
            for (AiOntologyPropertyDO property : CollUtil.emptyIfNull(propertyMap.get(type.getId()))) {
                SnapshotProperty p = new SnapshotProperty();
                p.setCode(property.getCode());
                p.setName(property.getName());
                p.setDataType(property.getDataType());
                p.setRequired(Boolean.TRUE.equals(property.getRequired()));
                p.setEnumId(property.getEnumId());
                p.setRefObjectTypeCode(property.getRefObjectTypeId() == null ? null : typeCodeMap.get(property.getRefObjectTypeId()));
                p.setSourceColumn(property.getSourceColumn());
                properties.add(p);
                propertyCount++;
            }
            properties.sort(Comparator.comparing(SnapshotProperty::getCode, Comparator.nullsLast(String::compareTo)));
            item.setProperties(properties);
            snapshotTypes.add(item);
        }
        snapshot.setObjectTypes(snapshotTypes);

        // 关系类型
        List<SnapshotLinkType> linkTypes = new ArrayList<>();
        for (AiOntologyLinkTypeDO linkType : linkTypeMapper.selectListByOntologyId(ontologyId)) {
            SnapshotLinkType item = new SnapshotLinkType();
            item.setCode(linkType.getCode());
            item.setName(linkType.getName());
            item.setSourceTypeCode(typeCodeMap.get(linkType.getSourceObjectTypeId()));
            item.setTargetTypeCode(typeCodeMap.get(linkType.getTargetObjectTypeId()));
            item.setCardinality(linkType.getCardinality());
            linkTypes.add(item);
        }
        snapshot.setLinkTypes(linkTypes);

        // 枚举字典
        List<SnapshotEnum> enums = new ArrayList<>();
        List<AiOntologyEnumDO> enumList = enumMapper.selectListByOntologyId(ontologyId);
        Map<Long, List<AiOntologyEnumValueDO>> enumValueMap = enumList.isEmpty() ? Collections.emptyMap()
                : enumValueMapper.selectListByEnumIds(enumList.stream().map(AiOntologyEnumDO::getId).collect(Collectors.toSet()))
                .stream().collect(Collectors.groupingBy(AiOntologyEnumValueDO::getEnumId));
        for (AiOntologyEnumDO e : enumList) {
            SnapshotEnum item = new SnapshotEnum();
            item.setCode(e.getCode());
            item.setName(e.getName());
            item.setValues(CollUtil.emptyIfNull(enumValueMap.get(e.getId())).stream()
                    .sorted(Comparator.comparing(v -> v.getSort() == null ? 0 : v.getSort()))
                    .map(v -> v.getValue() + "=" + v.getLabel()).collect(Collectors.toList()));
            enums.add(item);
        }
        snapshot.setEnums(enums);

        SnapshotStats stats = new SnapshotStats();
        stats.setObjectTypeCount(sortedTypes.size());
        stats.setPropertyCount(propertyCount);
        stats.setLinkTypeCount(linkTypes.size());
        stats.setObjectCount(objectMapper.selectCountByOntologyId(ontologyId).intValue());
        stats.setLinkCount(linkMapper.selectListByOntologyId(ontologyId).size());
        snapshot.setStats(stats);
        return snapshot;
    }

    private Snapshot readSnapshot(String json) {
        Snapshot snapshot = JsonUtils.parseObjectQuietly(json, Snapshot.class);
        return snapshot == null ? new Snapshot() : snapshot;
    }

    // ==================== 差异计算 ====================

    private AiOntologyVersionDiffRespVO computeDiff(Snapshot base, Snapshot target) {
        AiOntologyVersionDiffRespVO diff = new AiOntologyVersionDiffRespVO();
        Map<String, SnapshotObjectType> baseTypes = toMap(base.getObjectTypes(), SnapshotObjectType::getCode);
        Map<String, SnapshotObjectType> targetTypes = toMap(target.getObjectTypes(), SnapshotObjectType::getCode);

        for (SnapshotObjectType type : CollUtil.emptyIfNull(target.getObjectTypes())) {
            SnapshotObjectType old = baseTypes.get(type.getCode());
            if (old == null) {
                diff.getObjectTypes().getAdded().add(named(type.getCode(), type.getName()));
                continue;
            }
            SnapshotObjectType merged = type;
            AiOntologyVersionDiffRespVO.ModifiedObjectType modified = diffObjectType(old, merged);
            if (modified != null) {
                diff.getObjectTypes().getChanged().add(modified);
            }
        }
        for (SnapshotObjectType old : CollUtil.emptyIfNull(base.getObjectTypes())) {
            if (!targetTypes.containsKey(old.getCode())) {
                diff.getObjectTypes().getRemoved().add(named(old.getCode(), old.getName()));
            }
        }

        Map<String, SnapshotLinkType> baseLinks = toMap(base.getLinkTypes(), SnapshotLinkType::getCode);
        Map<String, SnapshotLinkType> targetLinks = toMap(target.getLinkTypes(), SnapshotLinkType::getCode);
        for (SnapshotLinkType link : CollUtil.emptyIfNull(target.getLinkTypes())) {
            SnapshotLinkType old = baseLinks.get(link.getCode());
            if (old == null) {
                diff.getLinkTypes().getAdded().add(named(link.getCode(), link.getName()));
            } else if (!Objects.equals(old.getSourceTypeCode(), link.getSourceTypeCode())
                    || !Objects.equals(old.getTargetTypeCode(), link.getTargetTypeCode())
                    || !Objects.equals(old.getCardinality(), link.getCardinality())
                    || !Objects.equals(old.getName(), link.getName())) {
                diff.getLinkTypes().getChanged().add(named(link.getCode(), link.getName()));
            }
        }
        for (SnapshotLinkType old : CollUtil.emptyIfNull(base.getLinkTypes())) {
            if (!targetLinks.containsKey(old.getCode())) {
                diff.getLinkTypes().getRemoved().add(named(old.getCode(), old.getName()));
            }
        }
        diff.setChanged(!diff.getObjectTypes().getAdded().isEmpty() || !diff.getObjectTypes().getRemoved().isEmpty()
                || !diff.getObjectTypes().getChanged().isEmpty() || !diff.getLinkTypes().getAdded().isEmpty()
                || !diff.getLinkTypes().getRemoved().isEmpty() || !diff.getLinkTypes().getChanged().isEmpty());
        diff.setSummary(buildSummary(diff));
        return diff;
    }

    private AiOntologyVersionDiffRespVO.ModifiedObjectType diffObjectType(SnapshotObjectType base, SnapshotObjectType target) {
        Map<String, SnapshotProperty> baseProps = toMap(base.getProperties(), SnapshotProperty::getCode);
        Map<String, SnapshotProperty> targetProps = toMap(target.getProperties(), SnapshotProperty::getCode);
        AiOntologyVersionDiffRespVO.ModifiedObjectType modified = new AiOntologyVersionDiffRespVO.ModifiedObjectType();
        modified.setCode(target.getCode());
        modified.setName(target.getName());
        boolean typeChanged = !Objects.equals(base.getName(), target.getName())
                || !Objects.equals(base.getPrimaryPropertyCode(), target.getPrimaryPropertyCode());
        for (SnapshotProperty property : CollUtil.emptyIfNull(target.getProperties())) {
            SnapshotProperty old = baseProps.get(property.getCode());
            if (old == null) {
                modified.getPropertiesAdded().add(named(property.getCode(), property.getName()));
                continue;
            }
            String detail = diffProperty(old, property);
            if (detail != null) {
                AiOntologyVersionDiffRespVO.ModifiedProperty mp = new AiOntologyVersionDiffRespVO.ModifiedProperty();
                mp.setCode(property.getCode());
                mp.setName(property.getName());
                mp.setDetail(detail);
                modified.getPropertiesChanged().add(mp);
            }
        }
        for (SnapshotProperty old : CollUtil.emptyIfNull(base.getProperties())) {
            if (!targetProps.containsKey(old.getCode())) {
                modified.getPropertiesRemoved().add(named(old.getCode(), old.getName()));
            }
        }
        boolean propertyChanged = !modified.getPropertiesAdded().isEmpty() || !modified.getPropertiesRemoved().isEmpty()
                || !modified.getPropertiesChanged().isEmpty();
        if (!typeChanged && !propertyChanged) {
            return null;
        }
        return modified;
    }

    private String diffProperty(SnapshotProperty base, SnapshotProperty target) {
        List<String> changes = new ArrayList<>();
        if (!Objects.equals(base.getName(), target.getName())) {
            changes.add(String.format("名称 %s → %s", StrUtil.blankToDefault(base.getName(), "-"), StrUtil.blankToDefault(target.getName(), "-")));
        }
        if (!Objects.equals(base.getDataType(), target.getDataType())) {
            changes.add(String.format("数据类型 %s → %s", base.getDataType(), target.getDataType()));
        }
        if (!Objects.equals(base.getRequired(), target.getRequired())) {
            changes.add(String.format("必填 %s → %s", base.getRequired() ? "是" : "否", target.getRequired() ? "是" : "否"));
        }
        if (!Objects.equals(base.getEnumId(), target.getEnumId())) {
            changes.add("枚举字典变更");
        }
        if (!Objects.equals(base.getRefObjectTypeCode(), target.getRefObjectTypeCode())) {
            changes.add("引用对象类型变更");
        }
        if (!Objects.equals(base.getSourceColumn(), target.getSourceColumn())) {
            changes.add("来源字段变更");
        }
        return changes.isEmpty() ? null : String.join("；", changes);
    }

    private String buildSummary(AiOntologyVersionDiffRespVO diff) {
        List<String> parts = new ArrayList<>();
        int objectAdded = diff.getObjectTypes().getAdded().size();
        int objectRemoved = diff.getObjectTypes().getRemoved().size();
        int objectChanged = diff.getObjectTypes().getChanged().size();
        int propertyChanged = diff.getObjectTypes().getChanged().stream().mapToInt(m -> m.getPropertiesAdded().size()
                + m.getPropertiesRemoved().size() + m.getPropertiesChanged().size()).sum();
        if (objectAdded > 0) {
            parts.add("新增 " + objectAdded + " 个对象类型");
        }
        if (objectRemoved > 0) {
            parts.add("删除 " + objectRemoved + " 个对象类型");
        }
        if (objectChanged > 0) {
            parts.add("修改 " + objectChanged + " 个对象类型（属性变更 " + propertyChanged + " 处）");
        }
        int linkAdded = diff.getLinkTypes().getAdded().size();
        int linkRemoved = diff.getLinkTypes().getRemoved().size();
        int linkChanged = diff.getLinkTypes().getChanged().size();
        if (linkAdded > 0) {
            parts.add("新增 " + linkAdded + " 条关系类型");
        }
        if (linkRemoved > 0) {
            parts.add("删除 " + linkRemoved + " 条关系类型");
        }
        if (linkChanged > 0) {
            parts.add("修改 " + linkChanged + " 条关系类型");
        }
        return parts.isEmpty() ? "与上一版本一致" : String.join("、", parts);
    }

    // ==================== 工具方法 ====================

    private AiOntologyVersionDO validateVersionExists(Long id) {
        AiOntologyVersionDO version = versionMapper.selectById(id);
        if (version == null) {
            throw exception(ONTOLOGY_VERSION_NOT_EXISTS);
        }
        return version;
    }

    private AiOntologyVersionRespVO buildResp(AiOntologyVersionDO version, Snapshot snapshot) {
        AiOntologyVersionRespVO resp = new AiOntologyVersionRespVO();
        resp.setId(version.getId());
        resp.setOntologyId(version.getOntologyId());
        resp.setVersion(version.getVersion());
        resp.setPublisher(version.getPublisher());
        resp.setPublishTime(version.getPublishTime());
        resp.setPublished(version.getPublishTime() != null);
        resp.setCreateTime(version.getCreateTime());
        resp.setChangeLog(version.getChangeLog());
        if (snapshot != null && snapshot.getStats() != null) {
            resp.setObjectTypeCount(snapshot.getStats().getObjectTypeCount());
            resp.setPropertyCount(snapshot.getStats().getPropertyCount());
            resp.setLinkTypeCount(snapshot.getStats().getLinkTypeCount());
            resp.setObjectCount(snapshot.getStats().getObjectCount());
            resp.setLinkCount(snapshot.getStats().getLinkCount());
        }
        return resp;
    }

    private static <T> Map<String, T> toMap(List<T> list, Function<T, String> keyFn) {
        if (CollUtil.isEmpty(list)) {
            return Collections.emptyMap();
        }
        Map<String, T> map = new LinkedHashMap<>();
        for (T item : list) {
            String key = keyFn.apply(item);
            if (StrUtil.isNotBlank(key)) {
                map.putIfAbsent(key, item);
            }
        }
        return map;
    }

    private AiOntologyVersionDiffRespVO.NamedItem named(String code, String name) {
        AiOntologyVersionDiffRespVO.NamedItem item = new AiOntologyVersionDiffRespVO.NamedItem();
        item.setCode(code);
        item.setName(name);
        return item;
    }

    // ==================== 快照结构 ====================

    @Data
    public static class Snapshot {

        private List<SnapshotObjectType> objectTypes = new ArrayList<>();
        private List<SnapshotLinkType> linkTypes = new ArrayList<>();
        private List<SnapshotEnum> enums = new ArrayList<>();
        private SnapshotStats stats = new SnapshotStats();

    }

    @Data
    public static class SnapshotObjectType {

        private String code;
        private String name;
        private String icon;
        private String color;
        private String primaryPropertyCode;
        private String sourceTable;
        private List<SnapshotProperty> properties = new ArrayList<>();

    }

    @Data
    public static class SnapshotProperty {

        private String code;
        private String name;
        private String dataType;
        private Boolean required;
        private Long enumId;
        private String refObjectTypeCode;
        private String sourceColumn;

    }

    @Data
    public static class SnapshotLinkType {

        private String code;
        private String name;
        private String sourceTypeCode;
        private String targetTypeCode;
        private String cardinality;

    }

    @Data
    public static class SnapshotEnum {

        private String code;
        private String name;
        private List<String> values = new ArrayList<>();

    }

    @Data
    public static class SnapshotStats {

        private Integer objectTypeCount = 0;
        private Integer propertyCount = 0;
        private Integer linkTypeCount = 0;
        private Integer objectCount = 0;
        private Integer linkCount = 0;

    }

}
