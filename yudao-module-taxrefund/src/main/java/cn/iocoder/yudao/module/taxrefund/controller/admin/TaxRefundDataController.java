package cn.iocoder.yudao.module.taxrefund.controller.admin;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.taxrefund.service.TaxRefundCrudService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

/**
 * 退税管理 - 通用数据 CRUD（基础资料、清单模板、SLA 规则、发票规则、档案等）
 */
@Tag(name = "管理后台 - 退税管理数据")
@RestController
@RequestMapping("/tax-refund/data")
@Validated
public class TaxRefundDataController {

    @Resource
    private TaxRefundCrudService crudService;

    @GetMapping("/{entity}/page")
    @Operation(summary = "分页查询")
    @PreAuthorize("@ss.hasPermission('tax-refund:query')")
    public CommonResult<PageResult<Map<String, Object>>> page(@PathVariable("entity") String entity,
                                                              @RequestParam Map<String, Object> params) {
        return success(crudService.page(entity, params));
    }

    @GetMapping("/{entity}/list")
    @Operation(summary = "列表查询（不分页）")
    @PreAuthorize("@ss.hasPermission('tax-refund:query')")
    public CommonResult<List<Map<String, Object>>> list(@PathVariable("entity") String entity,
                                                        @RequestParam Map<String, Object> params) {
        return success(crudService.list(entity, params));
    }

    @GetMapping("/{entity}/get")
    @Operation(summary = "详情")
    @PreAuthorize("@ss.hasPermission('tax-refund:query')")
    public CommonResult<Map<String, Object>> get(@PathVariable("entity") String entity, @RequestParam("id") Long id) {
        return success(crudService.get(entity, id));
    }

    @PostMapping("/{entity}/create")
    @Operation(summary = "新增")
    @PreAuthorize("@ss.hasPermission('tax-refund:query')")
    public CommonResult<Map<String, Object>> create(@PathVariable("entity") String entity,
                                                    @RequestBody Map<String, Object> body) {
        return success(crudService.create(entity, body));
    }

    @PostMapping("/{entity}/update")
    @Operation(summary = "修改")
    @PreAuthorize("@ss.hasPermission('tax-refund:query')")
    public CommonResult<Map<String, Object>> update(@PathVariable("entity") String entity,
                                                    @RequestBody Map<String, Object> body) {
        return success(crudService.update(entity, body));
    }

    @DeleteMapping("/{entity}/delete")
    @Operation(summary = "删除")
    @PreAuthorize("@ss.hasPermission('tax-refund:query')")
    public CommonResult<Boolean> delete(@PathVariable("entity") String entity, @RequestParam("id") Long id) {
        crudService.delete(entity, id);
        return success(true);
    }
}
