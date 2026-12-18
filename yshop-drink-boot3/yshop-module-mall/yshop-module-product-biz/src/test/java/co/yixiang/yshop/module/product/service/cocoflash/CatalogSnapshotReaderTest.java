package co.yixiang.yshop.module.product.service.cocoflash;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class CatalogSnapshotReaderTest {
    private final CatalogSource.Dimension dimension = new CatalogSource.Dimension("power","度数","度");
    private CatalogSource.Sku sku(String id, String value, Integer stock, boolean active) {
        return new CatalogSource.Sku(id,"CODE-"+id,"",Map.of("power",value),stock,active,List.of());
    }
    private CatalogSource.Product product(List<CatalogSource.Sku> skus) {
        return new CatalogSource.Product("P","CODE-P","商品","分类",true,List.of(dimension),skus);
    }
    private CatalogSource source(java.util.function.Function<String,CatalogSource.Page> read) {
        return new CatalogSource() {
            public String instance() { return "instance"; }
            public String scope() { return "scope"; }
            public Page read(String cursor) { return read.apply(cursor); }
        };
    }
    @Test void assemblesSplitProductsAndDetectsRealDuplicateTuples() {
        var a = sku("A","0",0,true);
        var b = sku("B","0",null,true);
        var inactive = sku("C","0",5,false);
        var source = source(c -> c == null
                ? new CatalogSource.Page("instance","scope",null,"next",true,List.of(product(List.of(a))))
                : new CatalogSource.Page("instance","scope","next",null,true,List.of(product(List.of(b,inactive)))));
        var snapshot = CatalogSnapshotReader.read(source);
        assertEquals(1,snapshot.products().size());
        assertEquals(List.of("CODE-B"),snapshot.unknownStock());
        var skus = snapshot.products().get(0).skus();
        assertEquals(3,skus.size());
        assertEquals("DUPLICATE_COMBINATION",skus.get(0).issues().get(0).code());
        assertEquals("DUPLICATE_COMBINATION",skus.get(1).issues().get(0).code());
        assertTrue(skus.get(2).issues().isEmpty());
        assertEquals(0,skus.get(0).availableBoxes());
        assertNull(skus.get(1).availableBoxes());
    }
    @Test void fixtureControlsRequireTheDedicatedTestProfile() {
        var env = new org.springframework.mock.env.MockEnvironment();
        assertThrows(IllegalStateException.class,() -> new LocalCatalogSource("synthetic","/tmp/fixture-control.txt",env));
        assertThrows(IllegalStateException.class,() -> new LocalCatalogSource("unexpected","",env));
        env.setActiveProfiles("cocoflash-source-fault");
        assertThrows(IllegalStateException.class,() -> new LocalCatalogSource("synthetic","relative",env));
        assertDoesNotThrow(() -> new LocalCatalogSource("synthetic","",env));
    }
    @Test void rejectsMissingSecondPageAndScopeCursorChanges() {
        var first = new CatalogSource.Page("instance","scope",null,"next",true,List.of(product(List.of(sku("A","0",1,true)))));
        var failed = source(c -> { if(c == null) return first; throw new IllegalStateException("secret"); });
        assertEquals("第 2 页读取失败",assertThrows(IllegalArgumentException.class,() -> CatalogSnapshotReader.read(failed)).getMessage());
        var wrongScope = source(c -> c == null ? first : new CatalogSource.Page("instance","other","next",null,true,List.of()));
        assertTrue(assertThrows(IllegalArgumentException.class,() -> CatalogSnapshotReader.read(wrongScope)).getMessage().contains("范围或游标"));
        var loop = source(c -> c == null ? first : new CatalogSource.Page("instance","scope","next","next",true,List.of()));
        assertTrue(assertThrows(IllegalArgumentException.class,() -> CatalogSnapshotReader.read(loop)).getMessage().contains("游标重复"));
        var missing = source(c -> c == null ? first : new CatalogSource.Page("instance","scope","next",null,false,List.of()));
        assertTrue(assertThrows(IllegalArgumentException.class,() -> CatalogSnapshotReader.read(missing)).getMessage().contains("完整性"));
    }
    @Test void rejectsAmbiguousIdentityAndConflictingCrossPageData() {
        var first = new CatalogSource.Page("instance","scope",null,"next",true,List.of(product(List.of(sku("A","0",1,true)))));
        var repeated = source(c -> c == null ? first : new CatalogSource.Page("instance","scope","next",null,true,List.of(product(List.of(sku("A","100",1,true))))));
        assertTrue(assertThrows(IllegalArgumentException.class,() -> CatalogSnapshotReader.read(repeated)).getMessage().contains("货品编号重复"));
        var altered = new CatalogSource.Product("P","CODE-P","不同名称","分类",true,List.of(dimension),List.of(sku("B","100",1,true)));
        var inconsistent = source(c -> c == null ? first : new CatalogSource.Page("instance","scope","next",null,true,List.of(altered)));
        assertTrue(assertThrows(IllegalArgumentException.class,() -> CatalogSnapshotReader.read(inconsistent)).getMessage().contains("跨页"));
    }
    @Test void emptyDimensionsRequireEveryEmptySkuToCarryTheUnverifiedIssue() {
        var warning = new CatalogPublicationRules.Issue("UNVERIFIED_SELLING_DIMENSIONS","销售规格待核实");
        var checked = new CatalogSource.Sku("A","code-A","",Map.of(),3,true,List.of(warning));
        var pending = new CatalogSource.Product("P","code-P","待核查","",true,List.of(),List.of(checked));
        var good = source(c -> new CatalogSource.Page("instance","scope",null,null,true,List.of(pending)));
        var snapshot = CatalogSnapshotReader.read(good);
        assertTrue(snapshot.products().get(0).dimensions().isEmpty());
        assertEquals("UNVERIFIED_SELLING_DIMENSIONS",snapshot.products().get(0).skus().get(0).issues().get(0).code());

        var noWarning = new CatalogSource.Sku("B","code-B","",Map.of(),3,true,List.of());
        var mixed = new CatalogSource.Product("P","code-P","待核查","",true,List.of(),List.of(checked,noWarning));
        var missing = source(c -> new CatalogSource.Page("instance","scope",null,null,true,List.of(mixed)));
        assertThrows(IllegalArgumentException.class,() -> CatalogSnapshotReader.read(missing));

        var fabricated = new CatalogSource.Sku("C","code-C","",Map.of("power","0"),3,true,List.of(warning));
        var inconsistent = new CatalogSource.Product("P","code-P","待核查","",true,List.of(),List.of(fabricated));
        var extra = source(c -> new CatalogSource.Page("instance","scope",null,null,true,List.of(inconsistent)));
        assertThrows(IllegalArgumentException.class,() -> CatalogSnapshotReader.read(extra));
    }

}
