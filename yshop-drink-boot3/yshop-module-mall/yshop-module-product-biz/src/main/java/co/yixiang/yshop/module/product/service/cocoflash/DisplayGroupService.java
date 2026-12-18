package co.yixiang.yshop.module.product.service.cocoflash;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
@ConditionalOnProperty(name="cocoflash.catalog.enabled", havingValue="true")
public class DisplayGroupService {
    public record Product(long id,long version) {}
    public record Edit(long id,long version,List<Product> products,List<DisplayGroupValidation.Dimension> dimensions,List<DisplayGroupValidation.Assignment> assignments) {}
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final CatalogService catalog;
    public DisplayGroupService(JdbcTemplate db,ObjectMapper json,CatalogService catalog){this.db=db;this.json=json;this.catalog=catalog;}
    private String write(Object value){try{return json.writeValueAsString(value);}catch(Exception e){throw new IllegalArgumentException("资料格式无效",e);}}
    private <T>T read(String value,TypeReference<T> type){try{return json.readValue(value,type);}catch(Exception e){throw new IllegalStateException("分组资料待核实",e);}}
    private Map<String, String> readValues(String value) {
        try {
            var node = json.readTree(value);
            if (node == null || !node.isObject()) throw new IllegalArgumentException("规格值格式无效");
            var result = new LinkedHashMap<String, String>();
            var fields = node.fields();
            while (fields.hasNext()) {
                var field = fields.next();
                if (!field.getValue().isTextual()) throw new IllegalArgumentException("规格值必须是文字");
                result.put(field.getKey(), field.getValue().textValue());
            }
            return result;
        } catch (Exception e) {
            throw new IllegalArgumentException("规格值格式无效", e);
        }
    }
    @Transactional(readOnly=true)
    public Map<String,Object> get(long tenant,long id){
        catalog.detail(tenant,id);
        var owner=db.queryForList("SELECT group_id FROM cocoflash_display_group_member WHERE tenant_id=? AND product_id=?",tenant,id);
        long anchor=owner.isEmpty()?id:((Number)owner.get(0).get("group_id")).longValue();
        var rows=db.queryForList("SELECT version,dimensions_json FROM cocoflash_display_group WHERE tenant_id=? AND product_id=?",tenant,anchor);
        if(rows.isEmpty())return Map.of("id",anchor,"version",0,"products",List.of(catalog.detail(tenant,anchor)),"dimensions",List.of(),"assignments",List.of());
        var members=db.queryForList("SELECT product_id FROM cocoflash_display_group_member WHERE tenant_id=? AND group_id=? ORDER BY product_id",tenant,anchor);
        var products=members.isEmpty() ? List.of(catalog.detail(tenant,anchor)) : members.stream().map(r->catalog.detail(tenant,((Number)r.get("product_id")).longValue())).toList();
        var assignments=db.query("SELECT sku_id,values_json FROM cocoflash_display_group_assignment WHERE tenant_id=? AND group_id=? ORDER BY sku_id",(rs,n)->new DisplayGroupValidation.Assignment(rs.getLong(1),readValues(rs.getString(2))),tenant,anchor);
        return Map.of("id",anchor,"version",rows.get(0).get("version"),"products",products,"dimensions",read((String)rows.get(0).get("dimensions_json"),new TypeReference<List<DisplayGroupValidation.Dimension>>(){}),"assignments",assignments);
    }
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> save(long tenant,Edit edit){
        if(edit==null||edit.id()<=0||edit.version()<0||edit.products()==null||edit.products().isEmpty()||edit.products().size()>100||edit.dimensions()==null||edit.assignments()==null)throw new IllegalArgumentException("分组资料不完整");
        var existing=db.queryForList("SELECT version FROM cocoflash_display_group WHERE tenant_id=? AND product_id=? FOR UPDATE",tenant,edit.id());
        long version=existing.isEmpty()?0:((Number)existing.get(0).get("version")).longValue();
        if(version!=edit.version())throw new IllegalArgumentException("分组已变化，请重新读取");
        var ids=new TreeSet<Long>();
        for(var p:edit.products())if(p==null||p.id()<=0||!ids.add(p.id()))throw new IllegalArgumentException("商品重复");
        if(!ids.contains(edit.id()))throw new IllegalArgumentException("缺少主商品");
        Set<Long> skus=new HashSet<>(); Object compatibility=null;
        for(long id:ids){
            var products=db.queryForList("SELECT version,category,retail_product_kind,HEX(source_instance) AS source_key,registration_required,registration_number,registration_valid_until FROM cocoflash_catalog_product WHERE tenant_id=? AND product_id=? FOR UPDATE",tenant,id);
            if(products.size()!=1)throw new IllegalArgumentException("商品不存在或无权访问");
            var p=products.get(0);long expected=edit.products().stream().filter(x->x.id()==id).findFirst().orElseThrow().version();
            if(((Number)p.get("version")).longValue()!=expected)throw new IllegalArgumentException("商品已变化，请重新读取");
            var signature=Arrays.asList(p.get("category"),p.get("retail_product_kind"),p.get("source_key"),p.get("registration_required"),p.get("registration_number"),p.get("registration_valid_until"));
            if(compatibility!=null&&!compatibility.equals(signature))throw new IllegalArgumentException("分类或资质不一致");compatibility=signature;
            var membership=db.queryForList("SELECT group_id FROM cocoflash_display_group_member WHERE tenant_id=? AND product_id=? FOR UPDATE",tenant,id);
            if(!membership.isEmpty()&&((Number)membership.get(0).get("group_id")).longValue()!=edit.id())throw new IllegalArgumentException("商品已属于其他分组");
            db.query("SELECT sku_id FROM cocoflash_catalog_sku WHERE product_id=? AND active=1 FOR UPDATE",rs->{skus.add(rs.getLong(1));},id);
        }
        boolean clear=edit.dimensions().isEmpty()&&edit.assignments().isEmpty();
        if(!clear)DisplayGroupValidation.validate(edit.dimensions(),edit.assignments(),skus);
        db.update("DELETE FROM cocoflash_display_group_assignment WHERE tenant_id=? AND group_id=?",tenant,edit.id());
        db.update("DELETE FROM cocoflash_display_group_member WHERE tenant_id=? AND group_id=?",tenant,edit.id());
        if(clear){
            if(existing.isEmpty()) db.update("INSERT INTO cocoflash_display_group(tenant_id,product_id,version,dimensions_json) VALUES(?,?,1,?)",tenant,edit.id(),"[]");
            else db.update("UPDATE cocoflash_display_group SET version=version+1,dimensions_json=? WHERE tenant_id=? AND product_id=?","[]",tenant,edit.id());
            return get(tenant,edit.id());
        }
        if(existing.isEmpty())db.update("INSERT INTO cocoflash_display_group(tenant_id,product_id,version,dimensions_json) VALUES(?,?,?,?)",tenant,edit.id(),1,write(edit.dimensions()));
        else db.update("UPDATE cocoflash_display_group SET version=version+1,dimensions_json=? WHERE tenant_id=? AND product_id=?",write(edit.dimensions()),tenant,edit.id());
        for(long id:ids)db.update("INSERT INTO cocoflash_display_group_member(tenant_id,group_id,product_id) VALUES(?,?,?)",tenant,edit.id(),id);
        for(var a:edit.assignments())db.update("INSERT INTO cocoflash_display_group_assignment(tenant_id,group_id,sku_id,values_json) VALUES(?,?,?,?)",tenant,edit.id(),a.skuId(),write(a.values()));
        return get(tenant,edit.id());
    }
    @Transactional(readOnly = true)
    public List<Map<String, Object>> project(long tenant, List<Map<String, Object>> products, Set<Long> matching) {
        var byId = new HashMap<Long, Map<String, Object>>();
        for (var product : products) byId.put(((Number) product.get("id")).longValue(), product);
        var result = new ArrayList<Map<String, Object>>();
        var consumed = new HashSet<Long>();
        var membersByGroup = new HashMap<Long, List<Long>>();
        var signaturesByGroup = new HashMap<Long, List<List<Object>>>();
        var assignmentsByGroup = new HashMap<Long, List<DisplayGroupValidation.Assignment>>();
        var invalidGroups = new HashSet<Long>();
        var members = db.queryForList("SELECT m.group_id,m.product_id,p.category,p.retail_product_kind,HEX(p.source_instance) AS source_key,p.registration_required,p.registration_number,p.registration_valid_until FROM cocoflash_display_group_member m LEFT JOIN cocoflash_catalog_product p ON p.tenant_id=m.tenant_id AND p.product_id=m.product_id WHERE m.tenant_id=? ORDER BY m.group_id,m.product_id", tenant);
        for (var row : members) {
            long group = ((Number) row.get("group_id")).longValue();
            membersByGroup.computeIfAbsent(group, ignored -> new ArrayList<>()).add(((Number) row.get("product_id")).longValue());
            signaturesByGroup.computeIfAbsent(group, ignored -> new ArrayList<>()).add(Arrays.asList(row.get("category"), row.get("retail_product_kind"), row.get("source_key"), row.get("registration_required"), row.get("registration_number"), row.get("registration_valid_until")));
        }
        db.query("SELECT a.group_id,a.sku_id,a.values_json,m.product_id AS member_product FROM cocoflash_display_group_assignment a LEFT JOIN cocoflash_catalog_sku s ON s.sku_id=a.sku_id LEFT JOIN cocoflash_display_group_member m ON m.tenant_id=a.tenant_id AND m.group_id=a.group_id AND m.product_id=s.product_id WHERE a.tenant_id=? ORDER BY a.group_id,a.sku_id", rs -> {
            long group = rs.getLong("group_id");
            if (rs.getObject("member_product") == null) invalidGroups.add(group);
            try {
                var values = readValues(rs.getString("values_json"));
                assignmentsByGroup.computeIfAbsent(group, ignored -> new ArrayList<>())
                        .add(new DisplayGroupValidation.Assignment(rs.getLong("sku_id"), values));
            } catch (RuntimeException invalid) {
                invalidGroups.add(group);
            }
        }, tenant);
        var groups = db.queryForList("SELECT product_id,dimensions_json FROM cocoflash_display_group WHERE tenant_id=? ORDER BY product_id", tenant);
        for (var group : groups) {
            long anchor = ((Number) group.get("product_id")).longValue();
            var memberIds = membersByGroup.getOrDefault(anchor, List.of());
            if (memberIds.isEmpty() || invalidGroups.contains(anchor)) continue;
            var signatures = signaturesByGroup.getOrDefault(anchor, List.of());
            if (signatures.size() != memberIds.size() || signatures.get(0).get(0) == null || signatures.get(0).get(1) == null || signatures.get(0).get(2) == null || signatures.get(0).get(3) == null || signatures.stream().anyMatch(signature -> !signature.equals(signatures.get(0)))) continue;
            var visible = memberIds.stream().filter(byId::containsKey).map(byId::get).toList();
            if (visible.isEmpty()) continue;
            var assignments = assignmentsByGroup.getOrDefault(anchor, List.of());
            var map = new HashMap<Long, Map<String, String>>();
            List<DisplayGroupValidation.Dimension> dimensions;
            try {
                dimensions = read((String) group.get("dimensions_json"), new TypeReference<List<DisplayGroupValidation.Dimension>>() {});
                var allowed = new HashSet<Long>();
                for (var assignment : assignments) allowed.add(assignment.skuId());
                DisplayGroupValidation.validate(dimensions, assignments, allowed);
                for (var assignment : assignments) map.put(assignment.skuId(), assignment.values());
            } catch (RuntimeException invalid) {
                continue;
            }
            var skus = new ArrayList<Map<String, Object>>();
            boolean complete = true;
            for (var member : visible) {
                long original = ((Number) member.get("id")).longValue();
                for (Object value : (List<?>) member.get("skus")) {
                    @SuppressWarnings("unchecked") var sku = (Map<String, Object>) value;
                    var values = map.get(((Number) sku.get("id")).longValue());
                    if (values == null) { complete = false; break; }
                    var mapped = new LinkedHashMap<>(sku);
                    mapped.put("values", values);
                    mapped.put("originalProductId", original);
                    skus.add(mapped);
                }
                if (!complete) break;
            }
            if (!complete || skus.isEmpty()) continue;
            consumed.addAll(memberIds);
            if (visible.stream().noneMatch(p -> matching.contains(((Number) p.get("id")).longValue()))) continue;
            var merged = new LinkedHashMap<>(byId.getOrDefault(anchor, visible.get(0)));
            merged.put("dimensions", dimensions.stream().map(d -> Map.of("key", d.key(), "name", d.name(), "unit", d.unit())).toList());
            merged.put("skus", skus);
            result.add(merged);
        }
        for (var product : products) {
            long id = ((Number) product.get("id")).longValue();
            if (!consumed.contains(id) && matching.contains(id)) result.add(product);
        }
        result.sort(Comparator.<Map<String,Object>>comparingInt(p -> ((Number) p.get("sort")).intValue()).reversed().thenComparingLong(p -> ((Number) p.get("id")).longValue()));
        return result;
    }
}
