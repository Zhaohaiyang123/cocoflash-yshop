package co.yixiang.yshop.module.member.service.cocoflash;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.*;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="BUYER_TEST_URL", matches=".+")
class BuyerQualificationMySqlTest {
    @Configuration
    @EnableTransactionManagement(proxyTargetClass = true)
    static class Config {
        @Bean DataSource dataSource() {
            var source = new DriverManagerDataSource(System.getenv("BUYER_TEST_URL"), System.getenv("BUYER_TEST_USER"), System.getenv("BUYER_TEST_PASSWORD"));
            source.setDriverClassName("com.mysql.cj.jdbc.Driver");
            return source;
        }
        @Bean JdbcTemplate jdbc(DataSource source) { return new JdbcTemplate(source); }
        @Bean DataSourceTransactionManager transactionManager(DataSource source) { return new DataSourceTransactionManager(source); }
        @Bean BuyerQualificationService buyer(JdbcTemplate jdbc) { return new BuyerQualificationService(jdbc); }
    }
    private static AnnotationConfigApplicationContext context;
    private JdbcTemplate db;
    private BuyerQualificationService service;
    private static final byte[] PNG = createPng();
    private static byte[] createPng() {
        try {
            var output = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(2, 2, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", output);
            return output.toByteArray();
        } catch (java.io.IOException e) { throw new IllegalStateException(e); }
    }
    private static byte[] newPng() {
        try {
            var image = new java.awt.image.BufferedImage(2, 2, java.awt.image.BufferedImage.TYPE_INT_RGB);
            image.setRGB(0, 0, 0xff123456);
            var output = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(image, "png", output);
            return output.toByteArray();
        } catch (java.io.IOException e) { throw new IllegalStateException(e); }
    }
    @BeforeAll static void setup() throws SQLException {
        String url = System.getenv("BUYER_TEST_URL");
        var match = java.util.regex.Pattern.compile("^jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/(buyer_[a-z0-9_]+)(?:\\?.*)?$").matcher(url);
        if (!match.matches() || match.group(1).equals(System.getenv("BUYER_API_DATABASE")) ||
                match.group(1).equals(System.getenv("CATALOG_API_DATABASE")))
            throw new IllegalStateException("Buyer tests require a dedicated buyer_ loopback database");
        System.setProperty("cocoflash.catalog.enabled", "true");
        context = new AnnotationConfigApplicationContext(Config.class);
        var ds = context.getBean(DataSource.class);
        var jdbc = context.getBean(JdbcTemplate.class);
        jdbc.execute("CREATE TABLE IF NOT EXISTS yshop_user(id BIGINT PRIMARY KEY,tenant_id BIGINT,status INT,deleted BIT)");
        jdbc.execute("DROP TABLE IF EXISTS system_role_menu");
        jdbc.execute("DROP TABLE IF EXISTS system_menu");
        jdbc.execute("CREATE TABLE system_menu(id BIGINT AUTO_INCREMENT PRIMARY KEY,name VARCHAR(50),permission VARCHAR(100),type TINYINT,sort INT,parent_id BIGINT,path VARCHAR(200),icon VARCHAR(100),component VARCHAR(255),component_name VARCHAR(255),status TINYINT,visible BIT,keep_alive BIT,always_show BIT,deleted BIT)");
        jdbc.execute("CREATE TABLE system_role_menu(id BIGINT AUTO_INCREMENT PRIMARY KEY,role_id BIGINT,menu_id BIGINT,tenant_id BIGINT,deleted BIT DEFAULT 0)");
        jdbc.update("INSERT INTO system_menu(id,name,permission,type,sort,parent_id,status,visible,keep_alive,always_show,deleted) VALUES(1,'directory','',1,0,0,0,1,1,1,0),(2,'users','',2,0,1,0,1,1,1,0),(3,'query','member:user:query',3,0,2,0,1,1,1,0),(4,'qualification query','member:qualification:query',3,30,2,0,1,1,1,0),(5,'qualification review','member:qualification:review',3,31,2,0,1,1,1,0),(6,'product','product:spu:query',3,0,2,0,1,1,1,0)");
        jdbc.update("INSERT INTO system_role_menu(role_id,menu_id,tenant_id) VALUES(10,4,7),(11,6,7)");
        for (String table : new String[]{"cocoflash_buyer_proof_ticket", "cocoflash_buyer_review", "cocoflash_buyer_application",
                "cocoflash_buyer_proof", "cocoflash_buyer_subject", "cocoflash_buyer_tenant_lock"})
            jdbc.execute("DROP TABLE IF EXISTS " + table);
        try (var c = ds.getConnection()) {
            ScriptUtils.executeSqlScript(c, new FileSystemResource(Path.of("..","..","sql","cocoflash","006_buyer_qualification.sql")));
            ScriptUtils.executeSqlScript(c, new FileSystemResource(Path.of("..","..","sql","cocoflash","006_buyer_qualification.sql")));
        }
    }
    @AfterAll static void cleanup() { if (context != null) context.close(); System.clearProperty("cocoflash.catalog.enabled"); }
    @BeforeEach void reset() {
        db = context.getBean(JdbcTemplate.class);
        service = context.getBean(BuyerQualificationService.class);
        for (String table : new String[]{"cocoflash_buyer_proof_ticket", "cocoflash_buyer_review", "cocoflash_buyer_application",
                "cocoflash_buyer_proof", "cocoflash_buyer_subject", "cocoflash_buyer_tenant_lock", "yshop_user"})
            db.update("DELETE FROM " + table);
        db.update("INSERT INTO yshop_user(id,tenant_id,status,deleted) VALUES(1,7,0,0),(2,7,0,0),(3,7,0,0),(4,8,0,0)");
    }
    private BuyerQualificationService.ApplicationRequest request(long member, long version, String name, String code, String role) {
        String proof = service.saveProof(7, member, PNG);
        return new BuyerQualificationService.ApplicationRequest(version, role, name, code, "Person", "19900000000",
                "Contact lenses", LocalDate.now().plusDays(30), proof);
    }
    private BuyerQualificationService.ReviewRequest review(String id, long version, String decision, String subject) {
        return new BuyerQualificationService.ReviewRequest(id, version, decision, "review", subject, true, true);
    }

    @Test void existingMenuUpgradeIsIdempotentAndKeepsRoleBoundaries() {
        long page = db.queryForObject("SELECT id FROM system_menu WHERE component='member/cocoflash/qualification/index' AND deleted=0", Long.class);
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM system_menu WHERE component='member/cocoflash/qualification/index' AND type=2 AND parent_id=1 AND deleted=0", Integer.class));
        assertEquals(2, db.queryForObject("SELECT COUNT(*) FROM system_menu WHERE permission IN ('member:qualification:query','member:qualification:review') AND parent_id=? AND deleted=0", Integer.class, page));
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM system_role_menu WHERE role_id=10 AND menu_id=? AND tenant_id=7 AND deleted=0", Integer.class, page));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM system_role_menu WHERE role_id=11 AND menu_id=? AND deleted=0", Integer.class, page));
    }

    @Test void applicationReturnApprovalExpiryAndHistory() {
        var app=service.submit(7,1,request(1,0,"Store One","ABC-123","STORE"));
        String id=(String)app.get("id");
        assertEquals("RETAIL",service.effectiveBuyer(7,1).role());
        assertEquals("PENDING",service.effectiveBuyer(7,1).state());
        assertThrows(IllegalArgumentException.class,()->service.review(7,50,review(id,0,"APPROVE",null)));
        service.review(7,50,review(id,1,"RETURN",null));
        assertEquals("NEEDS",service.mine(7,1).get("state"));
        service.submit(7,1,request(1,2,"Store One","abc123","STORE"));
        service.review(7,50,review(id,3,"APPROVE",null));
        assertEquals("STORE",service.effectiveBuyer(7,1).role());
        var history=(java.util.List<?>) service.detail(7,id).get("history");
        assertEquals(4,history.size());
        assertTrue(history.get(0).toString().contains("proofId"));
        db.update("UPDATE cocoflash_buyer_subject SET valid_until=? WHERE tenant_id=7 AND member_id=1",LocalDate.now().minusDays(1));
        assertEquals("RETAIL",service.effectiveBuyer(7,1).role());
        assertEquals("EXPIRED",service.effectiveBuyer(7,1).state());
        String renewedProof=service.saveProof(7,1,newPng());
        service.submit(7,1,new BuyerQualificationService.ApplicationRequest(4,"STORE","Store One","ABC123","Person","19900000000","Contact lenses",LocalDate.now().plusDays(30),renewedProof));
        assertEquals("RETAIL",service.effectiveBuyer(7,1).role());
        service.review(7,50,review(id,5,"APPROVE",null));
        assertEquals("STORE",service.effectiveBuyer(7,1).role());
        service.suspend(7,50,id,6,"License suspended");
        assertEquals("RETAIL",service.effectiveBuyer(7,1).role());
    }

    @Test void archiveMatchAndConflictRemainPending() {
        String subject=service.archive(7,50,new BuyerQualificationService.ArchiveRequest("Existing Store","CODE-002","STORE",LocalDate.now().plusDays(20),"Contact lenses"));
        assertThrows(IllegalArgumentException.class,()->service.archive(7,50,new BuyerQualificationService.ArchiveRequest("Existing  Store","ANOTHER","STORE",LocalDate.now().plusDays(20),"Contact lenses")));
        var bad=service.submit(7,2,request(2,0,"Other Store","code002","STORE"));
        String id=(String)bad.get("id");
        assertThrows(IllegalArgumentException.class,()->service.review(7,50,review(id,1,"APPROVE",subject)));
        assertEquals("PENDING",service.mine(7,2).get("state"));
        service.review(7,50,review(id,1,"RETURN",null));
        service.submit(7,2,request(2,2,"Existing Store","code002","STORE"));
        service.review(7,50,review(id,3,"APPROVE",subject));
        assertEquals(subject,service.effectiveBuyer(7,2).subjectId());
        var duplicate=service.submit(7,3,request(3,0,"A different name","ＣＯＤＥ－００２","WHOLESALE"));
        assertThrows(IllegalArgumentException.class,()->service.review(7,50,review((String)duplicate.get("id"),1,"APPROVE",null)));
        assertEquals("PENDING",service.mine(7,3).get("state"));
    }

    @Test void incompleteApplicationCanBeReturnedButCannotBeApproved() {
        var partial = new BuyerQualificationService.ApplicationRequest(0, "STORE", "Incomplete Store", "MISSING-42",
                "Contact", "13900000000", "", null, null);
        var app = service.submit(7, 1, partial);
        String id = (String) app.get("id");
        assertEquals("PENDING", app.get("state"));
        assertThrows(IllegalArgumentException.class, () -> service.review(7, 50, review(id, 1, "APPROVE", null)));
        assertEquals("PENDING", service.mine(7, 1).get("state"));
        service.review(7, 50, review(id, 1, "RETURN", null));
        service.submit(7, 1, request(1, 2, "Incomplete Store", "MISSING42", "STORE"));
        service.review(7, 50, review(id, 3, "APPROVE", null));
        assertEquals("STORE", service.effectiveBuyer(7, 1).role());
    }

    @Test void historicalEvidenceIsReusedOnlyAfterMatchingAndBinding() {
        String archive = service.archive(7, 50, new BuyerQualificationService.ArchiveRequest(
                "Historical Store", "ARCHIVE-44", "STORE", LocalDate.now().plusDays(30), "Contact lenses"));
        String proof = service.saveArchiveProof(7, 50, archive, PNG);
        assertThrows(IllegalArgumentException.class, () -> service.ticket(7, "MEMBER", 2, proof));
        var incomplete = new BuyerQualificationService.ApplicationRequest(0, "STORE", "Historical Store",
                "archive44", "Contact", "13900000000", "", null, null);
        var application = service.submit(7, 2, incomplete);
        String appId = (String) application.get("id");
        assertEquals("RETAIL", service.effectiveBuyer(7, 2).role());
        service.review(7, 50, review(appId, 1, "APPROVE", archive));
        assertEquals("STORE", service.effectiveBuyer(7, 2).role());
        assertEquals(proof, service.mine(7, 2).get("proofId"));
        String ticket = service.ticket(7, "MEMBER", 2, proof);
        assertArrayEquals(PNG, service.proof(7, "MEMBER", 2, ticket).bytes());
        assertThrows(IllegalArgumentException.class, () -> service.saveArchiveProof(7, 50, archive, PNG));
    }

    @Test void archivedAndBoundEvidenceCannotExtendOrChangeScope() {
        LocalDate oldEnd = LocalDate.now().plusDays(20), later = oldEnd.plusDays(50);
        String subject=service.archive(7,50,new BuyerQualificationService.ArchiveRequest("Renew Store","REN-91","STORE",oldEnd,"Contact lenses"));
        String oldProof=service.saveArchiveProof(7,50,subject,PNG);
        var app=service.submit(7,1,new BuyerQualificationService.ApplicationRequest(0,"STORE","Renew Store","REN91","Person","13900000000","Contact lenses",later,null));
        String id=(String)app.get("id");
        assertTrue(assertThrows(IllegalArgumentException.class,()->service.review(7,50,review(id,1,"APPROVE",subject))).getMessage().contains("有效期"));
        service.review(7,50,review(id,1,"RETURN",null));
        service.submit(7,1,new BuyerQualificationService.ApplicationRequest(2,"STORE","Renew Store","REN91","Person","13900000000","Expanded scope",oldEnd,null));
        assertTrue(assertThrows(IllegalArgumentException.class,()->service.review(7,50,review(id,3,"APPROVE",subject))).getMessage().contains("经营范围"));
        service.review(7,50,review(id,3,"RETURN",null));
        service.submit(7,1,new BuyerQualificationService.ApplicationRequest(4,"STORE","Renew Store","REN91","Person","13900000000","Contact lenses",oldEnd,null));
        service.review(7,50,review(id,5,"APPROVE",subject));
        assertEquals(subject,service.effectiveBuyer(7,1).subjectId());
        assertEquals(oldEnd.toString(),service.effectiveBuyer(7,1).validUntil());
        String duplicate=service.saveProof(7,1,PNG);
        service.submit(7,1,new BuyerQualificationService.ApplicationRequest(6,"STORE","Renew Store","REN91","Person","13900000000","Contact lenses",later,duplicate));
        assertTrue(assertThrows(IllegalArgumentException.class,()->service.review(7,50,review(id,7,"APPROVE",null))).getMessage().contains("有效期"));
        service.review(7,50,review(id,7,"RETURN",null));
        String fresh=service.saveProof(7,1,newPng());
        service.submit(7,1,new BuyerQualificationService.ApplicationRequest(8,"STORE","Renew Store","REN91","Person","13900000000","Expanded scope",later,fresh));
        assertEquals("RETAIL",service.effectiveBuyer(7,1).role());
        service.review(7,50,review(id,9,"APPROVE",null));
        assertEquals(subject,service.effectiveBuyer(7,1).subjectId());
        assertEquals(later.toString(),service.effectiveBuyer(7,1).validUntil());
        assertEquals(oldProof,db.queryForObject("SELECT id FROM cocoflash_buyer_proof WHERE id=?",String.class,oldProof));
        assertEquals(10,((java.util.List<?>)service.detail(7,id).get("history")).size());
        String earlier=service.saveProof(7,1,PNG);
        service.submit(7,1,new BuyerQualificationService.ApplicationRequest(10,"STORE","Renew Store","REN91","Person","13900000000","Contact lenses",later,earlier));
        assertTrue(assertThrows(IllegalArgumentException.class,()->service.review(7,50,review(id,11,"APPROVE",null))).getMessage().contains("有效期"));
    }

    @Test void proofTicketIsOwnerBoundAndExpires() {
        String proof=service.saveProof(7,1,PNG);
        assertThrows(IllegalArgumentException.class,()->service.ticket(7,"MEMBER",2,proof));
        String ticket=service.ticket(7,"MEMBER",1,proof);
        assertArrayEquals(PNG,service.proof(7,"MEMBER",1,ticket).bytes());
        assertNull(service.proof(7,"MEMBER",2,ticket));
        assertNull(service.proof(8,"MEMBER",1,ticket));
        db.update("UPDATE cocoflash_buyer_proof_ticket SET expires_at=DATE_SUB(NOW(),INTERVAL 1 SECOND)");
        assertNull(service.proof(7,"MEMBER",1,ticket));
        assertThrows(IllegalArgumentException.class,()->service.saveProof(7,1,new byte[]{1,2,3}));
    }

    @Test void simultaneousApprovalsReserveOneBusinessIdentity() throws Exception {
        var one=service.submit(7,1,request(1,0,"Store A","SAME-77","STORE"));
        var two=service.submit(7,2,request(2,0,"Store B","same77","WHOLESALE"));
        var start=new CountDownLatch(1);
        ExecutorService workers=Executors.newFixedThreadPool(2);
        try {
            Callable<Boolean> a=()->{start.await();try {service.review(7,50,review((String)one.get("id"),1,"APPROVE",null));return true;}catch(IllegalArgumentException e){return false;}};
            Callable<Boolean> b=()->{start.await();try {service.review(7,51,review((String)two.get("id"),1,"APPROVE",null));return true;}catch(IllegalArgumentException e){return false;}};
            var x=workers.submit(a);var y=workers.submit(b);start.countDown();
            assertNotEquals(x.get(10,TimeUnit.SECONDS),y.get(10,TimeUnit.SECONDS));
            assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM cocoflash_buyer_subject WHERE tenant_id=7",Integer.class));
        } finally {workers.shutdownNow();}
    }
}
