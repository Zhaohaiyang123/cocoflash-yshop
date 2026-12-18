package co.yixiang.yshop.module.product.service.cocoflash;

import java.util.*;

/** Validates the store's labels against a separately authenticated supplier scope. */
public final class DisplayGroupValidation {
    public record Dimension(String key, String name, String unit, List<String> values) {}
    public record Assignment(long skuId,
            @com.fasterxml.jackson.databind.annotation.JsonDeserialize(using = StrictDisplayValuesDeserializer.class)
            Map<String,String> values) {}
    private DisplayGroupValidation() {}

    public static void validate(List<Dimension> dimensions, List<Assignment> assignments, Set<Long> allowedSkus) {
        if (dimensions == null || dimensions.isEmpty() || dimensions.size() > 12 || assignments == null || assignments.isEmpty() || allowedSkus == null)
            throw new IllegalArgumentException("规格或货品不能为空");
        Map<String,Set<String>> choices = new LinkedHashMap<>();
        Set<String> names = new HashSet<>();
        for (var d : dimensions) {
            if (d == null || d.key() == null || !d.key().matches("[a-z][a-z0-9_]{0,31}") || d.name() == null || d.name().isBlank() || d.name().length() > 40 || d.unit() == null || d.unit().length() > 20 || d.values() == null || d.values().isEmpty() || d.values().size() > 500)
                throw new IllegalArgumentException("规格项无效");
            if (!d.name().equals(d.name().strip()) || !names.add(d.name().strip().toLowerCase(Locale.ROOT)))
                throw new IllegalArgumentException("规格名称无效或重复");
            var vals = new HashSet<String>();
            for (String v : d.values()) if (v == null || v.isBlank() || v.length() > 100 || !v.equals(v.strip()) || !vals.add(v)) throw new IllegalArgumentException("规格值无效或重复");
            if (choices.putIfAbsent(d.key(), vals) != null) throw new IllegalArgumentException("规格项重复");
        }
        Set<Long> seen = new HashSet<>();
        Set<Map<String,String>> combinations = new HashSet<>();
        for (var a : assignments) {
            if (a == null || !allowedSkus.contains(a.skuId()) || !seen.add(a.skuId()) || a.values() == null || !a.values().keySet().equals(choices.keySet())) throw new IllegalArgumentException("货品未绑定或重复");
            for (var e : a.values().entrySet()) if (!choices.get(e.getKey()).contains(e.getValue())) throw new IllegalArgumentException("规格值不在可选范围");
            if (!combinations.add(Map.copyOf(a.values()))) throw new IllegalArgumentException("规格组合重复");
        }
        if (!seen.equals(allowedSkus)) throw new IllegalArgumentException("存在未绑定的货品");
    }
}
