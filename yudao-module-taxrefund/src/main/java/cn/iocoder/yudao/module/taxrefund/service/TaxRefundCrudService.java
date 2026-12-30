package cn.iocoder.yudao.module.taxrefund.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.taxrefund.dal.dataobject.*;
import cn.iocoder.yudao.module.taxrefund.dal.mysql.*;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;

/**
 * 退税管理 - 通用 CRUD 服务
 *
 * 16 张业务表共用一套分页/详情/新增/修改/删除逻辑，按 entity key 路由到对应 Mapper。
 * 特殊业务规则（齐套校验、SLA 违约、合规检查等）在 {@link TaxRefundBizService} 中实现。
 */
@Service
public class TaxRefundCrudService {

    @Resource
    private ObjectMapper objectMapper;

    @Resource
    private TrDeclarationMapper declarationMapper;
    @Resource
    private TrChecklistItemMapper checklistItemMapper;
    @Resource
    private TrChecklistTemplateMapper checklistTemplateMapper;
    @Resource
    private TrFilingMaterialMapper filingMaterialMapper;
    @Resource
    private TrIcCardMapper icCardMapper;
    @Resource
    private TrPostDutyMapper postDutyMapper;
    @Resource
    private TrSlaRuleMapper slaRuleMapper;
    @Resource
    private TrWorkCalendarMapper workCalendarMapper;
    @Resource
    private TrInvoiceRuleMapper invoiceRuleMapper;
    @Resource
    private TrDocRuleMapper docRuleMapper;
    @Resource
    private TrSlaBreachMapper slaBreachMapper;
    @Resource
    private TrShipmentConfirmationMapper shipmentConfirmationMapper;
    @Resource
    private TrExpenseInvoiceMapper expenseInvoiceMapper;
    @Resource
    private TrRefundBatchMapper refundBatchMapper;
    @Resource
    private TrArchivePackMapper archivePackMapper;
    @Resource
    private TrArchiveFileMapper archiveFileMapper;

    private final Map<String, Def> defs = new ConcurrentHashMap<>();

    private record Def(String label, Class<?> clazz, BaseMapperX<?> mapper) {}

    @PostConstruct
    public void init() {
        put("declaration", "报关单", TrDeclarationDO.class, declarationMapper);
        put("checklistItem", "单证清单任务", TrChecklistItemDO.class, checklistItemMapper);
        put("checklistTemplate", "清单模板", TrChecklistTemplateDO.class, checklistTemplateMapper);
        put("filingMaterial", "备案资料", TrFilingMaterialDO.class, filingMaterialMapper);
        put("icCard", "IC 卡", TrIcCardDO.class, icCardMapper);
        put("postDuty", "岗位责任", TrPostDutyDO.class, postDutyMapper);
        put("slaRule", "SLA 规则", TrSlaRuleDO.class, slaRuleMapper);
        put("workCalendar", "工作日历", TrWorkCalendarDO.class, workCalendarMapper);
        put("invoiceRule", "开票合规规则", TrInvoiceRuleDO.class, invoiceRuleMapper);
        put("docRule", "命名与留存规则", TrDocRuleDO.class, docRuleMapper);
        put("slaBreach", "SLA 违约记录", TrSlaBreachDO.class, slaBreachMapper);
        put("shipment", "装运确认单", TrShipmentConfirmationDO.class, shipmentConfirmationMapper);
        put("expense", "费用发票", TrExpenseInvoiceDO.class, expenseInvoiceMapper);
        put("refundBatch", "退税申报批次", TrRefundBatchDO.class, refundBatchMapper);
        put("archivePack", "一票一档", TrArchivePackDO.class, archivePackMapper);
        put("archiveFile", "档案文件", TrArchiveFileDO.class, archiveFileMapper);
    }

    private void put(String key, String label, Class<?> clazz, BaseMapperX<?> mapper) {
        defs.put(key, new Def(label, clazz, mapper));
    }

    private Def def(String entity) {
        Def def = defs.get(entity);
        if (def == null) {
            throw invalidParamException("未知数据实体：{}", entity);
        }
        return def;
    }

    // ==================== 查询 ====================

    public PageResult<Map<String, Object>> page(String entity, Map<String, Object> params) {
        Def def = def(entity);
        int pageNo = parseInt(params.get("pageNo"), 1);
        int pageSize = parseInt(params.get("pageSize"), 10);
        QueryWrapper<Object> wrapper = buildWrapper(def, params);
        Page<Object> page = new Page<>(pageNo, pageSize);
        @SuppressWarnings({"unchecked", "rawtypes"})
        IPage<Object> result = ((BaseMapperX) def.mapper).selectPage(page, wrapper);
        List<Map<String, Object>> list = new ArrayList<>();
        for (Object record : result.getRecords()) {
            list.add(toMap(record));
        }
        return new PageResult<>(list, result.getTotal());
    }

    public List<Map<String, Object>> list(String entity, Map<String, Object> params) {
        Def def = def(entity);
        QueryWrapper<Object> wrapper = buildWrapper(def, params);
        @SuppressWarnings({"unchecked", "rawtypes"})
        List<Object> records = ((BaseMapperX) def.mapper).selectList(wrapper);
        List<Map<String, Object>> list = new ArrayList<>();
        for (Object record : records) {
            list.add(toMap(record));
        }
        return list;
    }

    public Map<String, Object> get(String entity, Long id) {
        Def def = def(entity);
        Object obj = def.mapper.selectById(id);
        return obj == null ? null : toMap(obj);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private QueryWrapper<Object> buildWrapper(Def def, Map<String, Object> params) {
        QueryWrapper<Object> wrapper = new QueryWrapper<>();
        Map<String, Field> fields = fieldMap(def.clazz);
        String sortField = null;
        String sortOrder = null;
        if (params != null) {
            for (Map.Entry<String, Object> entry : params.entrySet()) {
                String key = entry.getKey();
                Object value = entry.getValue();
                if (key == null || "pageNo".equals(key) || "pageSize".equals(key)) {
                    continue;
                }
                if ("sortField".equals(key)) {
                    sortField = StrUtil.toStringOrNull(value);
                    continue;
                }
                if ("sortOrder".equals(key)) {
                    sortOrder = StrUtil.toStringOrNull(value);
                    continue;
                }
                if (value == null || (value instanceof String && StrUtil.isBlank((String) value))) {
                    continue;
                }
                boolean exact = false;
                if (key.endsWith("Eq")) {
                    key = key.substring(0, key.length() - 2);
                    exact = true;
                }
                Field field = fields.get(key);
                if (field == null) {
                    continue;
                }
                String column = StrUtil.toUnderlineCase(key);
                Object converted = convertValue(value, field.getType());
                if (field.getType() == String.class && !exact) {
                    wrapper.like(column, converted);
                } else {
                    wrapper.eq(column, converted);
                }
            }
        }
        if (StrUtil.isNotBlank(sortField) && fields.containsKey(sortField)) {
            boolean asc = "asc".equalsIgnoreCase(sortOrder) || "ascending".equalsIgnoreCase(sortOrder);
            wrapper.orderBy(true, asc, StrUtil.toUnderlineCase(sortField));
        } else {
            wrapper.orderByDesc("id");
        }
        return wrapper;
    }

    // ==================== 写操作 ====================

    @SuppressWarnings({"unchecked", "rawtypes"})
    public Map<String, Object> create(String entity, Map<String, Object> body) {
        Def def = def(entity);
        Object obj = toDO(def, body);
        beforeCreate(def, obj);
        ((com.baomidou.mybatisplus.core.mapper.BaseMapper) def.mapper).insert(obj);
        return get(entity, idOf(obj));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public Map<String, Object> update(String entity, Map<String, Object> body) {
        Def def = def(entity);
        Object obj = toDO(def, body);
        Long id = idOf(obj);
        if (id == null) {
            throw invalidParamException("编号不能为空");
        }
        if (def.mapper.selectById(id) == null) {
            throw invalidParamException("{}不存在：{}", def.label, id);
        }
        beforeUpdate(def, obj);
        // 避免把 id 以外的 BaseDO 审计字段覆盖为 null
        ((com.baomidou.mybatisplus.core.mapper.BaseMapper) def.mapper).updateById(obj);
        return get(entity, id);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public void delete(String entity, Long id) {
        Def def = def(entity);
        if (def.mapper.selectById(id) == null) {
            return;
        }
        if (def.clazz == TrDeclarationDO.class) {
            cascadeDeleteDeclaration(id);
        }
        def.mapper.deleteById(id);
    }

    private void cascadeDeleteDeclaration(Long declarationId) {
        checklistItemMapper.delete(new LambdaQueryWrapper<TrChecklistItemDO>().eq(TrChecklistItemDO::getDeclarationId, declarationId));
        slaBreachMapper.delete(new LambdaQueryWrapper<TrSlaBreachDO>().eq(TrSlaBreachDO::getDeclarationId, declarationId));
        shipmentConfirmationMapper.delete(new LambdaQueryWrapper<TrShipmentConfirmationDO>().eq(TrShipmentConfirmationDO::getDeclarationId, declarationId));
        expenseInvoiceMapper.delete(new LambdaQueryWrapper<TrExpenseInvoiceDO>().eq(TrExpenseInvoiceDO::getDeclarationId, declarationId));
        List<TrArchivePackDO> packs = archivePackMapper.selectList(new LambdaQueryWrapper<TrArchivePackDO>().eq(TrArchivePackDO::getDeclarationId, declarationId));
        for (TrArchivePackDO pack : packs) {
            archiveFileMapper.delete(new LambdaQueryWrapper<TrArchiveFileDO>().eq(TrArchiveFileDO::getArchiveId, pack.getId()));
            archivePackMapper.deleteById(pack.getId());
        }
    }

    private void beforeCreate(Def def, Object obj) {
        if (obj instanceof TrDeclarationDO d) {
            if (StrUtil.isBlank(d.getDeclarationNo())) {
                throw invalidParamException("报关单号不能为空");
            }
            Long count = declarationMapper.selectCount(new LambdaQueryWrapper<TrDeclarationDO>()
                    .eq(TrDeclarationDO::getDeclarationNo, d.getDeclarationNo()));
            if (count != null && count > 0) {
                throw invalidParamException("报关单号已存在：{}", d.getDeclarationNo());
            }
            if (StrUtil.isBlank(d.getKitStatus())) {
                d.setKitStatus("WAITING");
            }
            if (StrUtil.isBlank(d.getRefundStatus())) {
                d.setRefundStatus("UNSUBMITTED");
            }
            if (StrUtil.isBlank(d.getArchiveStatus())) {
                d.setArchiveStatus("NONE");
            }
        }
        if (obj instanceof TrChecklistTemplateDO t && t.getEnabled() == null) {
            t.setEnabled(true);
        }
        if (obj instanceof TrInvoiceRuleDO r && r.getEnabled() == null) {
            r.setEnabled(true);
        }
        if (obj instanceof TrDocRuleDO r && r.getEnabled() == null) {
            r.setEnabled(true);
        }
        if (obj instanceof TrWorkCalendarDO c && StrUtil.isBlank(c.getDayType())) {
            c.setDayType("HOLIDAY");
        }
    }

    private void beforeUpdate(Def def, Object obj) {
        if (obj instanceof TrDeclarationDO d && StrUtil.isNotBlank(d.getDeclarationNo())) {
            Long count = declarationMapper.selectCount(new LambdaQueryWrapper<TrDeclarationDO>()
                    .eq(TrDeclarationDO::getDeclarationNo, d.getDeclarationNo())
                    .ne(TrDeclarationDO::getId, d.getId()));
            if (count != null && count > 0) {
                throw invalidParamException("报关单号已存在：{}", d.getDeclarationNo());
            }
        }
    }

    // ==================== 转换辅助 ====================

    @SuppressWarnings("unchecked")
    public Map<String, Object> toMap(Object obj) {
        Map<String, Object> map = objectMapper.convertValue(obj, LinkedHashMap.class);
        // 屏蔽审计字段中不需要给前端的部分，保留 createTime / updateTime
        map.remove("deleted");
        map.remove("transMap");
        // LocalDate 统一输出 yyyy-MM-dd 字符串（convertValue 会将其转成数组）
        for (Field f : allFields(obj.getClass())) {
            if (f.getType() == java.time.LocalDate.class) {
                try {
                    f.setAccessible(true);
                    Object v = f.get(obj);
                    if (v != null) {
                        map.put(f.getName(), v.toString());
                    }
                } catch (Exception ignore) {
                    // ignore
                }
            }
        }
        return map;
    }

    private Object toDO(Def def, Map<String, Object> body) {
        Map<String, Object> data = new HashMap<>(body == null ? Collections.emptyMap() : body);
        data.remove("creator");
        data.remove("createTime");
        data.remove("updater");
        data.remove("updateTime");
        data.remove("deleted");
        data.remove("tenantId");
        data.remove("transMap");
        // 前端传的 Boolean 兼容 Y/N、1/0 字符串
        normalizeBooleans(def.clazz, data);
        return objectMapper.convertValue(data, def.clazz);
    }

    private void normalizeBooleans(Class<?> clazz, Map<String, Object> data) {
        for (Field field : allFields(clazz)) {
            if (field.getType() == Boolean.class && data.containsKey(field.getName())) {
                Object v = data.get(field.getName());
                if (v instanceof String s) {
                    data.put(field.getName(), "true".equalsIgnoreCase(s) || "1".equals(s) || "Y".equalsIgnoreCase(s) || "是".equals(s));
                }
            }
        }
    }

    private Object convertValue(Object value, Class<?> type) {
        if (value == null) {
            return null;
        }
        if (type == String.class) {
            return String.valueOf(value);
        }
        if (type == Boolean.class) {
            if (value instanceof Boolean b) {
                return b;
            }
            String s = String.valueOf(value);
            return "true".equalsIgnoreCase(s) || "1".equals(s) || "Y".equalsIgnoreCase(s);
        }
        try {
            return objectMapper.convertValue(value, type);
        } catch (Exception e) {
            return value;
        }
    }

    private static int parseInt(Object value, int defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public static Long idOf(Object obj) {
        try {
            Object id = obj.getClass().getMethod("getId").invoke(obj);
            return id == null ? null : Long.valueOf(String.valueOf(id));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<Field> allFields(Class<?> clazz) {
        List<Field> list = new ArrayList<>();
        Class<?> c = clazz;
        while (c != null && c != Object.class) {
            for (Field f : c.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers())) {
                    list.add(f);
                }
            }
            c = c.getSuperclass();
        }
        return list;
    }

    private static Map<String, Field> fieldMap(Class<?> clazz) {
        Map<String, Field> map = new HashMap<>();
        for (Field f : allFields(clazz)) {
            if (!map.containsKey(f.getName())) {
                map.put(f.getName(), f);
            }
        }
        return map;
    }

    /**
     * 对外暴露：将任意 Map 转成 BigDecimal（工具方法，供业务服务复用）
     */
    public static BigDecimal toDecimal(Object v) {
        if (v == null || StrUtil.isBlank(String.valueOf(v))) {
            return null;
        }
        try {
            return new BigDecimal(String.valueOf(v));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
