package co.yixiang.yshop.module.product.dal.mysql.cocoflash;

import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.*;

@Mapper
public interface StorePublicMapper {
    @Insert("INSERT IGNORE INTO cocoflash_store_public(tenant_id,version) VALUES(#{tenant},0)")
    void ensure(@Param("tenant") long tenant);
    @Select("SELECT * FROM cocoflash_store_public WHERE tenant_id=#{tenant} FOR UPDATE")
    Map<String,Object> lock(@Param("tenant") long tenant);
    @Select("SELECT * FROM cocoflash_store_public WHERE tenant_id=#{tenant}")
    Map<String,Object> read(@Param("tenant") long tenant);
    @Update("UPDATE cocoflash_store_public SET version=version+1,draft_json=#{draft},published_json=#{published} WHERE tenant_id=#{tenant} AND version=#{version}")
    int update(@Param("tenant") long tenant, @Param("version") long version, @Param("draft") String draft, @Param("published") String published);
    @Insert("INSERT INTO cocoflash_store_public_history(tenant_id,version,actor_id,action,content_json,created_at) VALUES(#{tenant},#{version},#{actor},#{action},#{content},NOW(3))")
    void historyAdd(@Param("tenant") long tenant, @Param("version") long version, @Param("actor") long actor, @Param("action") String action, @Param("content") String content);
    @Select("SELECT version,actor_id,action,content_json,created_at FROM cocoflash_store_public_history WHERE tenant_id=#{tenant} ORDER BY version DESC LIMIT 100")
    List<Map<String,Object>> history(@Param("tenant") long tenant);
    @Insert("INSERT INTO cocoflash_store_public_file(id,tenant_id,mime_type,storage_config_id,storage_path,created_by,created_at) VALUES(#{id},#{tenant},#{mime},#{config},#{path},#{actor},NOW(3))")
    void fileAdd(@Param("id") String id, @Param("tenant") long tenant, @Param("mime") String mime, @Param("config") long config, @Param("path") String path, @Param("actor") long actor);
    @Select("SELECT * FROM cocoflash_store_public_file WHERE tenant_id=#{tenant} AND id=#{id}")
    Map<String,Object> file(@Param("tenant") long tenant, @Param("id") String id);
}
