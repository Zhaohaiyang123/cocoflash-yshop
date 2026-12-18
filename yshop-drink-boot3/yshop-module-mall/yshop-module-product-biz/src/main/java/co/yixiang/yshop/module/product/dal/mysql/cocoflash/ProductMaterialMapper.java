package co.yixiang.yshop.module.product.dal.mysql.cocoflash;

import org.apache.ibatis.annotations.*;
import java.util.List;
import java.util.Map;

@Mapper
public interface ProductMaterialMapper {
    @Insert("INSERT INTO cocoflash_product_material(id,tenant_id,product_id,kind,mime_type,storage_config_id,storage_path,created_by,created_at) VALUES (#{id},#{tenant},#{product},#{kind},#{mime},#{config},#{path},#{actor},NOW(3))")
    int insertMaterial(Map<String,Object> values);

    @Select("SELECT * FROM cocoflash_product_material WHERE id=#{id} AND tenant_id=#{tenant} AND product_id=#{product} AND kind=#{kind}")
    Map<String,Object> material(@Param("id") String id, @Param("tenant") long tenant, @Param("product") long product, @Param("kind") String kind);

    @Select("SELECT m.* FROM cocoflash_product_material m JOIN cocoflash_catalog_product p ON p.product_id=m.product_id AND p.tenant_id=m.tenant_id WHERE m.id=#{id} AND m.tenant_id=#{tenant} AND ((m.kind='IMAGE' AND p.image=CONCAT('/app-api/product/cocoflash/material/',m.id)) OR (m.kind='REGISTRATION' AND p.registration_document_url=CONCAT('/app-api/product/cocoflash/material/',m.id))) AND EXISTS (SELECT 1 FROM cocoflash_catalog_sku s WHERE s.product_id=p.product_id AND s.published=1 AND s.active=1)")
    Map<String,Object> published(@Param("id") String id, @Param("tenant") long tenant);

    @Insert("INSERT INTO cocoflash_product_history(tenant_id,product_id,actor_id,action,previous_version,new_version,before_json,after_json,created_at) VALUES(#{tenant},#{product},#{actor},#{action},#{previous},#{next},#{before},#{after},NOW(3))")
    int insertHistory(Map<String,Object> values);

    @Select("SELECT id,actor_id,action,previous_version,new_version,before_json,after_json,created_at FROM cocoflash_product_history WHERE tenant_id=#{tenant} AND product_id=#{product} ORDER BY id DESC")
    List<Map<String,Object>> history(@Param("tenant") long tenant, @Param("product") long product);
    @Select("SELECT id,actor_id,action,previous_version,new_version,before_json,after_json,created_at FROM cocoflash_product_history WHERE tenant_id=#{tenant} AND product_id=#{product} AND id <= #{anchor} ORDER BY id DESC LIMIT #{limit} OFFSET #{offset}")
    List<Map<String,Object>> historyPage(@Param("tenant") long tenant, @Param("product") long product, @Param("limit") int limit, @Param("offset") long offset, @Param("anchor") long anchor);

    @Select("SELECT COUNT(*) FROM cocoflash_product_history WHERE tenant_id=#{tenant} AND product_id=#{product} AND id <= #{anchor}")
    long historyCount(@Param("tenant") long tenant, @Param("product") long product, @Param("anchor") long anchor);

    @Select("SELECT COALESCE(MAX(id),0) FROM cocoflash_product_history WHERE tenant_id=#{tenant} AND product_id=#{product}")
    long historyAnchor(@Param("tenant") long tenant, @Param("product") long product);
}
