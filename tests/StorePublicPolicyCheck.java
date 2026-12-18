import co.yixiang.yshop.module.infra.api.file.FileApi;
import co.yixiang.yshop.module.product.dal.mysql.cocoflash.StorePublicMapper;
import co.yixiang.yshop.module.product.service.cocoflash.StorePublicService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;

public class StorePublicPolicyCheck {
    static final String ID = "1234567890abcdef1234567890abcdef";
    static final class Files implements FileApi {
        public String createFile(String n,String p,byte[] b) { throw new UnsupportedOperationException(); }
        public byte[] getRestrictedProductFile(Long config,String path) { return new byte[]{1,2,3}; }
    }
    static final class Mapper implements StorePublicMapper {
        final Map<String,Object> row = new HashMap<>();
        final List<Map<String,Object>> events = new ArrayList<>();
        Mapper() { row.put("version",0L); }
        public void ensure(long tenant) {}
        public Map<String,Object> lock(long tenant) { return row; }
        public Map<String,Object> read(long tenant) { return row; }
        public int update(long tenant,long version,String draft,String published) {
            if (((Number)row.get("version")).longValue()!=version) return 0;
            row.put("version",version+1); row.put("draft_json",draft); row.put("published_json",published);
            return 1;
        }
        public void historyAdd(long tenant,long version,long actor,String action,String content) {
            events.add(Map.of("version",version,"actor",actor,"action",action,"content",content));
        }
        public List<Map<String,Object>> history(long tenant) { return events; }
        public void fileAdd(String id,long tenant,String mime,long config,String path,long actor) {}
        public Map<String,Object> file(long tenant,String id) {
            return tenant==1 && ID.equals(id) ? Map.of("mime_type","image/png","storage_config_id",1L,"storage_path","sample") : null;
        }
    }
    static void require(boolean condition,String message) { if (!condition) throw new AssertionError(message); }
    static void rejected(Runnable action,String message) {
        try { action.run(); throw new AssertionError(message); }
        catch (IllegalArgumentException expected) {}
    }
    public static void main(String[] args) {
        var partialDb=new Mapper(); var partialService=new StorePublicService(partialDb,new Files(),new ObjectMapper());
        var incomplete=new StorePublicService.Details("合成店","","",List.of(new StorePublicService.Certificate("待填写证照","","")));
        partialService.change(1,10,"SAVE",new StorePublicService.Change(0,incomplete));
        rejected(()->partialService.change(1,10,"PUBLISH",new StorePublicService.Change(1,incomplete)),"incomplete certificate published");
        var db=new Mapper(); var service=new StorePublicService(db,new Files(),new ObjectMapper());
        var cert=new StorePublicService.Certificate("许可证","DEMO-1",ID);
        var draft=new StorePublicService.Details("合成店","09:00–18:00","合成客服",List.of(cert));
        require(service.published(1)==null && service.document(1,ID,false)==null,"unpublished document exposed");
        service.change(1,10,"SAVE",new StorePublicService.Change(0,draft));
        require(service.published(1)==null && service.document(1,ID,false)==null,"draft document exposed");
        rejected(()->service.change(1,10,"PUBLISH",new StorePublicService.Change(0,draft)),"stale version accepted");
        var alien=new StorePublicService.Details("合成店","09:00","合成客服",List.of(new StorePublicService.Certificate("证照","x","ffffffffffffffffffffffffffffffff")));
        rejected(()->service.change(1,10,"PUBLISH",new StorePublicService.Change(1,alien)),"unowned attachment accepted");
        service.change(1,10,"PUBLISH",new StorePublicService.Change(1,draft));
        require(service.document(1,ID,false)!=null && service.published(1).operator().equals("合成店"),"publication missing");
        service.change(1,10,"WITHDRAW",new StorePublicService.Change(2,null));
        require(service.published(1)==null && service.document(1,ID,false)==null,"withdrawn document exposed");
        require(db.events.size()==3 && db.events.get(2).get("actor").equals(10L),"history missing actor");
        System.out.println("Store publication policy checks passed");
    }
}
