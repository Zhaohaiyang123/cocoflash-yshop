package co.yixiang.yshop.module.product.controller.admin.cocoflash;

import co.yixiang.yshop.framework.common.pojo.CommonResult;
import co.yixiang.yshop.framework.security.core.util.SecurityFrameworkUtils;
import co.yixiang.yshop.module.product.dal.mysql.cocoflash.CatalogMapper;
import co.yixiang.yshop.module.product.service.cocoflash.DisplayGroupService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
import java.util.function.Supplier;

@RestController
@RequestMapping("/product/cocoflash/display-group")
@ConditionalOnProperty(name = "cocoflash.catalog.enabled", havingValue = "true")
public class DisplayGroupController {
    private final DisplayGroupService service;
    private final CatalogMapper mapper;
    private final long configuredTenant;

    public DisplayGroupController(DisplayGroupService service, CatalogMapper mapper,
                                  @Value("${cocoflash.catalog.tenant-id}") long tenant) {
        this.service = service;
        this.mapper = mapper;
        this.configuredTenant = tenant;
    }

    private long tenant() {
        var user = SecurityFrameworkUtils.getLoginUser();
        if (user == null || user.getId() == null ||
                (user.getTenantId() != null && user.getTenantId() != configuredTenant) ||
                mapper.eligibleStaff(user.getId(), configuredTenant) != 1) {
            throw new org.springframework.security.access.AccessDeniedException("Catalog tenant mismatch");
        }
        return configuredTenant;
    }

    @GetMapping
    @PreAuthorize("@ss.hasPermission('shop:store-product:query')")
    public CommonResult<Map<String, Object>> get(@RequestParam long id) {
        return result(() -> service.get(tenant(), id));
    }

    @PutMapping
    @PreAuthorize("@ss.hasPermission('shop:store-product:update')")
    public CommonResult<Map<String, Object>> save(@RequestBody DisplayGroupService.Edit request) {
        return result(() -> service.save(tenant(), request));
    }

    private <T> CommonResult<T> result(Supplier<T> action) {
        try {
            return CommonResult.success(action.get());
        } catch (DuplicateKeyException e) {
            return CommonResult.error(409, "商品分组已变化，请刷新后重试");
        } catch (IllegalArgumentException e) {
            if (e.getMessage() != null && e.getMessage().contains("已变化")) {
                return CommonResult.error(409, "商品已被修改，请刷新后重试");
            }
            return CommonResult.error(400, "商品数据不符合要求：" + e.getMessage());
        }
    }
}
