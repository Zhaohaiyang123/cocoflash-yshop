package co.yixiang.yshop.module.product.service.cocoflash;

import co.yixiang.yshop.module.infra.api.file.FileApi;
import co.yixiang.yshop.module.product.dal.mysql.cocoflash.CatalogMapper;
import co.yixiang.yshop.module.product.dal.mysql.cocoflash.ProductMaterialMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.util.*;

@Service
@ConditionalOnProperty(name="cocoflash.catalog.enabled", havingValue="true")
public class ProductMaterialService {
    private static final String URL = "/app-api/product/cocoflash/material/";
    private static final String PATH = "_cocoflash_product_private/";
    private static final int MAX_BYTES = 5 * 1024 * 1024;
    private final ProductMaterialMapper materials;
    private final CatalogMapper catalog;
    private final FileApi files;
    private final ObjectMapper json;

    public ProductMaterialService(ProductMaterialMapper materials, CatalogMapper catalog, FileApi files, ObjectMapper json) {
        this.materials=materials; this.catalog=catalog; this.files=files; this.json=json;
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,String> upload(long tenant, long product, long version, long actor, String kind, byte[] content) {
        var current = catalog.lockProduct(tenant, product);
        if (current == null || ((Number)current.get("version")).longValue() != version)
            throw new IllegalArgumentException("商品不存在或版本已变化");
        if (!"IMAGE".equals(kind) && !"REGISTRATION".equals(kind)) throw new IllegalArgumentException("资料类型不正确");
        String mime = validate(kind, content);
        String id = UUID.randomUUID().toString().replace("-", "");
        String path = PATH + id;
        Long config = files.createRestrictedProductFile(path, content, mime);
        materials.insertMaterial(CatalogImportRepository.args("id",id,"tenant",tenant,"product",product,"kind",kind,
                "mime",mime,"config",config,"path",path,"actor",actor));
        return Map.of("id",id,"url",URL+id,"kind",kind,"mediaType",mime);
    }

    static String validate(String kind, byte[] content) {
        if (content == null || content.length == 0 || content.length > MAX_BYTES)
            throw new IllegalArgumentException("文件为空或超过 5 MB");
        boolean pdf = content.length >= 5 && content[0]=='%' && content[1]=='P' && content[2]=='D' && content[3]=='F' && content[4]=='-';
        if (pdf && "REGISTRATION".equals(kind)) {
            try (var document = org.apache.pdfbox.pdmodel.PDDocument.load(new ByteArrayInputStream(content),
                    org.apache.pdfbox.io.MemoryUsageSetting.setupMainMemoryOnly(10L * 1024 * 1024))) {
                if (!document.isEncrypted() && document.getNumberOfPages() > 0)
                    return "application/pdf";
            } catch (Exception ignored) {}
            throw new IllegalArgumentException("证照 PDF 无法读取");
        }
        boolean jpeg = content.length >= 3 && (content[0]&255)==255 && (content[1]&255)==216 && (content[2]&255)==255;
        boolean png = content.length >= 8 && (content[0]&255)==137 && content[1]=='P' && content[2]=='N' && content[3]=='G' && content[4]==13 && content[5]==10 && content[6]==26 && content[7]==10;
        if (jpeg || png) {
            try (var stream = ImageIO.createImageInputStream(new ByteArrayInputStream(content))) {
                var readers = ImageIO.getImageReaders(stream);
                if (readers.hasNext()) {
                    var reader = readers.next();
                    try {
                        reader.setInput(stream, true, true);
                        int width = reader.getWidth(0), height = reader.getHeight(0);
                        if (width > 0 && height > 0 && (long)width * height <= 40_000_000
                                && reader.read(0) != null) return png ? "image/png" : "image/jpeg";
                    } finally { reader.dispose(); }
                }
            } catch (Exception ignored) {}
        }
        throw new IllegalArgumentException("图片须为 JPEG 或 PNG，证照也可使用 PDF");
    }

    public boolean belongs(long tenant, long product, String kind, String url) {
        if (url == null || !url.matches(URL + "[0-9a-f]{32}")) return false;
        return materials.material(url.substring(URL.length()),tenant,product,kind) != null;
    }

    public record Content(String mimeType, byte[] bytes) {}
    public Content published(long tenant, String id) {
        if (id == null || !id.matches("[0-9a-f]{32}")) return null;
        return content(materials.published(id, tenant));
    }
    public Content staff(long tenant, long product, String kind, String id) {
        if (id == null || !id.matches("[0-9a-f]{32}") || !Set.of("IMAGE","REGISTRATION").contains(kind)) return null;
        return content(materials.material(id,tenant,product,kind));
    }
    private Content content(Map<String,Object> row) {
        if (row == null) return null;
        byte[] bytes = files.getRestrictedProductFile(((Number)row.get("storage_config_id")).longValue(),(String)row.get("storage_path"));
        return bytes == null ? null : new Content((String)row.get("mime_type"),bytes);
    }

    public void record(long tenant, long product, long actor, String action, Map<String,Object> before, Map<String,Object> after) {
        try {
            materials.insertHistory(CatalogImportRepository.args("tenant",tenant,"product",product,"actor",actor,"action",action,
                    "previous",((Number)before.get("version")).longValue(),"next",((Number)after.get("version")).longValue(),
                    "before",json.writeValueAsString(before),"after",json.writeValueAsString(after)));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("商品历史记录无法保存",e);
        }
    }
    public record HistoryEntry(long id, long productId, long actorId, String action,
                               long previousVersion, long newVersion,
                               com.fasterxml.jackson.databind.JsonNode before,
                               com.fasterxml.jackson.databind.JsonNode after,
                               String createdAt) {}

    public List<HistoryEntry> history(long tenant, long product) {
        if (catalog.product(tenant,product)==null) throw new IllegalArgumentException("商品不存在或无权访问");
        return historyEntries(product, materials.history(tenant,product));
    }

    public record HistoryPage(List<HistoryEntry> list, long total, String anchor) {}

    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public HistoryPage historyPage(long tenant, long product, int pageNo, int pageSize, String anchor) {
        if (pageNo < 1 || pageSize < 1 || pageSize > 50) throw new IllegalArgumentException("分页参数无效");
        if (catalog.product(tenant,product)==null) throw new IllegalArgumentException("商品不存在或无权访问");
        long limitId;
        if (anchor == null) limitId = materials.historyAnchor(tenant,product);
        else {
            if (!anchor.matches("0|[1-9][0-9]{0,18}")) throw new IllegalArgumentException("历史记录起点无效");
            try { limitId = Long.parseLong(anchor); } catch (NumberFormatException e) { throw new IllegalArgumentException("历史记录起点无效"); }
        }
        return new HistoryPage(historyEntries(product, materials.historyPage(tenant,product,pageSize, ((long) pageNo - 1) * pageSize,limitId)), materials.historyCount(tenant,product,limitId), Long.toString(limitId));
    }

    private List<HistoryEntry> historyEntries(long product, List<Map<String,Object>> rows) {
        return rows.stream().map(row -> {
            try {
                return new HistoryEntry(((Number)row.get("id")).longValue(),product,
                        ((Number)row.get("actor_id")).longValue(),(String)row.get("action"),
                        ((Number)row.get("previous_version")).longValue(),((Number)row.get("new_version")).longValue(),
                        json.readTree(row.get("before_json").toString()),json.readTree(row.get("after_json").toString()),
                        String.valueOf(row.get("created_at")).replace(' ','T'));
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                throw new IllegalStateException("商品历史记录无法读取", e);
            }
        }).toList();
    }
}
