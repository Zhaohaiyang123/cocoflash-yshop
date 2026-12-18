package co.yixiang.yshop.module.product.service.cocoflash;

import co.yixiang.yshop.module.infra.api.file.FileApi;
import co.yixiang.yshop.module.product.dal.mysql.cocoflash.CatalogMapper;
import co.yixiang.yshop.module.product.dal.mysql.cocoflash.ProductMaterialMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Map;
import javax.imageio.ImageIO;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ProductMaterialServiceTest {
    private static byte[] png() throws Exception {
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2,2,BufferedImage.TYPE_INT_RGB),"png",out);
        return out.toByteArray();
    }

    private static byte[] pdf() throws Exception {
        try (var document = new org.apache.pdfbox.pdmodel.PDDocument()) {
            document.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            var out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    @Test void verifiesActualContentsAndSize() throws Exception {
        assertEquals("image/png",ProductMaterialService.validate("IMAGE",png()));
        assertEquals("application/pdf",ProductMaterialService.validate("REGISTRATION",pdf()));
        assertThrows(IllegalArgumentException.class,()->ProductMaterialService.validate("REGISTRATION","%PDF-1.7 fake text".getBytes()));
        assertThrows(IllegalArgumentException.class,()->ProductMaterialService.validate("IMAGE",pdf()));
        assertThrows(IllegalArgumentException.class,()->ProductMaterialService.validate("IMAGE","<svg/>".getBytes()));
        assertThrows(IllegalArgumentException.class,()->ProductMaterialService.validate("IMAGE",new byte[5*1024*1024+1]));
        assertThrows(IllegalArgumentException.class,()->ProductMaterialService.validate("IMAGE",new byte[0]));
    }

    @Test void scopesMaterialsToTheirProductAndKnownKind() throws Exception {
        var db=mock(ProductMaterialMapper.class);
        var catalog=mock(CatalogMapper.class);
        var files=mock(FileApi.class);
        var service=new ProductMaterialService(db,catalog,files,new ObjectMapper());
        when(catalog.lockProduct(7,11)).thenReturn(Map.of("version",4L));
        when(files.createRestrictedProductFile(anyString(),any(),anyString())).thenReturn(2L);
        var upload=service.upload(7,11,4,99,"IMAGE",png());
        assertEquals("IMAGE",upload.get("kind"));
        assertEquals("image/png",upload.get("mediaType"));
        assertTrue(upload.get("url").endsWith("/" + upload.get("id")));
        String url=upload.get("url");
        String id=url.substring(url.lastIndexOf('/')+1);
        verify(db).insertMaterial(argThat(m->m.get("actor").equals(99L) && m.get("product").equals(11L)));
        when(db.material(id,7,11,"IMAGE")).thenReturn(Map.of("product_id",11));
        when(db.material(id,7,12,"IMAGE")).thenReturn(null);
        when(db.material(id,7,11,"REGISTRATION")).thenReturn(null);
        when(db.published(id,7)).thenReturn(null);
        assertTrue(service.belongs(7,11,"IMAGE",url));
        assertFalse(service.belongs(7,12,"IMAGE",url));
        assertFalse(service.belongs(7,11,"REGISTRATION",url));
        assertFalse(service.belongs(7,11,"IMAGE","https://example.test/"+id));
        assertNull(service.published(7,id));
        assertThrows(IllegalArgumentException.class,()->service.upload(7,11,3,99,"IMAGE",png()));
        assertThrows(IllegalArgumentException.class,()->service.upload(7,11,4,99,"PRIVATE",png()));
    }

    @Test void trustedSnapshotIncludesActorAndBothVersions() {
        var db=mock(ProductMaterialMapper.class);
        var catalog=mock(CatalogMapper.class);
        var service=new ProductMaterialService(db,catalog,mock(FileApi.class),new ObjectMapper());
        service.record(7,11,99,"PRESENTATION",Map.of("version",4,"price",100),Map.of("version",5,"price",200));
        verify(db).insertHistory(argThat(m->m.get("actor").equals(99L) && m.get("previous").equals(4L)
                && m.get("next").equals(5L) && ((String)m.get("before")).contains("100") && ((String)m.get("after")).contains("200")));
    }

    @Test void historyHasTypedFieldsAndNestedValues() {
        var db=mock(ProductMaterialMapper.class);
        var catalog=mock(CatalogMapper.class);
        when(catalog.product(7,11)).thenReturn(Map.of("product_id",11));
        when(db.history(7,11)).thenReturn(java.util.List.of(Map.of("id",8L,"actor_id",99L,
                "action","PRESENTATION","previous_version",4L,"new_version",5L,
                "before_json","{\"price\":100}","after_json","{\"price\":200}",
                "created_at",java.sql.Timestamp.valueOf("2026-12-10 20:00:00"))));
        var service=new ProductMaterialService(db,catalog,mock(FileApi.class),new ObjectMapper());
        var entry=service.history(7,11).get(0);
        assertEquals(11,entry.productId());
        assertEquals(99,entry.actorId());
        assertEquals(100,entry.before().get("price").intValue());
        assertEquals(200,entry.after().get("price").intValue());
        assertTrue(entry.createdAt().startsWith("2026-12-10T20:00:00"));
    }
}
