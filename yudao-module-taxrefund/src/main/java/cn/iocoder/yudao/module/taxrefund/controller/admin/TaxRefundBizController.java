package cn.iocoder.yudao.module.taxrefund.controller.admin;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.taxrefund.service.TaxRefundBizService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 退税管理 - 业务规则接口（P0 清单/齐套/SLA + P1 一致性/合规/申报/归档）
 */
@Tag(name = "管理后台 - 退税管理业务")
@RestController
@RequestMapping("/tax-refund")
@Validated
public class TaxRefundBizController {

    @Resource
    private TaxRefundBizService bizService;

    @GetMapping("/overview")
    @Operation(summary = "退税工作台总览")
    @PreAuthorize("@ss.hasPermission('tax-refund:query')")
    public CommonResult<Map<String, Object>> overview() {
        return success(bizService.overview());
    }

    // ==================== P0 ====================

    @PostMapping("/checklist/generate")
    @Operation(summary = "按清单模板生成每票清单任务（含 SLA 截止日）")
    @PreAuthorize("@ss.hasPermission('tax-refund:query')")
    public CommonResult<Map<String, Object>> generateChecklist(@RequestBody Map<String, Object> req) {
        return success(bizService.generateChecklist(toLong(req.get("declarationId"))));
    }

    @PostMapping("/checklist/submit")
    @Operation(summary = "提交清单项")
    @PreAuthorize("@ss.hasPermission('tax-refund:query')")
    public CommonResult<Map<String, Object>> submitChecklistItem(@RequestBody Map<String, Object> req) {
        return success(bizService.submitChecklistItem(req));
    }

    @PostMapping("/checklist/waive")
    @Operation(summary = "清单项免交")
    @PreAuthorize("@ss.hasPermission('tax-refund:query')")
    public CommonResult<Map<String, Object>> waiveChecklistItem(@RequestBody Map<String, Object> req) {
        return success(bizService.waiveChecklistItem(req));
    }

    @DeleteMapping("/checklist/delete")
    @Operation(summary = "删除清单项")
    @PreAuthorize("@ss.hasPermission('tax-refund:query')")
    public CommonResult<Map<String, Object>> deleteChecklistItem(@RequestParam("id") Long id) {
        return success(bizService.deleteChecklistItem(id));
    }

    @PostMapping("/kit/check")
    @Operation(summary = "齐套校验")
    @PreAuthorize("@ss.hasPermission('tax-refund:query')")
    public CommonResult<Map<String, Object>> checkKit(@RequestBody Map<String, Object> req) {
        return success(bizService.checkKit(toLong(req.get("declarationId"))));
    }

    @PostMapping("/sla/scan")
    @Operation(summary = "扫描逾期清单并生成 SLA 违约记录")
    @PreAuthorize("@ss.hasPermission('tax-refund:query')")
    public CommonResult<Map<String, Object>> scanSla() {
        return success(bizService.scanSla());
    }

    // ==================== P1 ====================

    @PostMapping("/shipment/save-and-verify")
    @Operation(summary = "保存装运数据确认单并做一致性比对")
    @PreAuthorize("@ss.hasPermission('tax-refund:query')")
    public CommonResult<Map<String, Object>> saveAndVerifyShipment(@RequestBody Map<String, Object> req) {
        return success(bizService.saveAndVerifyShipment(req));
    }

    @PostMapping("/shipment/verify")
    @Operation(summary = "重新比对装运数据确认单")
    @PreAuthorize("@ss.hasPermission('tax-refund:query')")
    public CommonResult<Map<String, Object>> verifyShipment(@RequestBody Map<String, Object> req) {
        return success(bizService.verifyShipment(toLong(req.get("id"))));
    }

    @PostMapping("/expense/check")
    @Operation(summary = "费用发票合规机检")
    @PreAuthorize("@ss.hasPermission('tax-refund:query')")
    public CommonResult<Map<String, Object>> checkExpense(@RequestBody Map<String, Object> req) {
        return success(bizService.checkExpense(toLong(req.get("id"))));
    }

    @PostMapping("/refund/submit")
    @Operation(summary = "退税申报（齐套校验不通过则阻断）")
    @PreAuthorize("@ss.hasPermission('tax-refund:query')")
    public CommonResult<Map<String, Object>> submitRefund(@RequestBody Map<String, Object> req) {
        return success(bizService.submitRefund(req));
    }

    @PostMapping("/archive/create")
    @Operation(summary = "生成一票一档")
    @PreAuthorize("@ss.hasPermission('tax-refund:query')")
    public CommonResult<Map<String, Object>> createArchive(@RequestBody Map<String, Object> req) {
        return success(bizService.createArchive(toLong(req.get("declarationId"))));
    }

    @PostMapping("/archive/save-file")
    @Operation(summary = "登记档案文件（命名校验）")
    @PreAuthorize("@ss.hasPermission('tax-refund:query')")
    public CommonResult<Map<String, Object>> saveArchiveFile(@RequestBody Map<String, Object> req) {
        return success(bizService.saveArchiveFile(req));
    }

    @PostMapping("/archive/verify")
    @Operation(summary = "归档验收（电子两份 + 纸质 + 命名）")
    @PreAuthorize("@ss.hasPermission('tax-refund:query')")
    public CommonResult<Map<String, Object>> verifyArchive(@RequestBody Map<String, Object> req) {
        return success(bizService.verifyArchive(toLong(req.get("archiveId"))));
    }

    private static Long toLong(Object v) {
        if (v == null) {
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
}
