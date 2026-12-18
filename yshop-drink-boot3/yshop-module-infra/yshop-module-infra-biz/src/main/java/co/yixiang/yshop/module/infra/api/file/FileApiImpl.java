package co.yixiang.yshop.module.infra.api.file;

import co.yixiang.yshop.module.infra.service.file.FileService;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import jakarta.annotation.Resource;
import co.yixiang.yshop.module.infra.service.file.FileConfigService;
import co.yixiang.yshop.module.infra.framework.file.core.client.db.DBFileClient;

/**
 * 文件 API 实现类
 *
 * @author yshop
 */
@Service
@Validated
public class FileApiImpl implements FileApi {

    @Resource
    private FileService fileService;

    @Override
    public String createFile(String name, String path, byte[] content) {
        return fileService.createFile(name, path, content);
    }


    @Resource
    private FileConfigService fileConfigs;

    private static final String PRODUCT_PREFIX = "_cocoflash_product_private/";

    @Override
    public Long createRestrictedProductFile(String path, byte[] content, String mimeType) {
        if (path == null || !path.matches(PRODUCT_PREFIX + "[0-9a-f]{32}")) {
            throw new IllegalArgumentException("Invalid restricted product path");
        }
        var client = fileConfigs.getMasterFileClient();
        if (!(client instanceof DBFileClient)) throw new IllegalStateException("Product materials require database file storage");
        try {
            client.upload(content, path, mimeType);
            return client.getId();
        } catch (Exception e) {
            throw new IllegalStateException("Product material storage failed", e);
        }
    }

    @Override
    public byte[] getRestrictedProductFile(Long configId, String path) {
        if (path == null || !path.matches(PRODUCT_PREFIX + "[0-9a-f]{32}")) return null;
        var client = fileConfigs.getFileClient(configId);
        if (!(client instanceof DBFileClient)) return null;
        try {
            return client.getContent(path);
        } catch (Exception e) {
            throw new IllegalStateException("Product material read failed", e);
        }
    }
}
