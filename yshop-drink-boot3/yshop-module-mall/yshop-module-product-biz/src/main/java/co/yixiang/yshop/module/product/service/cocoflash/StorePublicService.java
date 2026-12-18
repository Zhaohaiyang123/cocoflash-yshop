package co.yixiang.yshop.module.product.service.cocoflash;

import co.yixiang.yshop.module.infra.api.file.FileApi;
import co.yixiang.yshop.module.product.dal.mysql.cocoflash.StorePublicMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(name="cocoflash.catalog.enabled", havingValue="true")
public class StorePublicService {
    public record Certificate(String name, String number, String fileId) {}
    public record Details(String operator, String hours, String contact, List<Certificate> certificates) {}
    public record Change(long version, Details details) {}
    public record View(long version, Details draft, Details published) {}
    public record Content(String mimeType, byte[] bytes) {}
    private final StorePublicMapper db;
    private final FileApi files;
    private final ObjectMapper json;
    public StorePublicService(StorePublicMapper db, FileApi files, ObjectMapper json) {
        this.db=db; this.files=files; this.json=json;
    }
    private Details decode(Object raw) {
        if(raw==null) return null;
        try { return json.readValue(raw.toString(),Details.class); }
        catch(Exception e) { throw new IllegalStateException("门店资料无法读取",e); }
    }
    private String encode(Object value) {
        if(value==null) return null;
        try { return json.writeValueAsString(value); }
        catch(Exception e) { throw new IllegalStateException("门店资料无法保存",e); }
    }
    private View view(Map<String,Object> row) {
        if(row==null) return new View(0,null,null);
        return new View(((Number)row.get("version")).longValue(),decode(row.get("draft_json")),decode(row.get("published_json")));
    }
    public View staff(long tenant) { return view(db.read(tenant)); }
    public Details published(long tenant) { return staff(tenant).published(); }
    private void validate(long tenant, Details details, boolean publishing) {
        if(details==null) throw new IllegalArgumentException("请填写门店资料");
        if(publishing && (blank(details.operator()) || blank(details.hours()) || blank(details.contact()) || details.certificates()==null || details.certificates().isEmpty()))
            throw new IllegalArgumentException("请填写经营主体、营业时间、联系方式及经营证照");
        if(length(details.operator())>200 || length(details.hours())>300 || length(details.contact())>500)
            throw new IllegalArgumentException("门店资料过长");
        if(details.certificates()==null) return;
        if(details.certificates().size()>20) throw new IllegalArgumentException("证照数量过多");
        var seen=new HashSet<String>();
        for(var cert:details.certificates()) {
            if(cert==null || length(cert.name())>200 || length(cert.number())>200 ||
                    (publishing && (blank(cert.name()) || blank(cert.number()) || blank(cert.fileId()))))
                throw new IllegalArgumentException("请填写证照名称、证号并上传本门店证照");
            if(!blank(cert.fileId()) && (!cert.fileId().matches("[0-9a-f]{32}") ||
                    !seen.add(cert.fileId()) || db.file(tenant,cert.fileId())==null))
                throw new IllegalArgumentException("请上传本门店证照");
        }
    }
    private boolean blank(String s) { return s==null || s.isBlank(); }
    private int length(String s) { return s==null?0:s.length(); }
    @Transactional(rollbackFor=Exception.class)
    public View change(long tenant,long actor,String action,Change change) {
        if(change==null || change.version()<0 || !Set.of("SAVE","PUBLISH","WITHDRAW").contains(action)) throw new IllegalArgumentException("资料请求不正确");
        db.ensure(tenant);
        var row=db.lock(tenant);
        View before=view(row);
        if(before.version()!=change.version()) throw new IllegalArgumentException("资料已更新，请刷新后重试");
        Details draft=before.draft(), published=before.published();
        if(!"WITHDRAW".equals(action)) { validate(tenant,change.details(),"PUBLISH".equals(action)); draft=change.details(); }
        if("PUBLISH".equals(action)) published=draft;
        if("WITHDRAW".equals(action)) published=null;
        if(db.update(tenant,before.version(),encode(draft),encode(published))!=1) throw new IllegalArgumentException("资料已更新，请刷新后重试");
        var event=new LinkedHashMap<String,Object>(); event.put("draft",draft); event.put("published",published);
        db.historyAdd(tenant,before.version()+1,actor,action,encode(event));
        return new View(before.version()+1,draft,published);
    }
    public List<Map<String,Object>> history(long tenant) { return db.history(tenant); }
    @Transactional(rollbackFor=Exception.class)
    public String upload(long tenant,long actor,byte[] bytes) {
        String mime=ProductMaterialService.validate("REGISTRATION",bytes);
        String id=UUID.randomUUID().toString().replace("-","");
        String path="_cocoflash_product_private/"+id;
        long config=files.createRestrictedProductFile(path,bytes,mime);
        db.fileAdd(id,tenant,mime,config,path,actor);
        return id;
    }
    public Content document(long tenant,String id,boolean staff) {
        if(id==null || !id.matches("[0-9a-f]{32}")) return null;
        if(!staff) {
            Details active=published(tenant);
            if(active==null || active.certificates()==null || active.certificates().stream().noneMatch(c -> id.equals(c.fileId()))) return null;
        }
        var record=db.file(tenant,id);
        if(record==null) return null;
        byte[] content=files.getRestrictedProductFile(((Number)record.get("storage_config_id")).longValue(),(String)record.get("storage_path"));
        return content==null?null:new Content((String)record.get("mime_type"),content);
    }
}
