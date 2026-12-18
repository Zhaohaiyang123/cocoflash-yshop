import co.yixiang.yshop.module.product.service.cocoflash.DisplayGroupValidation;
import java.util.*;

class ValidationTest {
 public static void main(String[] args) {
  var dimensions = List.of(new DisplayGroupValidation.Dimension("power", "度数", "", List.of("100", "125")));
  var a = new DisplayGroupValidation.Assignment(1, Map.of("power", "100"));
  var b = new DisplayGroupValidation.Assignment(2, Map.of("power", "125"));
  DisplayGroupValidation.validate(dimensions, List.of(a,b), Set.of(1L,2L));
  reject(() -> DisplayGroupValidation.validate(dimensions, List.of(a,a), Set.of(1L,2L)));
  reject(() -> DisplayGroupValidation.validate(dimensions, List.of(a), Set.of(1L,2L)));
  reject(() -> DisplayGroupValidation.validate(dimensions, List.of(a,b), Set.of(1L,3L)));
  reject(() -> DisplayGroupValidation.validate(dimensions, List.of(a,new DisplayGroupValidation.Assignment(2,Map.of("power","100"))), Set.of(1L,2L)));
  reject(() -> DisplayGroupValidation.validate(dimensions, List.of(a,new DisplayGroupValidation.Assignment(2,Map.of("power","200"))), Set.of(1L,2L)));
  reject(() -> DisplayGroupValidation.validate(List.of(new DisplayGroupValidation.Dimension("power", "度数", "", List.of("100")),new DisplayGroupValidation.Dimension("other", "度数", "", List.of("A"))), List.of(), Set.of()));
  reject(() -> DisplayGroupValidation.validate(List.of(new DisplayGroupValidation.Dimension("POWER", "度数", "", List.of("100"))), List.of(a), Set.of(1L)));
  System.out.println("PASS one complete mapping and seven invalid mappings");
 }
 static void reject(Runnable r) { try { r.run(); throw new AssertionError("invalid mapping accepted"); } catch (IllegalArgumentException expected) {} }
}
