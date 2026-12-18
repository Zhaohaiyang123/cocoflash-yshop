package co.yixiang.yshop.module.member.controller.app.cocoflash;

import co.yixiang.yshop.framework.common.pojo.CommonResult;
import co.yixiang.yshop.framework.security.core.annotations.PreAuthenticated;
import co.yixiang.yshop.module.member.api.cocoflash.BuyerQualificationApi;
import co.yixiang.yshop.module.member.service.cocoflash.BuyerPrincipal;
import co.yixiang.yshop.module.member.service.cocoflash.BuyerQualificationService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;
import static co.yixiang.yshop.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/member/cocoflash")
@ConditionalOnProperty(name = "cocoflash.catalog.enabled", havingValue = "true")
public class BuyerAppController {
    private final BuyerQualificationService service;
    private final BuyerPrincipal principal;
    public BuyerAppController(BuyerQualificationService service, BuyerPrincipal principal) {
        this.service = service; this.principal = principal;
    }

    @co.yixiang.yshop.framework.apilog.core.annotation.ApiAccessLog(enable = false)
    @GetMapping("/buyer") @PreAuthenticated
    public CommonResult<BuyerQualificationApi.Buyer> buyer() {
        return success(service.effectiveBuyer(principal.tenant(), principal.member()));
    }

    @co.yixiang.yshop.framework.apilog.core.annotation.ApiAccessLog(enable = false)
    @GetMapping("/application/mine") @PreAuthenticated
    public CommonResult<Map<String, Object>> mine() {
        return success(service.mine(principal.tenant(), principal.member()));
    }

    @co.yixiang.yshop.framework.apilog.core.annotation.ApiAccessLog(enable = false)
    @PostMapping("/application") @PreAuthenticated
    public CommonResult<Map<String, Object>> submit(@RequestBody BuyerQualificationService.ApplicationRequest request) {
        try { return success(service.submit(principal.tenant(), principal.member(), request)); }
        catch (IllegalArgumentException ex) { return CommonResult.error(400, ex.getMessage()); }
    }

    @co.yixiang.yshop.framework.apilog.core.annotation.ApiAccessLog(enable = false)
    @PostMapping("/proof") @PreAuthenticated
    public CommonResult<Map<String, String>> upload(@RequestParam MultipartFile file) throws IOException {
        if (file == null || file.getSize() > 5L * 1024 * 1024) return CommonResult.error(400, "文件为空或超过 5 MB");
        try { return success(Map.of("id", service.saveProof(principal.tenant(), principal.member(), file.getBytes()))); }
        catch (IllegalArgumentException ex) { return CommonResult.error(400, ex.getMessage()); }
    }

    @co.yixiang.yshop.framework.apilog.core.annotation.ApiAccessLog(enable = false)
    @PostMapping("/proof/{id}/ticket") @PreAuthenticated
    public CommonResult<Map<String, String>> ticket(@PathVariable String id) {
        try { return success(Map.of("ticket", service.ticket(principal.tenant(), "MEMBER", principal.member(), id))); }
        catch (IllegalArgumentException ex) { return CommonResult.error(400, ex.getMessage()); }
    }

    @co.yixiang.yshop.framework.apilog.core.annotation.ApiAccessLog(enable = false)
    @GetMapping("/proof/view") @PreAuthenticated
    public ResponseEntity<byte[]> proof(@RequestParam String ticket) {
        var content = service.proof(principal.tenant(), "MEMBER", principal.member(), ticket);
        if (content == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(content.contentType()))
                .header("Cache-Control", "no-store").header("X-Content-Type-Options", "nosniff")
                .header("Content-Disposition", "attachment").body(content.bytes());
    }
}
