package cn.iocoder.yudao.module.taxrefund.service;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.module.taxrefund.dal.dataobject.*;
import cn.iocoder.yudao.module.taxrefund.dal.mysql.*;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;

/**
 * 退税管理 - 核心业务规则服务
 *
 * P0：清单生成（8 节点 SLA 截止日）、清单提交/免交、齐套校验、SLA 违约扫描与追溯
 * P1：装运确认一致性比对、费用发票合规机检、退税申报（齐套闸口）、一票一档建档/命名校验/归档验收
 */
@Service
public class TaxRefundBizService {

    @Resource
    private ObjectMapper objectMapper;

    @Resource
    private TaxRefundCrudService crudService;

    @Resource
    private TrDeclarationMapper declarationMapper;
    @Resource
    private TrChecklistItemMapper checklistItemMapper;
    @Resource
    private TrChecklistTemplateMapper checklistTemplateMapper;
    @Resource
    private TrSlaBreachMapper slaBreachMapper;
    @Resource
    private TrSlaRuleMapper slaRuleMapper;
    @Resource
    private TrWorkCalendarMapper workCalendarMapper;
    @Resource
    private TrInvoiceRuleMapper invoiceRuleMapper;
    @Resource
    private TrDocRuleMapper docRuleMapper;
    @Resource
    private TrShipmentConfirmationMapper shipmentMapper;
    @Resource
    private TrExpenseInvoiceMapper expenseMapper;
    @Resource
    private TrRefundBatchMapper refundBatchMapper;
    @Resource
    private TrArchivePackMapper archivePackMapper;
    @Resource
    private TrArchiveFileMapper archiveFileMapper;
    @Resource
    private TrFilingMaterialMapper filingMaterialMapper;
    @Resource
    private TrIcCardMapper icCardMapper;

    // ==================== P0：清单生成 ====================

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> generateChecklist(Long declarationId) {
        TrDeclarationDO decl = getDecl(declarationId);
        List<TrChecklistTemplateDO> templates = checklistTemplateMapper.selectList(
                new LambdaQueryWrapper<TrChecklistTemplateDO>()
                        .eq(TrChecklistTemplateDO::getEnabled, true)
                        .orderByAsc(TrChecklistTemplateDO::getSort)
                        .orderByAsc(TrChecklistTemplateDO::getId));
        List<TrChecklistTemplateDO> matched = templates.stream()
                .filter(t -> StrUtil.isBlank(t.getSupervisionMode()) || "ALL".equalsIgnoreCase(t.getSupervisionMode())
                        || t.getSupervisionMode().equals(decl.getSupervisionMode()))
                .filter(t -> matchCondition(t.getConditionExpr(), decl))
                .collect(Collectors.toList());
        if (matched.isEmpty()) {
            throw invalidParamException("未找到适用于监管方式「{}」的启用清单模板，请先到「基础配置 → 清单模板」维护",
                    StrUtil.blankToDefault(decl.getSupervisionMode(), "全部"));
        }
        // 重新生成：先清除旧的清单任务与违约记录
        checklistItemMapper.delete(new LambdaQueryWrapper<TrChecklistItemDO>()
                .eq(TrChecklistItemDO::getDeclarationId, declarationId));
        slaBreachMapper.delete(new LambdaQueryWrapper<TrSlaBreachDO>()
                .eq(TrSlaBreachDO::getDeclarationId, declarationId));

        for (TrChecklistTemplateDO t : matched) {
            LocalDate anchor = anchorOrFallback(decl, t.getAnchorEvent());
            TrChecklistItemDO item = new TrChecklistItemDO();
            item.setDeclarationId(declarationId);
            item.setDeclarationNo(decl.getDeclarationNo());
            item.setTemplateCode(t.getTemplateCode());
            item.setItemCode(t.getItemCode());
            item.setItemName(t.getItemName());
            item.setDocCategory(t.getDocCategory());
            item.setRequiredType(StrUtil.blankToDefault(t.getRequiredType(), "REQUIRED"));
            item.setDeptName(t.getDeptName());
            item.setPostName(t.getPostName());
            item.setAnchorEvent(t.getAnchorEvent());
            item.setAnchorDate(anchor);
            item.setLimitType(t.getLimitType());
            item.setLimitValue(t.getLimitValue());
            item.setSlaDesc(t.getSlaDesc());
            item.setDeadlineDate(calcDeadline(anchor, t.getLimitType(), t.getLimitValue()));
            item.setSubmitStatus("PENDING");
            checklistItemMapper.insert(item);
        }
        Map<String, Object> res = recomputeKit(decl);
        res.put("generated", matched.size());
        return res;
    }

    // ==================== P0：清单提交 / 免交 ====================

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> submitChecklistItem(Map<String, Object> req) {
        Long itemId = longVal(req.get("id"));
        if (itemId == null) {
            throw invalidParamException("清单任务编号不能为空");
        }
        TrChecklistItemDO item = checklistItemMapper.selectById(itemId);
        if (item == null) {
            throw invalidParamException("清单任务不存在");
        }
        if ("WAIVED".equals(item.getSubmitStatus())) {
            throw invalidParamException("该清单项已免交，无需重复提交");
        }
        TrDeclarationDO decl = getDecl(item.getDeclarationId());
        String fileName = strVal(req.get("fileName"));
        String fileUrl = strVal(req.get("fileUrl"));
        if (StrUtil.isBlank(fileName) && StrUtil.isNotBlank(fileUrl)) {
            fileName = fileUrl.substring(fileUrl.lastIndexOf('/') + 1);
        }
        item.setDocNo(strVal(req.get("docNo")));
        item.setFileUrl(fileUrl);
        item.setFileName(fileName);
        item.setRemark(strVal(req.get("remark")));
        item.setSubmitTime(LocalDateTime.now());
        item.setSubmitBy(StrUtil.blankToDefault(strVal(req.get("operator")), "当前用户"));
        item.setSubmitStatus("SUBMITTED");

        LocalDate today = LocalDate.now();
        int delay = 0;
        if (item.getDeadlineDate() != null && today.isAfter(item.getDeadlineDate())) {
            delay = (int) ChronoUnit.DAYS.between(item.getDeadlineDate(), today);
        }
        item.setDelayDays(delay);

        Boolean nameRuleOk = null;
        if (StrUtil.isNotBlank(fileName)) {
            TrDocRuleDO rule = findNameRule();
            if (rule != null) {
                nameRuleOk = matchNameRule(rule, fileName, declFieldValues(decl));
            }
        }
        item.setNameRuleOk(nameRuleOk);
        checklistItemMapper.updateById(item);

        if (delay > 0) {
            upsertBreach(item, decl, today, delay);
        }
        Map<String, Object> res = recomputeKit(decl);
        res.put("nameRuleOk", nameRuleOk);
        res.put("delayDays", delay);
        return res;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> waiveChecklistItem(Map<String, Object> req) {
        Long itemId = longVal(req.get("id"));
        if (itemId == null) {
            throw invalidParamException("清单任务编号不能为空");
        }
        TrChecklistItemDO item = checklistItemMapper.selectById(itemId);
        if (item == null) {
            throw invalidParamException("清单任务不存在");
        }
        item.setSubmitStatus("WAIVED");
        item.setDelayDays(0);
        String reason = strVal(req.get("remark"));
        item.setRemark(StrUtil.isBlank(item.getRemark()) ? "免交：" + StrUtil.blankToDefault(reason, "不适用")
                : item.getRemark() + "；免交：" + StrUtil.blankToDefault(reason, "不适用"));
        checklistItemMapper.updateById(item);
        TrDeclarationDO decl = getDecl(item.getDeclarationId());
        return recomputeKit(decl);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> deleteChecklistItem(Long id) {
        TrChecklistItemDO item = checklistItemMapper.selectById(id);
        if (item == null) {
            throw invalidParamException("清单任务不存在");
        }
        checklistItemMapper.deleteById(id);
        slaBreachMapper.delete(new LambdaQueryWrapper<TrSlaBreachDO>().eq(TrSlaBreachDO::getChecklistItemId, id));
        TrDeclarationDO decl = getDecl(item.getDeclarationId());
        return recomputeKit(decl);
    }

    // ==================== P0：齐套校验 ====================

    public Map<String, Object> checkKit(Long declarationId) {
        return recomputeKit(getDecl(declarationId));
    }

    /**
     * 重新计算某票的齐套状态（不生成违约记录，违约由 scanSla 统一处理）
     */
    private Map<String, Object> recomputeKit(TrDeclarationDO decl) {
        List<TrChecklistItemDO> items = itemsOf(decl.getId());
        // 必填口径：REQUIRED / CONDITIONAL 且不是归档类（归档在申报完成后提交，不阻断申报）
        List<TrChecklistItemDO> required = items.stream()
                .filter(i -> !"OPTIONAL".equals(i.getRequiredType()))
                .filter(i -> !"ARCHIVE".equals(i.getDocCategory()))
                .collect(Collectors.toList());
        LocalDate today = LocalDate.now();
        List<TrChecklistItemDO> missing = new ArrayList<>();
        int submitted = 0, overdue = 0, badName = 0;
        for (TrChecklistItemDO i : required) {
            boolean done = "SUBMITTED".equals(i.getSubmitStatus()) || "WAIVED".equals(i.getSubmitStatus());
            if (done) {
                submitted++;
                if (Boolean.FALSE.equals(i.getNameRuleOk())) {
                    badName++;
                }
                continue;
            }
            if (i.getDeadlineDate() != null && i.getDeadlineDate().isBefore(today)) {
                overdue++;
            }
            missing.add(i);
        }
        List<TrChecklistItemDO> archiveItems = items.stream()
                .filter(i -> "ARCHIVE".equals(i.getDocCategory()) && !"SUBMITTED".equals(i.getSubmitStatus()) && !"WAIVED".equals(i.getSubmitStatus()))
                .collect(Collectors.toList());

        boolean ready = !required.isEmpty() && missing.isEmpty() && badName == 0;
        String summary;
        if (required.isEmpty()) {
            summary = "未生成必填清单，请先点击「生成清单」";
        } else if (ready) {
            summary = String.format("必填 %d 项已齐套（已提交 %d 项）", required.size(), submitted);
            if (!archiveItems.isEmpty()) {
                summary += String.format("；归档待办 %d 项", archiveItems.size());
            }
        } else {
            summary = String.format("必填 %d 项，已提交 %d 项，缺料 %d 项（其中逾期 %d 项）", required.size(), submitted, missing.size(), overdue);
            if (badName > 0) {
                summary += String.format("，文件命名不合规 %d 项", badName);
            }
        }
        decl.setKitStatus(required.isEmpty() ? "WAITING" : (ready ? "READY" : "BLOCKED"));
        if (!"SUBMITTED".equals(decl.getRefundStatus())) {
            decl.setRefundStatus(ready ? "READY" : "UNSUBMITTED");
        }
        decl.setKitCheckedTime(LocalDateTime.now());
        decl.setKitSummary(summary);
        declarationMapper.updateById(decl);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("declarationId", decl.getId());
        res.put("declarationNo", decl.getDeclarationNo());
        res.put("ready", ready);
        res.put("kitStatus", decl.getKitStatus());
        res.put("refundStatus", decl.getRefundStatus());
        res.put("totalRequired", required.size());
        res.put("submittedCount", submitted);
        res.put("missingCount", missing.size());
        res.put("overdueCount", overdue);
        res.put("badNameCount", badName);
        res.put("archivePendingCount", archiveItems.size());
        res.put("summary", summary);
        res.put("missingItems", toListOfMap(missing));
        res.put("archiveItems", toListOfMap(archiveItems));
        return res;
    }

    // ==================== P0：SLA 违约扫描 ====================

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> scanSla() {
        LocalDate today = LocalDate.now();
        List<TrChecklistItemDO> pending = checklistItemMapper.selectList(new LambdaQueryWrapper<TrChecklistItemDO>()
                .in(TrChecklistItemDO::getSubmitStatus, Arrays.asList("PENDING", "OVERDUE"))
                .isNotNull(TrChecklistItemDO::getDeadlineDate)
                .lt(TrChecklistItemDO::getDeadlineDate, today));
        int created = 0, updated = 0;
        Set<Long> declIds = new HashSet<>();
        for (TrChecklistItemDO item : pending) {
            int delay = (int) ChronoUnit.DAYS.between(item.getDeadlineDate(), today);
            if (!"OVERDUE".equals(item.getSubmitStatus()) || !Objects.equals(item.getDelayDays(), delay)) {
                item.setSubmitStatus("OVERDUE");
                item.setDelayDays(delay);
                checklistItemMapper.updateById(item);
            }
            TrDeclarationDO decl = declarationMapper.selectById(item.getDeclarationId());
            if (decl != null) {
                declIds.add(decl.getId());
            }
            int change = upsertBreach(item, decl, null, delay);
            if (change == 1) {
                created++;
            } else if (change == 2) {
                updated++;
            }
        }
        for (Long declId : declIds) {
            TrDeclarationDO decl = declarationMapper.selectById(declId);
            if (decl != null) {
                recomputeKit(decl);
            }
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("scanned", pending.size());
        res.put("created", created);
        res.put("updated", updated);
        res.put("scanTime", LocalDateTime.now());
        return res;
    }

    /**
     * 新增或更新 SLA 违约记录，返回 1=新增 2=更新 0=无变化
     */
    private int upsertBreach(TrChecklistItemDO item, TrDeclarationDO decl, LocalDate actualDate, int delay) {
        TrSlaBreachDO breach = slaBreachMapper.selectOne(new LambdaQueryWrapper<TrSlaBreachDO>()
                .eq(TrSlaBreachDO::getChecklistItemId, item.getId()).last("LIMIT 1"));
        if (breach == null) {
            breach = new TrSlaBreachDO();
            breach.setDeclarationId(item.getDeclarationId());
            breach.setDeclarationNo(item.getDeclarationNo());
            breach.setChecklistItemId(item.getId());
            breach.setItemCode(item.getItemCode());
            breach.setItemName(item.getItemName());
            breach.setDeptName(item.getDeptName());
            breach.setPostName(item.getPostName());
            breach.setSlaDesc(item.getSlaDesc());
            breach.setAnchorDate(item.getAnchorDate());
            breach.setDeadlineDate(item.getDeadlineDate());
            breach.setActualDate(actualDate);
            breach.setDelayDays(delay);
            breach.setImpactFlag(true);
            breach.setRectifyStatus("PENDING");
            breach.setReviewMonth(YearMonth.from(item.getDeadlineDate() != null ? item.getDeadlineDate() : LocalDate.now()).toString());
            slaBreachMapper.insert(breach);
            return 1;
        }
        boolean changed = false;
        if (!Objects.equals(breach.getDelayDays(), delay)) {
            breach.setDelayDays(delay);
            changed = true;
        }
        if (actualDate != null && !Objects.equals(breach.getActualDate(), actualDate)) {
            breach.setActualDate(actualDate);
            changed = true;
        }
        if (changed) {
            slaBreachMapper.updateById(breach);
            return 2;
        }
        return 0;
    }

    // ==================== P1：装运确认一致性比对 ====================

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> saveAndVerifyShipment(Map<String, Object> req) {
        Long id = longVal(req.get("id"));
        TrDeclarationDO decl = null;
        TrShipmentConfirmationDO conf;
        if (id != null) {
            conf = shipmentMapper.selectById(id);
            if (conf == null) {
                throw invalidParamException("装运确认单不存在");
            }
        } else {
            conf = new TrShipmentConfirmationDO();
        }
        // 仅覆盖本次提交的字段，未提交的沿用原值
        if (req.containsKey("declarationId")) conf.setDeclarationId(longVal(req.get("declarationId")));
        if (req.containsKey("declarationNo")) conf.setDeclarationNo(strVal(req.get("declarationNo")));
        if (conf.getDeclarationId() == null && StrUtil.isNotBlank(conf.getDeclarationNo())) {
            TrDeclarationDO byNo = declarationMapper.selectOne(new LambdaQueryWrapper<TrDeclarationDO>()
                    .eq(TrDeclarationDO::getDeclarationNo, conf.getDeclarationNo()).last("LIMIT 1"));
            if (byNo != null) conf.setDeclarationId(byNo.getId());
        }
        if (conf.getDeclarationId() == null) {
            throw invalidParamException("请先选择关联的报关单");
        }
        decl = getDecl(conf.getDeclarationId());
        conf.setDeclarationNo(decl.getDeclarationNo());
        if (req.containsKey("orderNo")) conf.setOrderNo(strVal(req.get("orderNo")));
        if (req.containsKey("containerNo")) conf.setContainerNo(strVal(req.get("containerNo")));
        if (req.containsKey("sealNo")) conf.setSealNo(strVal(req.get("sealNo")));
        if (req.containsKey("loadingDate")) conf.setLoadingDate(dateVal(req.get("loadingDate")));
        if (req.containsKey("loadingPhotos")) conf.setLoadingPhotos(strVal(req.get("loadingPhotos")));
        if (req.containsKey("loadingListUrl")) conf.setLoadingListUrl(strVal(req.get("loadingListUrl")));
        if (req.containsKey("actualQty")) conf.setActualQty(decimalVal(req.get("actualQty")));
        if (req.containsKey("actualAmount")) conf.setActualAmount(decimalVal(req.get("actualAmount")));
        if (req.containsKey("currency")) conf.setCurrency(strVal(req.get("currency")));
        if (req.containsKey("goodsName")) conf.setGoodsName(strVal(req.get("goodsName")));
        if (req.containsKey("consignee")) conf.setConsignee(strVal(req.get("consignee")));
        if (req.containsKey("confirmedBy")) conf.setConfirmedBy(strVal(req.get("confirmedBy")));
        if (req.containsKey("remark")) conf.setRemark(strVal(req.get("remark")));
        if (id == null) {
            shipmentMapper.insert(conf);
        } else {
            shipmentMapper.updateById(conf);
        }
        return verifyShipment(conf.getId());
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> verifyShipment(Long id) {
        TrShipmentConfirmationDO conf = shipmentMapper.selectById(id);
        if (conf == null) {
            throw invalidParamException("装运确认单不存在");
        }
        TrDeclarationDO decl = getDecl(conf.getDeclarationId());
        List<String> diffs = new ArrayList<>();
        if (decl.getQuantity() == null || conf.getActualQty() == null) {
            diffs.add("数量缺失：报关数量或实际装柜数量为空");
        } else if (decl.getQuantity().subtract(conf.getActualQty()).abs().compareTo(new BigDecimal("0.001")) > 0) {
            diffs.add(String.format("数量不一致：报关 %s，实际装柜 %s", strip(decl.getQuantity()), strip(conf.getActualQty())));
        }
        if (decl.getAmount() == null || conf.getActualAmount() == null) {
            diffs.add("金额缺失：报关金额或实际装柜金额为空");
        } else if (decl.getAmount().subtract(conf.getActualAmount()).abs().compareTo(new BigDecimal("0.01")) > 0) {
            diffs.add(String.format("金额不一致：报关 %s，实际装柜 %s", strip(decl.getAmount()), strip(conf.getActualAmount())));
        }
        if (StrUtil.isNotBlank(conf.getGoodsName()) && StrUtil.isNotBlank(decl.getGoodsName())
                && !conf.getGoodsName().trim().equals(decl.getGoodsName().trim())) {
            diffs.add(String.format("品名不一致：报关「%s」，实际「%s」", decl.getGoodsName(), conf.getGoodsName()));
        }
        if (StrUtil.isNotBlank(conf.getConsignee()) && StrUtil.isNotBlank(decl.getCustomerName())
                && !conf.getConsignee().trim().equalsIgnoreCase(decl.getCustomerName().trim())) {
            diffs.add(String.format("收货人不一致：报关客户「%s」，实际收货人「%s」", decl.getCustomerName(), conf.getConsignee()));
        }
        if (StrUtil.isNotBlank(conf.getCurrency()) && StrUtil.isNotBlank(decl.getCurrency())
                && !conf.getCurrency().trim().equalsIgnoreCase(decl.getCurrency().trim())) {
            diffs.add(String.format("币别不一致：报关 %s，实际 %s", decl.getCurrency(), conf.getCurrency()));
        }
        if (StrUtil.isBlank(conf.getLoadingPhotos()) || StrUtil.isBlank(conf.getLoadingListUrl())) {
            diffs.add("装柜资料不完整：缺少装柜照片或装柜清单");
        }
        boolean consistent = diffs.isEmpty();
        conf.setCompareStatus(consistent ? "CONSISTENT" : "INCONSISTENT");
        conf.setDiffDetail(consistent ? "一致：数量、金额、品名、收货人、币别及装柜资料均一致" : String.join("；", diffs));
        shipmentMapper.updateById(conf);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("id", conf.getId());
        res.put("declarationId", decl.getId());
        res.put("declarationNo", decl.getDeclarationNo());
        res.put("compareStatus", conf.getCompareStatus());
        res.put("consistent", consistent);
        res.put("diffDetail", conf.getDiffDetail());
        return res;
    }

    // ==================== P1：费用发票合规机检 ====================

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> checkExpense(Long id) {
        TrExpenseInvoiceDO inv = expenseMapper.selectById(id);
        if (inv == null) {
            throw invalidParamException("费用发票不存在");
        }
        TrDeclarationDO decl = null;
        if (inv.getDeclarationId() != null) {
            decl = declarationMapper.selectById(inv.getDeclarationId());
        }
        if (decl == null && StrUtil.isNotBlank(inv.getDeclarationNo())) {
            decl = declarationMapper.selectOne(new LambdaQueryWrapper<TrDeclarationDO>()
                    .eq(TrDeclarationDO::getDeclarationNo, inv.getDeclarationNo()).last("LIMIT 1"));
        }
        List<TrInvoiceRuleDO> rules = invoiceRuleMapper.selectList(new LambdaQueryWrapper<TrInvoiceRuleDO>()
                .eq(TrInvoiceRuleDO::getEnabled, true)
                .eq(TrInvoiceRuleDO::getExpenseType, inv.getExpenseType())
                .orderByAsc(TrInvoiceRuleDO::getId));
        List<String> issues = new ArrayList<>();
        TrInvoiceRuleDO rule = rules.isEmpty() ? null : rules.get(0);
        if (rule == null) {
            issues.add("未配置费用类型「" + StrUtil.blankToDefault(inv.getExpenseType(), "空") + "」的开票合规规则");
        } else {
            String type = StrUtil.blankToDefault(inv.getInvoiceType(), "");
            // 1. 票种
            if (!containsCsv(rule.getInvoiceTypes(), type)) {
                issues.add("票种不合规：应为 " + rule.getInvoiceTypes() + "，实际为 " + StrUtil.blankToDefault(type, "空"));
            }
            // 2. 税点 / 免税
            boolean isFree = Boolean.TRUE.equals(inv.getTaxFree()) || "TAX_FREE_AGENT".equals(type);
            if (Boolean.TRUE.equals(rule.getTaxFree())) {
                if (!isFree) {
                    issues.add("该费用应为免税发票（国际段/免税货代票），实际未免税");
                }
            } else {
                if (isFree) {
                    issues.add("该费用为国内应税项目，不得开具免税发票");
                } else {
                    String rate = normalizeRate(inv.getTaxRate());
                    if (!containsCsv(rule.getTaxRates(), rate)) {
                        issues.add("税点不合规：允许 " + rule.getTaxRates() + "，实际为 " + StrUtil.blankToDefault(rate, "空"));
                    }
                }
            }
            String remarks = StrUtil.blankToDefault(inv.getRemarks(), "");
            // 3. 备注必填要素
            if (Boolean.TRUE.equals(rule.getRequireDeclarationNo())) {
                String no = decl != null ? decl.getDeclarationNo() : inv.getDeclarationNo();
                if (StrUtil.isBlank(no) || !remarks.contains(no)) {
                    issues.add("备注缺少报关单号" + (StrUtil.isBlank(no) ? "（且未关联报关单）" : "：" + no));
                }
            }
            if (Boolean.TRUE.equals(rule.getRequireBlNo())) {
                String blNo = decl == null ? null : decl.getBlNo();
                if (StrUtil.isBlank(blNo)) {
                    issues.add("报关单缺少提运单号，无法校验备注");
                } else if (!remarks.contains(blNo)) {
                    issues.add("备注缺少提运单号：" + blNo);
                }
            }
            if (Boolean.TRUE.equals(rule.getRequireTransportInfo())) {
                List<String> missing = new ArrayList<>();
                if (!remarks.contains("起运")) missing.add("起运地");
                if (!remarks.contains("目的")) missing.add("目的地");
                if (!(remarks.contains("工具") || remarks.contains("车") || remarks.contains("船") || remarks.contains("航班") || remarks.contains("运输"))) missing.add("运输工具");
                if (!(remarks.contains("物品") || remarks.contains("品名") || remarks.contains("货物"))) missing.add("运输物品");
                if (!missing.isEmpty()) {
                    issues.add("备注缺少运输要素：" + String.join("、", missing));
                }
            }
            if (Boolean.TRUE.equals(rule.getRequireSplit())) {
                BigDecimal intl = inv.getIntlAmount() == null ? BigDecimal.ZERO : inv.getIntlAmount();
                BigDecimal dom = inv.getDomesticAmount() == null ? BigDecimal.ZERO : inv.getDomesticAmount();
                BigDecimal total = inv.getAmount() == null ? BigDecimal.ZERO : inv.getAmount();
                if (!Boolean.TRUE.equals(inv.getSplitFlag()) || intl.compareTo(BigDecimal.ZERO) <= 0 || dom.compareTo(BigDecimal.ZERO) <= 0) {
                    issues.add("未分列国际段与国内段金额（国内段港杂费不得并入免税国际货代票）");
                } else if (intl.add(dom).subtract(total).abs().compareTo(new BigDecimal("0.01")) > 0) {
                    issues.add(String.format("国际段 %s + 国内段 %s ≠ 发票金额 %s", strip(intl), strip(dom), strip(total)));
                }
            }
            if (StrUtil.isNotBlank(rule.getRemarkRegex())) {
                try {
                    if (!Pattern.compile(rule.getRemarkRegex()).matcher(remarks).find()) {
                        issues.add("备注不符合规则正则：" + rule.getRemarkRegex());
                    }
                } catch (Exception e) {
                    issues.add("规则备注正则配置有误：" + rule.getRemarkRegex());
                }
            }
        }
        boolean ok = issues.isEmpty();
        inv.setComplianceStatus(ok ? "COMPLIANT" : "NON_COMPLIANT");
        if (ok) {
            inv.setCheckResult("合规：" + (rule != null ? rule.getRuleName() : "") + "，票种/税点/备注要素校验通过");
        } else {
            StringBuilder sb = new StringBuilder("不合规：");
            for (int i = 0; i < issues.size(); i++) {
                sb.append(i + 1).append(") ").append(issues.get(i)).append(i < issues.size() - 1 ? "；" : "");
            }
            inv.setCheckResult(sb.toString());
        }
        expenseMapper.updateById(inv);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("id", inv.getId());
        res.put("complianceStatus", inv.getComplianceStatus());
        res.put("compliant", ok);
        res.put("issues", issues);
        res.put("checkResult", inv.getCheckResult());
        return res;
    }

    // ==================== P1：退税申报（齐套闸口） ====================

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> submitRefund(Map<String, Object> req) {
        List<Long> ids = longList(req.get("declarationIds"));
        if (ids.isEmpty()) {
            throw invalidParamException("请选择要申报的报关单");
        }
        List<String> blocked = new ArrayList<>();
        List<TrDeclarationDO> decls = new ArrayList<>();
        for (Long id : ids) {
            TrDeclarationDO decl = getDecl(id);
            if ("SUBMITTED".equals(decl.getRefundStatus())) {
                throw invalidParamException("报关单 {} 已完成申报，不能重复申报", decl.getDeclarationNo());
            }
            Map<String, Object> kit = recomputeKit(decl);
            if (!Boolean.TRUE.equals(kit.get("ready"))) {
                blocked.add(decl.getDeclarationNo() + "（" + kit.get("summary") + "）");
            }
            decls.add(decl);
        }
        if (!blocked.isEmpty()) {
            throw invalidParamException("齐套校验未通过，禁止提交退税申报：{}", String.join("；", blocked));
        }
        LocalDate today = LocalDate.now();
        String batchMonth = strVal(req.get("batchMonth"));
        if (StrUtil.isBlank(batchMonth)) {
            batchMonth = YearMonth.from(today).toString();
        }
        BigDecimal totalRefund = BigDecimal.ZERO;
        for (TrDeclarationDO d : decls) {
            if (d.getEstimatedRefundAmount() != null) {
                totalRefund = totalRefund.add(d.getEstimatedRefundAmount());
            }
        }
        TrRefundBatchDO batch = new TrRefundBatchDO();
        batch.setBatchNo("TR" + LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss")));
        batch.setBatchMonth(batchMonth);
        batch.setDeclarationIds(ids.stream().map(String::valueOf).collect(Collectors.joining(",")));
        batch.setDeclarationCount(decls.size());
        batch.setTotalRefundAmount(totalRefund);
        batch.setStatus("SUBMITTED");
        batch.setSubmittedBy(StrUtil.blankToDefault(strVal(req.get("operator")), "当前用户"));
        batch.setSubmitTime(LocalDateTime.now());
        batch.setRemark(strVal(req.get("remark")));
        refundBatchMapper.insert(batch);

        int archiveItemsRefreshed = 0;
        for (TrDeclarationDO d : decls) {
            d.setRefundStatus("SUBMITTED");
            d.setRefundBatchId(batch.getId());
            if (d.getDeclareDate() == null) {
                d.setDeclareDate(today);
            }
            if (StrUtil.isBlank(d.getArchiveStatus()) || "NONE".equals(d.getArchiveStatus())) {
                d.setArchiveStatus("PENDING");
            }
            // 申报完成后，刷新 DECLARE 锚点的清单项（归档 5 个工作日等）SLA 截止日
            List<TrChecklistItemDO> items = itemsOf(d.getId());
            for (TrChecklistItemDO item : items) {
                if ("DECLARE".equals(item.getAnchorEvent())) {
                    item.setAnchorDate(d.getDeclareDate());
                    item.setDeadlineDate(calcDeadline(d.getDeclareDate(), item.getLimitType(), item.getLimitValue()));
                    checklistItemMapper.updateById(item);
                    archiveItemsRefreshed++;
                }
            }
            declarationMapper.updateById(d);
            recomputeKit(d);
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("batch", crudService.toMap(batch));
        res.put("declarationCount", decls.size());
        res.put("archiveItemsRefreshed", archiveItemsRefreshed);
        return res;
    }

    // ==================== P1：一票一档归档 ====================

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> createArchive(Long declarationId) {
        TrDeclarationDO decl = getDecl(declarationId);
        TrArchivePackDO existing = archivePackMapper.selectOne(new LambdaQueryWrapper<TrArchivePackDO>()
                .eq(TrArchivePackDO::getDeclarationId, declarationId).last("LIMIT 1"));
        if (existing != null) {
            Map<String, Object> res = verifyArchive(existing.getId());
            res.put("existed", true);
            return res;
        }
        if (!"SUBMITTED".equals(decl.getRefundStatus())) {
            throw invalidParamException("报关单 {} 尚未完成退税申报，完成申报后方可建档归档", decl.getDeclarationNo());
        }
        LocalDate today = LocalDate.now();
        int years = findRetentionYears();
        TrArchivePackDO pack = new TrArchivePackDO();
        pack.setArchiveNo(decl.getDeclarationNo() + "-" + StrUtil.blankToDefault(decl.getSalesperson(), "无业务员")
                + "-" + StrUtil.blankToDefault(decl.getCountry(), "未知国家"));
        pack.setDeclarationId(decl.getId());
        pack.setDeclarationNo(decl.getDeclarationNo());
        pack.setSalesperson(decl.getSalesperson());
        pack.setCountry(decl.getCountry());
        pack.setCustomerName(decl.getCustomerName());
        pack.setExportDate(decl.getExportDate());
        pack.setArchiveDate(today);
        pack.setRetentionYears(years);
        pack.setRetentionEndDate(today.plusYears(years));
        pack.setArchiveStatus("PENDING");
        archivePackMapper.insert(pack);
        decl.setArchiveStatus("PENDING");
        declarationMapper.updateById(decl);
        Map<String, Object> res = verifyArchive(pack.getId());
        res.put("existed", false);
        return res;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> saveArchiveFile(Map<String, Object> req) {
        Long archiveId = longVal(req.get("archiveId"));
        if (archiveId == null) {
            throw invalidParamException("请先选择档案");
        }
        TrArchivePackDO pack = archivePackMapper.selectById(archiveId);
        if (pack == null) {
            throw invalidParamException("档案不存在，请先对已申报的报关单建档");
        }
        TrArchiveFileDO file = new TrArchiveFileDO();
        file.setArchiveId(archiveId);
        file.setDeclarationNo(pack.getDeclarationNo());
        file.setFileType(strVal(req.get("fileType")));
        file.setFileName(strVal(req.get("fileName")));
        file.setFileUrl(strVal(req.get("fileUrl")));
        file.setStorageMode(StrUtil.blankToDefault(strVal(req.get("storageMode")), "PRIMARY"));
        file.setPhysicalLocation(strVal(req.get("physicalLocation")));
        file.setRemark(strVal(req.get("remark")));
        Boolean nameOk = null;
        if (StrUtil.isNotBlank(file.getFileName())) {
            TrDocRuleDO rule = findNameRule();
            if (rule != null) {
                Map<String, String> values = declFieldValues(null);
                values.put("archiveNo", pack.getArchiveNo());
                values.put("declarationNo", pack.getDeclarationNo());
                values.put("salesperson", pack.getSalesperson());
                values.put("country", pack.getCountry());
                values.put("customerName", pack.getCustomerName());
                nameOk = matchNameRule(rule, file.getFileName(), values);
            }
        }
        file.setNameRuleOk(nameOk);
        archiveFileMapper.insert(file);

        // 根据文件存储方式回写档案主表的齐备标识
        if ("PRIMARY".equals(file.getStorageMode()) && StrUtil.isBlank(pack.getElectronicPrimaryUrl())) {
            pack.setElectronicPrimaryUrl(file.getFileUrl());
        } else if ("BACKUP".equals(file.getStorageMode())) {
            pack.setElectronicBackupFlag(true);
        } else if ("PAPER".equals(file.getStorageMode())) {
            pack.setPaperFlag(true);
            if (StrUtil.isBlank(pack.getCabinetNo()) && StrUtil.isNotBlank(file.getPhysicalLocation())) {
                pack.setCabinetNo(file.getPhysicalLocation());
            }
        }
        archivePackMapper.updateById(pack);
        Map<String, Object> res = verifyArchive(archiveId);
        res.put("nameRuleOk", nameOk);
        return res;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> verifyArchive(Long archiveId) {
        TrArchivePackDO pack = archivePackMapper.selectById(archiveId);
        if (pack == null) {
            throw invalidParamException("档案不存在");
        }
        List<TrArchiveFileDO> files = archiveFileMapper.selectList(new LambdaQueryWrapper<TrArchiveFileDO>()
                .eq(TrArchiveFileDO::getArchiveId, archiveId).orderByAsc(TrArchiveFileDO::getId));
        boolean hasPrimary = StrUtil.isNotBlank(pack.getElectronicPrimaryUrl())
                || files.stream().anyMatch(f -> "PRIMARY".equals(f.getStorageMode()) && StrUtil.isNotBlank(f.getFileUrl()));
        boolean hasBackup = Boolean.TRUE.equals(pack.getElectronicBackupFlag())
                || files.stream().anyMatch(f -> "BACKUP".equals(f.getStorageMode()));
        boolean hasPaper = Boolean.TRUE.equals(pack.getPaperFlag())
                || files.stream().anyMatch(f -> "PAPER".equals(f.getStorageMode()));
        List<String> issues = new ArrayList<>();
        if (!hasPrimary) {
            issues.add("缺少电子主档（共享盘）");
        }
        if (!hasBackup) {
            issues.add("缺少电子副本（本地/移动硬盘）");
        }
        if (!hasPaper) {
            issues.add("缺少纸质原件归档");
        }
        List<String> badNames = files.stream()
                .filter(f -> Boolean.FALSE.equals(f.getNameRuleOk()))
                .map(TrArchiveFileDO::getFileName).collect(Collectors.toList());
        if (!badNames.isEmpty()) {
            issues.add("文件命名不合规：" + String.join("、", badNames));
        }
        boolean archived = issues.isEmpty();
        pack.setElectronicBackupFlag(hasBackup);
        pack.setPaperFlag(hasPaper);
        pack.setArchiveStatus(archived ? "ARCHIVED" : "PENDING");
        if (archived && pack.getArchiveDate() == null) {
            pack.setArchiveDate(LocalDate.now());
        }
        if (pack.getRetentionEndDate() == null && pack.getRetentionYears() != null && pack.getArchiveDate() != null) {
            pack.setRetentionEndDate(pack.getArchiveDate().plusYears(pack.getRetentionYears()));
        }
        archivePackMapper.updateById(pack);
        TrDeclarationDO decl = declarationMapper.selectById(pack.getDeclarationId());
        if (decl != null) {
            decl.setArchiveStatus(pack.getArchiveStatus());
            declarationMapper.updateById(decl);
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("archiveId", archiveId);
        res.put("archiveNo", pack.getArchiveNo());
        res.put("archived", archived);
        res.put("archiveStatus", pack.getArchiveStatus());
        res.put("issues", issues);
        res.put("pack", crudService.toMap(pack));
        res.put("files", files.stream().map(crudService::toMap).collect(Collectors.toList()));
        return res;
    }

    // ==================== 工作台总览 ====================

    public Map<String, Object> overview() {
        LocalDate today = LocalDate.now();
        List<TrDeclarationDO> decls = declarationMapper.selectList(new LambdaQueryWrapper<>());
        List<TrChecklistItemDO> items = checklistItemMapper.selectList(new LambdaQueryWrapper<>());
        List<TrSlaBreachDO> breaches = slaBreachMapper.selectList(new LambdaQueryWrapper<>());
        List<TrExpenseInvoiceDO> expenses = expenseMapper.selectList(new LambdaQueryWrapper<>());
        List<TrShipmentConfirmationDO> shipments = shipmentMapper.selectList(new LambdaQueryWrapper<>());
        List<TrArchivePackDO> packs = archivePackMapper.selectList(new LambdaQueryWrapper<>());
        List<TrFilingMaterialDO> materials = filingMaterialMapper.selectList(new LambdaQueryWrapper<>());
        List<TrIcCardDO> cards = icCardMapper.selectList(new LambdaQueryWrapper<>());

        long kitReady = decls.stream().filter(d -> "READY".equals(d.getKitStatus())).count();
        long kitBlocked = decls.stream().filter(d -> "BLOCKED".equals(d.getKitStatus())).count();
        long kitWaiting = decls.stream().filter(d -> "WAITING".equals(d.getKitStatus()) || StrUtil.isBlank(d.getKitStatus())).count();
        long refundSubmitted = decls.stream().filter(d -> "SUBMITTED".equals(d.getRefundStatus())).count();
        long itemPending = items.stream().filter(i -> "PENDING".equals(i.getSubmitStatus())).count();
        long itemOverdue = items.stream().filter(i -> "OVERDUE".equals(i.getSubmitStatus())).count();
        long itemSubmitted = items.stream().filter(i -> "SUBMITTED".equals(i.getSubmitStatus())).count();
        long badNameItems = items.stream().filter(i -> Boolean.FALSE.equals(i.getNameRuleOk())).count();
        long breachPending = breaches.stream().filter(b -> "PENDING".equals(b.getRectifyStatus())).count();
        long expenseBad = expenses.stream().filter(e -> "NON_COMPLIANT".equals(e.getComplianceStatus())).count();
        long shipmentBad = shipments.stream().filter(s -> "INCONSISTENT".equals(s.getCompareStatus())).count();
        long archiveDone = packs.stream().filter(p -> "ARCHIVED".equals(p.getArchiveStatus())).count();
        long archivePending = packs.stream().filter(p -> "PENDING".equals(p.getArchiveStatus())).count();

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("declarationTotal", decls.size());
        res.put("kitReady", kitReady);
        res.put("kitBlocked", kitBlocked);
        res.put("kitWaiting", kitWaiting);
        res.put("refundSubmitted", refundSubmitted);
        res.put("kitRate", (kitReady + kitBlocked) == 0 ? 0 : Math.round(kitReady * 1000.0 / (kitReady + kitBlocked)) / 10.0);
        res.put("itemTotal", items.size());
        res.put("itemPending", itemPending);
        res.put("itemOverdue", itemOverdue);
        res.put("itemSubmitted", itemSubmitted);
        res.put("badNameItems", badNameItems);
        res.put("breachTotal", breaches.size());
        res.put("breachPending", breachPending);
        res.put("expenseBad", expenseBad);
        res.put("shipmentBad", shipmentBad);
        res.put("archiveTotal", packs.size());
        res.put("archiveDone", archiveDone);
        res.put("archivePending", archivePending);

        // 逾期/缺料清单 TOP10
        List<Map<String, Object>> overdueItems = items.stream()
                .filter(i -> "OVERDUE".equals(i.getSubmitStatus()) || "PENDING".equals(i.getSubmitStatus()))
                .filter(i -> i.getDeadlineDate() != null && i.getDeadlineDate().isBefore(today))
                .sorted(Comparator.comparing((TrChecklistItemDO i) -> i.getDeadlineDate()))
                .limit(10)
                .map(i -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", i.getId());
                    m.put("declarationId", i.getDeclarationId());
                    m.put("declarationNo", i.getDeclarationNo());
                    m.put("itemName", i.getItemName());
                    m.put("deptName", i.getDeptName());
                    m.put("deadlineDate", i.getDeadlineDate());
                    m.put("delayDays", i.getDelayDays());
                    m.put("submitStatus", i.getSubmitStatus());
                    return m;
                }).collect(Collectors.toList());
        res.put("overdueItems", overdueItems);

        // 缺料阻断的报关单 TOP10
        List<Map<String, Object>> blockedDecls = decls.stream()
                .filter(d -> "BLOCKED".equals(d.getKitStatus()))
                .sorted(Comparator.comparing(TrDeclarationDO::getId, Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(10)
                .map(d -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", d.getId());
                    m.put("declarationNo", d.getDeclarationNo());
                    m.put("customerName", d.getCustomerName());
                    m.put("kitSummary", d.getKitSummary());
                    return m;
                }).collect(Collectors.toList());
        res.put("blockedDeclarations", blockedDecls);

        // 部门待办统计
        Map<String, int[]> deptMap = new LinkedHashMap<>();
        for (TrChecklistItemDO i : items) {
            if ("SUBMITTED".equals(i.getSubmitStatus()) || "WAIVED".equals(i.getSubmitStatus())) {
                continue;
            }
            String dept = StrUtil.blankToDefault(i.getDeptName(), "未分配");
            int[] arr = deptMap.computeIfAbsent(dept, k -> new int[3]);
            arr[0]++;
            if ("OVERDUE".equals(i.getSubmitStatus()) || (i.getDeadlineDate() != null && i.getDeadlineDate().isBefore(today))) {
                arr[1]++;
            }
            if (Boolean.FALSE.equals(i.getNameRuleOk())) {
                arr[2]++;
            }
        }
        List<Map<String, Object>> deptStats = new ArrayList<>();
        for (Map.Entry<String, int[]> e : deptMap.entrySet()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("deptName", e.getKey());
            m.put("pending", e.getValue()[0]);
            m.put("overdue", e.getValue()[1]);
            m.put("badName", e.getValue()[2]);
            deptStats.add(m);
        }
        deptStats.sort((a, b) -> Integer.compare((int) b.get("overdue"), (int) a.get("overdue")));
        res.put("deptStats", deptStats);

        // 最近报关单
        List<Map<String, Object>> recent = decls.stream()
                .sorted(Comparator.comparing(TrDeclarationDO::getId, Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(8)
                .map(d -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", d.getId());
                    m.put("declarationNo", d.getDeclarationNo());
                    m.put("customerName", d.getCustomerName());
                    m.put("salesperson", d.getSalesperson());
                    m.put("amount", d.getAmount());
                    m.put("currency", d.getCurrency());
                    m.put("exportDate", d.getExportDate());
                    m.put("kitStatus", d.getKitStatus());
                    m.put("refundStatus", d.getRefundStatus());
                    m.put("kitSummary", d.getKitSummary());
                    return m;
                }).collect(Collectors.toList());
        res.put("recentDeclarations", recent);

        // 基础资料到期提醒：备案资料年审/有效期 60 天内、IC 卡到期 60 天内
        LocalDate warnDate = today.plusDays(60);
        List<Map<String, Object>> expiring = new ArrayList<>();
        for (TrFilingMaterialDO m : materials) {
            boolean due = (m.getValidTo() != null && !m.getValidTo().isAfter(warnDate))
                    || !"VALID".equals(m.getReviewStatus());
            if (due) {
                Map<String, Object> x = new LinkedHashMap<>();
                x.put("type", "公司级备案资料");
                x.put("name", m.getMaterialName());
                x.put("dueDate", m.getValidTo());
                x.put("status", m.getReviewStatus());
                expiring.add(x);
            }
        }
        for (TrIcCardDO c : cards) {
            boolean due = (c.getValidTo() != null && !c.getValidTo().isAfter(warnDate)) || !"NORMAL".equals(c.getStatus());
            if (due) {
                Map<String, Object> x = new LinkedHashMap<>();
                x.put("type", "电子口岸IC卡");
                x.put("name", c.getCardType() + " " + c.getCardNo());
                x.put("dueDate", c.getValidTo());
                x.put("status", c.getStatus());
                expiring.add(x);
            }
        }
        res.put("expiringBasicInfo", expiring);

        res.put("nonCompliantExpenses", expenses.stream()
                .filter(e -> "NON_COMPLIANT".equals(e.getComplianceStatus()))
                .limit(5)
                .map(e -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", e.getId());
                    m.put("declarationNo", e.getDeclarationNo());
                    m.put("invoiceNo", e.getInvoiceNo());
                    m.put("expenseType", e.getExpenseType());
                    m.put("checkResult", e.getCheckResult());
                    return m;
                }).collect(Collectors.toList()));
        res.put("inconsistentShipments", shipments.stream()
                .filter(s -> "INCONSISTENT".equals(s.getCompareStatus()))
                .limit(5)
                .map(s -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", s.getId());
                    m.put("declarationNo", s.getDeclarationNo());
                    m.put("diffDetail", s.getDiffDetail());
                    return m;
                }).collect(Collectors.toList()));
        return res;
    }

    // ==================== 内部工具 ====================

    private TrDeclarationDO getDecl(Long id) {
        TrDeclarationDO decl = id == null ? null : declarationMapper.selectById(id);
        if (decl == null) {
            throw invalidParamException("报关单不存在");
        }
        return decl;
    }

    private List<TrChecklistItemDO> itemsOf(Long declarationId) {
        return checklistItemMapper.selectList(new LambdaQueryWrapper<TrChecklistItemDO>()
                .eq(TrChecklistItemDO::getDeclarationId, declarationId)
                .orderByAsc(TrChecklistItemDO::getId));
    }

    private boolean isWorkday(LocalDate date) {
        TrWorkCalendarDO cal = workCalendarMapper.selectOne(new LambdaQueryWrapper<TrWorkCalendarDO>()
                .eq(TrWorkCalendarDO::getCalDate, date).last("LIMIT 1"));
        if (cal != null && StrUtil.isNotBlank(cal.getDayType())) {
            return "WORKDAY".equals(cal.getDayType());
        }
        DayOfWeek w = date.getDayOfWeek();
        return w != DayOfWeek.SATURDAY && w != DayOfWeek.SUNDAY;
    }

    private LocalDate addWorkdays(LocalDate start, int days) {
        LocalDate cur = start;
        int added = 0, guard = 0;
        while (added < days && guard++ < 3650) {
            cur = cur.plusDays(1);
            if (isWorkday(cur)) {
                added++;
            }
        }
        return cur;
    }

    private LocalDate calcDeadline(LocalDate anchor, String limitType, Integer limitValue) {
        if (anchor == null) {
            return null;
        }
        int v = limitValue == null ? 0 : limitValue;
        if ("WORKDAY".equals(limitType)) {
            return addWorkdays(anchor, v);
        }
        if ("MONTH_DAY".equals(limitType)) {
            int day = v <= 0 ? 1 : v;
            YearMonth ym = YearMonth.from(anchor);
            if (anchor.getDayOfMonth() > day) {
                ym = ym.plusMonths(1);
            }
            return ym.atDay(Math.min(day, ym.lengthOfMonth()));
        }
        return anchor.plusDays(v);
    }

    private LocalDate anchorOrFallback(TrDeclarationDO d, String event) {
        String e = StrUtil.blankToDefault(event, "EXPORT");
        LocalDate anchor = switch (e) {
            case "CONTRACT" -> d.getContractDate();
            case "FACTORY_INVOICE" -> d.getFactoryInvoiceDate();
            case "RELEASE" -> d.getReleaseDate();
            case "VESSEL" -> d.getVesselDate();
            case "RECEIPT" -> d.getReceiptDate();
            case "DECLARE" -> d.getDeclareDate();
            case "EXPORT" -> d.getExportDate();
            default -> d.getExportDate();
        };
        if (anchor != null) {
            return anchor;
        }
        return d.getExportDate() != null ? d.getExportDate() : LocalDate.now();
    }

    private boolean matchCondition(String expr, TrDeclarationDO d) {
        if (StrUtil.isBlank(expr)) {
            return true;
        }
        Map<String, Object> props = objectMapper.convertValue(d, new TypeReference<Map<String, Object>>() {});
        for (String raw : expr.split("&&|;")) {
            String token = raw.trim();
            if (token.isEmpty()) {
                continue;
            }
            boolean ne = token.contains("!=");
            String[] kv = token.split(ne ? "!=" : "=", 2);
            if (kv.length < 2) {
                continue;
            }
            String field = kv[0].trim();
            String expect = kv[1].trim();
            Object actualVal = props.get(field);
            String actual = actualVal == null ? "" : String.valueOf(actualVal);
            boolean eq = actual.equalsIgnoreCase(expect) || (truthy(expect) && truthy(actual));
            if (ne ? eq : !eq) {
                return false;
            }
        }
        return true;
    }

    private static boolean truthy(String s) {
        return "true".equalsIgnoreCase(s) || "Y".equalsIgnoreCase(s) || "1".equals(s);
    }

    private TrDocRuleDO findNameRule() {
        List<TrDocRuleDO> rules = docRuleMapper.selectList(new LambdaQueryWrapper<TrDocRuleDO>()
                .eq(TrDocRuleDO::getRuleType, "NAME")
                .eq(TrDocRuleDO::getEnabled, true)
                .orderByAsc(TrDocRuleDO::getId));
        return rules.isEmpty() ? null : rules.get(0);
    }

    private int findRetentionYears() {
        List<TrDocRuleDO> rules = docRuleMapper.selectList(new LambdaQueryWrapper<TrDocRuleDO>()
                .eq(TrDocRuleDO::getRuleType, "RETENTION")
                .eq(TrDocRuleDO::getEnabled, true)
                .orderByAsc(TrDocRuleDO::getId));
        for (TrDocRuleDO r : rules) {
            if (StrUtil.isBlank(r.getDocCategory()) || "ALL".equalsIgnoreCase(r.getDocCategory()) || "ARCHIVE".equals(r.getDocCategory())) {
                return r.getRetentionYears() != null && r.getRetentionYears() > 0 ? r.getRetentionYears() : 5;
            }
        }
        return 5;
    }

    private Map<String, String> declFieldValues(TrDeclarationDO decl) {
        Map<String, String> values = new HashMap<>();
        if (decl != null) {
            values.put("declarationNo", StrUtil.nullToEmpty(decl.getDeclarationNo()));
            values.put("salesperson", StrUtil.nullToEmpty(decl.getSalesperson()));
            values.put("country", StrUtil.nullToEmpty(decl.getCountry()));
            values.put("customerName", StrUtil.nullToEmpty(decl.getCustomerName()));
            values.put("contractNo", StrUtil.nullToEmpty(decl.getContractNo()));
            values.put("blNo", StrUtil.nullToEmpty(decl.getBlNo()));
        }
        return values;
    }

    /**
     * 文件命名校验：优先用 regex；否则按 pattern 中的 {token} 用真实业务值拼正则
     */
    private boolean matchNameRule(TrDocRuleDO rule, String fileName, Map<String, String> values) {
        try {
            if (StrUtil.isNotBlank(rule.getRegex())) {
                return Pattern.compile(rule.getRegex()).matcher(fileName).matches();
            }
            if (StrUtil.isBlank(rule.getPattern())) {
                return true;
            }
            String pattern = rule.getPattern();
            StringBuilder rx = new StringBuilder("^");
            Matcher m = Pattern.compile("\\{(\\w+)\\}").matcher(pattern);
            int last = 0;
            while (m.find()) {
                rx.append(Pattern.quote(pattern.substring(last, m.start())));
                String token = m.group(1);
                String val = values.get(token);
                if ("date".equalsIgnoreCase(token) || "exportDate".equalsIgnoreCase(token) || "declareDate".equalsIgnoreCase(token)) {
                    rx.append("(?:\\d{8}|\\d{4}-\\d{2}-\\d{2})");
                } else if (StrUtil.isNotBlank(val)) {
                    rx.append(Pattern.quote(val));
                } else {
                    rx.append("[^/\\\\]+");
                }
                last = m.end();
            }
            rx.append(Pattern.quote(pattern.substring(last)));
            // 允许文件名带扩展名（如 .pdf / .jpg）
            rx.append("(?:\\.[A-Za-z0-9]{1,10})?$");
            return Pattern.compile(rx.toString()).matcher(fileName).matches();
        } catch (Exception e) {
            return false;
        }
    }

    private List<Map<String, Object>> toListOfMap(List<?> list) {
        return list.stream().map(crudService::toMap).collect(Collectors.toList());
    }

    private static boolean containsCsv(String csv, String value) {
        if (StrUtil.isBlank(csv)) {
            return false;
        }
        for (String s : csv.split(",")) {
            if (s.trim().equalsIgnoreCase(StrUtil.blankToDefault(value, ""))) {
                return true;
            }
        }
        return false;
    }

    private static String normalizeRate(BigDecimal rate) {
        if (rate == null) {
            return "";
        }
        return rate.stripTrailingZeros().toPlainString();
    }

    private static String strip(BigDecimal v) {
        return v == null ? "" : v.stripTrailingZeros().toPlainString();
    }

    private static String strVal(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static Long longVal(Object v) {
        if (v == null || StrUtil.isBlank(String.valueOf(v))) {
            return null;
        }
        if (v instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.valueOf(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static List<Long> longList(Object v) {
        List<Long> res = new ArrayList<>();
        if (v == null) {
            return res;
        }
        if (v instanceof Collection<?> c) {
            for (Object o : c) {
                Long l = longVal(o);
                if (l != null) {
                    res.add(l);
                }
            }
        } else {
            for (String s : String.valueOf(v).split(",")) {
                Long l = longVal(s);
                if (l != null) {
                    res.add(l);
                }
            }
        }
        return res;
    }

    private static BigDecimal decimalVal(Object v) {
        if (v == null || StrUtil.isBlank(String.valueOf(v))) {
            return null;
        }
        try {
            return new BigDecimal(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static LocalDate dateVal(Object v) {
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            if (s.matches("\\d{12,}")) {
                return Instant.ofEpochMilli(Long.parseLong(s)).atZone(ZoneId.systemDefault()).toLocalDate();
            }
            if (s.length() > 10) {
                s = s.substring(0, 10);
            }
            return LocalDate.parse(s);
        } catch (Exception e) {
            return null;
        }
    }
}
