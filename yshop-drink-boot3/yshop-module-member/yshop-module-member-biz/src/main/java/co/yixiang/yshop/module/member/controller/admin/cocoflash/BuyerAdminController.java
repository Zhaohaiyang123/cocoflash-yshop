package co.yixiang.yshop.module.member.controller.admin.cocoflash;

import co.yixiang.yshop.framework.common.pojo.CommonResult;
import co.yixiang.yshop.module.member.service.cocoflash.BuyerPrincipal;
import co.yixiang.yshop.module.member.service.cocoflash.BuyerQualificationService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import static co.yixiang.yshop.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/member/cocoflash/qualification")
@ConditionalOnProperty(name = "cocoflash.catalog.enabled", havingValue = "true")
public class BuyerAdminController {
    private final BuyerQualificationService service;
    private final BuyerPrincipal principal;
    public BuyerAdminController(BuyerQualificationService service, BuyerPrincipal principal) {
        this.service = service; this.principal = principal;
    }

    @co.yixiang.yshop.framework.apilog.core.annotation.ApiAccessLog(enable = false)
    @GetMapping("/page") @PreAuthorize("@ss.hasPermission('member:qualification:query')")
    public CommonResult<Map<String, Object>> page(@RequestParam(defaultValue = "1") int pageNo,
                                                   @RequestParam(defaultValue = "20") int pageSize) {
        principal.staff();
        try { return success(service.page(principal.tenant(), pageNo, pageSize)); }
        catch (IllegalArgumentException ex) { return CommonResult.error(400, ex.getMessage()); }
    }

    @co.yixiang.yshop.framework.apilog.core.annotation.ApiAccessLog(enable = false)
    @GetMapping("/detail") @PreAuthorize("@ss.hasPermission('member:qualification:query')")
    public CommonResult<Map<String, Object>> detail(@RequestParam String id) {
        principal.staff();
        try { return success(service.detail(principal.tenant(), id)); }
        catch (IllegalArgumentException ex) { return CommonResult.error(400, ex.getMessage()); }
    }

    @co.yixiang.yshop.framework.apilog.core.annotation.ApiAccessLog(enable = false)
    @GetMapping("/archives") @PreAuthorize("@ss.hasPermission('member:qualification:query')")
    public CommonResult<List<Map<String, Object>>> archives() {
        principal.staff();
        return success(service.archives(principal.tenant()));
    }

    @co.yixiang.yshop.framework.apilog.core.annotation.ApiAccessLog(enable = false)
    @PostMapping("/archive") @PreAuthorize("@ss.hasPermission('member:qualification:review')")
    public CommonResult<String> archive(@RequestBody BuyerQualificationService.ArchiveRequest request) {
        try { return success(service.archive(principal.tenant(), principal.staff(), request)); }
        catch (IllegalArgumentException ex) { return CommonResult.error(400, ex.getMessage()); }
    }

    @co.yixiang.yshop.framework.apilog.core.annotation.ApiAccessLog(enable = false)
    @GetMapping("/archive/{id}/proofs") @PreAuthorize("@ss.hasPermission('member:qualification:query')")
    public CommonResult<List<Map<String, Object>>> archiveProofs(@PathVariable String id) {
        principal.staff();
        try { return success(service.archiveProofs(principal.tenant(), id)); }
        catch (IllegalArgumentException ex) { return CommonResult.error(400, ex.getMessage()); }
    }

    @co.yixiang.yshop.framework.apilog.core.annotation.ApiAccessLog(enable = false)
    @PostMapping("/archive/{id}/proof") @PreAuthorize("@ss.hasPermission('member:qualification:review')")
    public CommonResult<Map<String, String>> archiveProof(@PathVariable String id,
            @RequestParam org.springframework.web.multipart.MultipartFile file) throws java.io.IOException {
        if (file == null || file.getSize() > 5L * 1024 * 1024) return CommonResult.error(400, "文件为空或超过 5 MB");
        try { return success(Map.of("id", service.saveArchiveProof(principal.tenant(), principal.staff(), id, file.getBytes()))); }
        catch (IllegalArgumentException ex) { return CommonResult.error(400, ex.getMessage()); }
    }

    @co.yixiang.yshop.framework.apilog.core.annotation.ApiAccessLog(enable = false)
    @PutMapping("/review") @PreAuthorize("@ss.hasPermission('member:qualification:review')")
    public CommonResult<Map<String, Object>> review(@RequestBody BuyerQualificationService.ReviewRequest request) {
        try { return success(service.review(principal.tenant(), principal.staff(), request)); }
        catch (IllegalArgumentException ex) { return CommonResult.error(400, ex.getMessage()); }
    }

    public record SuspendRequest(String id, long version, String reason) {}
    @co.yixiang.yshop.framework.apilog.core.annotation.ApiAccessLog(enable = false)
    @PutMapping("/suspend") @PreAuthorize("@ss.hasPermission('member:qualification:review')")
    public CommonResult<Boolean> suspend(@RequestBody SuspendRequest request) {
        try { service.suspend(principal.tenant(), principal.staff(), request.id(), request.version(), request.reason()); return success(true); }
        catch (IllegalArgumentException ex) { return CommonResult.error(400, ex.getMessage()); }
    }

    @co.yixiang.yshop.framework.apilog.core.annotation.ApiAccessLog(enable = false)
    @PostMapping("/proof/{id}/ticket") @PreAuthorize("@ss.hasPermission('member:qualification:query')")
    public CommonResult<Map<String, String>> ticket(@PathVariable String id) {
        try { return success(Map.of("ticket", service.ticket(principal.tenant(), "STAFF", principal.staff(), id))); }
        catch (IllegalArgumentException ex) { return CommonResult.error(400, ex.getMessage()); }
    }

    @co.yixiang.yshop.framework.apilog.core.annotation.ApiAccessLog(enable = false)
    @GetMapping("/proof/view") @PreAuthorize("@ss.hasPermission('member:qualification:query')")
    public ResponseEntity<byte[]> proof(@RequestParam String ticket) {
        var content = service.proof(principal.tenant(), "STAFF", principal.staff(), ticket);
        if (content == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(content.contentType()))
                .header("Cache-Control", "no-store").header("X-Content-Type-Options", "nosniff")
                .header("Content-Disposition", "attachment").body(content.bytes());
    }
}
