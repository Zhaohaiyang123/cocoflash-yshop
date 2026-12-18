package co.yixiang.yshop.module.product.dal.mysql.cocoflash;

import org.apache.ibatis.annotations.*;
import java.util.List;
import java.util.Map;

/** Native MyBatis boundary for local catalog storage. */
@Mapper
public interface CatalogMapper {
    @Select("SELECT COUNT(*) FROM system_users WHERE id=#{id} AND tenant_id=#{tenant} AND status=0 AND deleted=0")
    int eligibleStaff(@Param("id") long id, @Param("tenant") long tenant);

    @Select("SELECT COUNT(*) FROM cocoflash_catalog_sync_scope WHERE tenant_id=#{tenant} AND source_instance=UNHEX(#{instance}) AND source_scope=UNHEX(#{scope})")
    int registeredScope(@Param("tenant") long tenant, @Param("instance") String instance, @Param("scope") String scope);

    @Select("SELECT * FROM cocoflash_catalog_product WHERE tenant_id=#{tenant} AND product_id=#{id}")
    Map<String,Object> product(@Param("tenant") long tenant, @Param("id") long id);
    @Select("SELECT * FROM cocoflash_catalog_product WHERE tenant_id=#{tenant} AND product_id=#{id} FOR UPDATE")
    Map<String,Object> lockProduct(@Param("tenant") long tenant, @Param("id") long id);
    @Select("SELECT * FROM cocoflash_catalog_product WHERE tenant_id=#{tenant} AND source_instance=UNHEX(#{instance}) AND source_scope=UNHEX(#{scope}) AND source_code=UNHEX(#{code}) FOR UPDATE")
    Map<String,Object> lockSourceProduct(@Param("tenant") long tenant, @Param("instance") String instance, @Param("scope") String scope, @Param("code") String code);

    String FILTER = "<where> tenant_id=#{tenant} " +
            "<if test='category != null and category != &quot;&quot;'> AND category=#{category} </if>" +
            "<if test='q != null and q != &quot;&quot;'> AND (display_name LIKE CONCAT('%',#{q},'%') OR description LIKE CONCAT('%',#{q},'%') " +
            "<if test='staff'> OR source_display_code LIKE CONCAT('%',#{q},'%') OR EXISTS (SELECT 1 FROM cocoflash_catalog_sku s JOIN cocoflash_erp_sku_identity i ON i.sku_id=s.sku_id WHERE s.product_id=cocoflash_catalog_product.product_id AND (s.source_display_code LIKE CONCAT('%',#{q},'%') OR s.barcode LIKE CONCAT('%',#{q},'%'))) </if>) </if>" +
            "<if test='status != null and status != &quot;&quot;'> <choose>" +
            "<when test='status == &quot;DRAFT&quot;'> AND ever_published=0 AND NOT EXISTS (SELECT 1 FROM cocoflash_catalog_sku ps WHERE ps.product_id=cocoflash_catalog_product.product_id AND ps.published=1) </when>" +
            "<when test='status == &quot;OFF_SALE&quot;'> AND ever_published=1 AND NOT EXISTS (SELECT 1 FROM cocoflash_catalog_sku ps WHERE ps.product_id=cocoflash_catalog_product.product_id AND ps.published=1) </when>" +
            "<when test='status == &quot;ON_SALE&quot;'> AND EXISTS (SELECT 1 FROM cocoflash_catalog_sku ps WHERE ps.product_id=cocoflash_catalog_product.product_id AND ps.published=1) AND NOT EXISTS (SELECT 1 FROM cocoflash_catalog_sku ps WHERE ps.product_id=cocoflash_catalog_product.product_id AND ps.published=0) </when>" +
            "<when test='status == &quot;PARTIAL&quot;'> AND EXISTS (SELECT 1 FROM cocoflash_catalog_sku ps WHERE ps.product_id=cocoflash_catalog_product.product_id AND ps.published=1) AND EXISTS (SELECT 1 FROM cocoflash_catalog_sku ps WHERE ps.product_id=cocoflash_catalog_product.product_id AND ps.published=0) </when>" +
            "<otherwise> AND 1=0 </otherwise> </choose> </if>" +
            "</where>";
    @Select("<script>SELECT * FROM cocoflash_catalog_product " + FILTER + " ORDER BY sort DESC,product_id <if test='limit != null'> LIMIT #{limit} OFFSET #{offset} </if></script>")
    List<Map<String,Object>> products(@Param("tenant") long tenant, @Param("q") String q, @Param("category") String category,
                                      @Param("staff") boolean staff, @Param("status") String status, @Param("limit") Integer limit, @Param("offset") long offset);
    @Select("<script>SELECT COUNT(*) FROM cocoflash_catalog_product " + FILTER + "</script>")
    long countProducts(@Param("tenant") long tenant, @Param("q") String q, @Param("category") String category, @Param("staff") boolean staff, @Param("status") String status);
    @Select("<script>SELECT s.*,i.erp_sku_id FROM cocoflash_catalog_sku s JOIN cocoflash_erp_sku_identity i ON i.sku_id=s.sku_id WHERE s.product_id IN <foreach item='id' collection='ids' open='(' separator=',' close=')'>#{id}</foreach> ORDER BY s.product_id,s.sku_id</script>")
    List<Map<String,Object>> skus(@Param("ids") List<Long> ids);
    @Select("SELECT COUNT(*) FROM cocoflash_catalog_sku WHERE product_id=#{id}")
    int countSkus(@Param("id") long id);
    @Select("SELECT i.sku_id,s.product_id,c.source_display_code,c.barcode,c.values_json,c.available_boxes,c.active,c.issues FROM cocoflash_erp_sku_identity i JOIN yshop_store_product_attr_value s ON s.id=i.sku_id LEFT JOIN cocoflash_catalog_sku c ON c.sku_id=i.sku_id WHERE i.erp_instance=UNHEX(#{instance}) AND i.erp_sku_id=UNHEX(#{code}) FOR UPDATE")
    Map<String,Object> lockIdentity(@Param("instance") String instance, @Param("code") String code);

    @Insert("INSERT INTO yshop_store_product (tenant_id,image,slider_image,store_name,store_info,keyword,cate_id,is_show,deleted) VALUES (#{tenant},'','',#{name},'','','',0,0)")
    @Options(useGeneratedKeys=true, keyProperty="id")
    int insertNativeProduct(Map<String,Object> args);
    @Insert("INSERT INTO yshop_store_product_attr_value (product_id,sku,stock,price,cost,`unique`) VALUES (#{productId},#{code},0,0,0,#{unique})")
    @Options(useGeneratedKeys=true, keyProperty="id")
    int insertNativeSku(Map<String,Object> args);
    @Insert("INSERT INTO cocoflash_erp_sku_identity(sku_id,erp_instance,erp_sku_id) VALUES (#{id},UNHEX(#{instance}),UNHEX(#{code}))")
    int insertIdentity(@Param("id") long id, @Param("instance") String instance, @Param("code") String code);
    @Insert("INSERT INTO cocoflash_catalog_product (product_id,tenant_id,source_instance,source_scope,source_code,source_display_code,display_name,description,image,category,sort,registration_required,dimensions,retail_product_kind,synced_at) VALUES (#{productId},#{tenant},UNHEX(#{instance}),UNHEX(#{scope}),UNHEX(#{code}),#{displayCode},#{name},'',#{image},#{category},0,#{required},#{dimensions},#{kind},NOW(3))")
    int insertCatalogProduct(Map<String,Object> args);
    @Update("UPDATE cocoflash_catalog_product SET source_display_code=#{displayCode},dimensions=#{dimensions},registration_required=#{required},retail_product_kind=#{kind},synced_at=NOW(3) WHERE product_id=#{id} AND tenant_id=#{tenant}")
    int syncProduct(Map<String,Object> args);
    @Update("UPDATE cocoflash_catalog_product SET version=version+1 WHERE product_id=#{id} AND tenant_id=#{tenant}")
    int incrementSourceVersion(@Param("tenant") long tenant, @Param("id") long id);
    @Insert("INSERT INTO cocoflash_catalog_sku(sku_id,product_id,source_display_code,barcode,values_json,available_boxes,active,published,issues) VALUES (#{skuId},#{productId},#{displayCode},#{barcode},#{values},#{stock},#{active},FALSE,#{issues})")
    int insertCatalogSku(Map<String,Object> args);
    @Update("UPDATE cocoflash_catalog_sku SET source_display_code=#{displayCode},barcode=#{barcode},values_json=#{values},available_boxes=#{stock},active=#{active},issues=#{issues} WHERE sku_id=#{skuId} AND product_id=#{productId}")
    int syncSku(Map<String,Object> args);
    @Update("UPDATE cocoflash_catalog_sku SET retail_fen=#{retail},store_fen=#{store},wholesale_fen=#{wholesale} WHERE product_id=#{productId} AND sku_id=#{skuId}")
    int prices(Map<String,Object> args);
    @Update("UPDATE cocoflash_catalog_product SET display_name=#{name},description=#{description},image=#{image},category=#{category},sort=#{sort},registration_number=#{number},registration_document_url=#{document},registration_valid_until=#{validUntil},version=version+1 WHERE tenant_id=#{tenant} AND product_id=#{id}")
    int presentation(Map<String,Object> args);
    @Update("UPDATE cocoflash_catalog_sku SET published=#{published} WHERE sku_id=#{skuId} AND product_id=#{productId}")
    int publication(Map<String,Object> args);
    @Update("UPDATE cocoflash_catalog_product SET version=version+1,ever_published=CASE WHEN #{published}=1 THEN 1 ELSE ever_published END WHERE tenant_id=#{tenant} AND product_id=#{id}")
    int incrementVersion(Map<String,Object> args);
}
