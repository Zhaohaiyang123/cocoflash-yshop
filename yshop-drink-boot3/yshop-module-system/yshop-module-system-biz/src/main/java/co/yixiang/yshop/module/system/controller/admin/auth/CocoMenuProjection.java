package co.yixiang.yshop.module.system.controller.admin.auth;

import co.yixiang.yshop.module.system.dal.dataobject.permission.MenuDO;
import java.util.*;
import java.util.stream.Collectors;

/** A navigation projection only; it neither grants nor changes permissions. */
final class CocoMenuProjection {
    private static final Map<String, List<String>> PAGES = Map.ofEntries(
        Map.entry("mall/product/storeProduct/index", List.of("shop:store-product:query")),
        Map.entry("mall/store/shop/index", List.of("store:shop:update")),
        Map.entry("mall/order/cocoflash/desk/index", List.of("order:store-order:query")),
        Map.entry("mall/order/cocoflash/afterSales/index", List.of("cocoflash:after-sale:query")),
        Map.entry("mall/order/cocoflash/finance/index", List.of("cocoflash:ledger:finance")),
        Map.entry("mall/order/cocoflash/hold/index", List.of("order:store-order:query", "member:qualification:review")),
        Map.entry("mall/order/cocoflash/rule/index", List.of("infra:config:query")),
        Map.entry("member/cocoflash/qualification/index", List.of("member:qualification:query")),
        Map.entry("mall/member/user/index", List.of("member:user:query")),
        Map.entry("system/user/index", List.of("system:user:query")),
        Map.entry("system/role/index", List.of("system:role:query")),
        Map.entry("system/menu/index", List.of("system:menu:query")),
        Map.entry("system/dept/index", List.of("system:dept:query")));

    static List<MenuDO> routes(List<MenuDO> assigned, List<MenuDO> metadata) {
        Set<String> permissions = assigned.stream().map(MenuDO::getPermission).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, MenuDO> all = metadata.stream().collect(Collectors.toMap(MenuDO::getId, m -> m, (a, b) -> a));
        Map<Long, MenuDO> selected = new LinkedHashMap<>();
        for (MenuDO page : metadata) {
            String component = page.getComponent();
            if (component == null) continue;
            component = component.replaceFirst("^/+", "");
            List<String> required = PAGES.get(component);
            if (required == null || !permissions.containsAll(required)) continue;
            List<MenuDO> path = new ArrayList<>();
            Set<Long> seen = new HashSet<>();
            MenuDO node = page;
            while (node != null && seen.add(node.getId()) && Integer.valueOf(0).equals(node.getStatus())) {
                path.add(node);
                if (MenuDO.ID_ROOT.equals(node.getParentId())) break;
                node = all.get(node.getParentId());
            }
            if (path.isEmpty() || !MenuDO.ID_ROOT.equals(path.get(path.size() - 1).getParentId())) continue;
            path.forEach(item -> selected.put(item.getId(), item));
        }
        return new ArrayList<>(selected.values());
    }
    static boolean storeAllowed(Long tenantId, Integer status, Long configuredTenant) {
        return configuredTenant != null && configuredTenant > 0 && configuredTenant.equals(tenantId)
                && Integer.valueOf(0).equals(status);
    }
    private CocoMenuProjection() {}
}
