package co.yixiang.yshop.module.system.controller.admin.auth;

import co.yixiang.yshop.module.system.dal.dataobject.permission.MenuDO;
import java.util.*;

class CocoMenuProjectionTest {
    private MenuDO menu(long id, long parent, String component, String permission, int status) {
        MenuDO m = new MenuDO(); m.setId(id); m.setParentId(parent); m.setComponent(component);
        m.setPermission(permission); m.setStatus(status); m.setSort((int) id); m.setType(component.isEmpty() ? 1 : 2); return m;
    }
    void queryAloneCompletesEnabledParentsWithoutAddingButtons() {
        MenuDO root=menu(1,0,"", "",0), page=menu(2,1,"mall/product/storeProduct/index","",0);
        MenuDO query=menu(3,2,"","shop:store-product:query",0);
        List<MenuDO> all=List.of(root,page,query);
        assertEquals(Set.of(1L,2L), ids(CocoMenuProjection.routes(List.of(query),all)));
        assertTrue(CocoMenuProjection.routes(List.of(),all).isEmpty());
        assertTrue(CocoMenuProjection.routes(List.of(menu(4,2,"","shop:store-product:update",0)),all).isEmpty());
        root.setStatus(1);
        assertTrue(CocoMenuProjection.routes(List.of(query),all).isEmpty());
    }
    void separateRightsAndMissingParent() {
        MenuDO root=menu(1,0,"","",0), finance=menu(2,1,"mall/order/cocoflash/finance/index","",0);
        MenuDO order=menu(3,1,"mall/order/cocoflash/desk/index","",0);
        MenuDO q=menu(4,3,"","order:store-order:query",0);
        assertEquals(Set.of(1L,3L), ids(CocoMenuProjection.routes(List.of(q), List.of(root, finance,order,q))));
        assertTrue(CocoMenuProjection.routes(List.of(q),List.of(order,q)).isEmpty());
    }
    void wrongPermissionDoesNotOpenProducts() {
        MenuDO root=menu(1,0,"", "",0), page=menu(2,1,"mall/product/storeProduct/index","",0);
        MenuDO update=menu(4,2,"","shop:store-product:update",0);
        assertTrue(CocoMenuProjection.routes(List.of(update),List.of(root,page,update)).isEmpty());
    }
    void afterSalesRequiresItsOwnQueryRight() {
        MenuDO root=menu(1,0,"","",0), page=menu(2,1,"mall/order/cocoflash/afterSales/index","",0);
        MenuDO query=menu(3,2,"","cocoflash:after-sale:query",0);
        MenuDO order=menu(4,2,"","order:store-order:query",0);
        MenuDO review=menu(5,2,"","cocoflash:after-sale:review",0);
        var all=List.of(root,page,query,order,review);
        assertEquals(Set.of(1L,2L),ids(CocoMenuProjection.routes(List.of(query),all)));
        assertTrue(CocoMenuProjection.routes(List.of(order,review),all).isEmpty());
    }
    void sortsByExistingMetadata() {
        MenuDO root=menu(1,0,"","",0), a=menu(2,1,"mall/order/cocoflash/desk/index","",0);
        MenuDO b=menu(3,1,"mall/order/cocoflash/finance/index","",0);
        a.setSort(9); b.setSort(1);
        MenuDO q=menu(4,2,"","order:store-order:query",0), f=menu(5,3,"","cocoflash:ledger:finance",0);
        var tree=co.yixiang.yshop.module.system.convert.auth.AuthConvert.INSTANCE.buildMenuTree(
            CocoMenuProjection.routes(List.of(q,f),List.of(root,a,b,q,f)));
        assertEquals(3L,tree.get(0).getChildren().get(0).getId());
        assertEquals(2L,tree.get(0).getChildren().get(1).getId());
    }
    void tenantAndEmployeeScope() {
        assertTrue(CocoMenuProjection.storeAllowed(7L, 0, 7L));
        assertTrue(!CocoMenuProjection.storeAllowed(8L, 0, 7L));
        assertTrue(!CocoMenuProjection.storeAllowed(7L, 1, 7L));
        assertTrue(!CocoMenuProjection.storeAllowed(7L, 0, 0L));
        assertTrue(!CocoMenuProjection.storeAllowed(null, 0, 7L));
    }
    public static void main(String[] args) {
        CocoMenuProjectionTest t = new CocoMenuProjectionTest();
        t.queryAloneCompletesEnabledParentsWithoutAddingButtons(); t.separateRightsAndMissingParent();
        t.wrongPermissionDoesNotOpenProducts(); t.afterSalesRequiresItsOwnQueryRight(); t.sortsByExistingMetadata(); t.tenantAndEmployeeScope();
        System.out.println("CocoMenuProjectionTest: PASS");
    }
    private static void assertTrue(boolean value) { if (!value) throw new AssertionError("unexpected route"); }
    private static void assertEquals(Object expected, Object actual) { if (!expected.equals(actual)) throw new AssertionError("expected " + expected + " but got " + actual); }
    private Set<Long> ids(List<MenuDO> menus) { Set<Long> out=new HashSet<>(); menus.forEach(m -> out.add(m.getId())); return out; }
}
