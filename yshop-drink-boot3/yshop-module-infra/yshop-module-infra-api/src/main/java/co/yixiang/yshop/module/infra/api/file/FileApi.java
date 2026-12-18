package co.yixiang.yshop.module.infra.api.file;

/**
 * 文件 API 接口
 *
 * @author yshop
 */
public interface FileApi {

    /**
     * 保存文件，并返回文件的访问路径
     *
     * @param content 文件内容
     * @return 文件路径
     */
    default String createFile(byte[] content) {
        return createFile(null, null, content);
    }

    /**
     * 保存文件，并返回文件的访问路径
     *
     * @param path 文件路径
     * @param content 文件内容
     * @return 文件路径
     */
    default String createFile(String path, byte[] content) {
        return createFile(null, path, content);
    }

    /**
     * 保存文件，并返回文件的访问路径
     *
     * @param name 文件名称
     * @param path 文件路径
     * @param content 文件内容
     * @return 文件路径
     */
    String createFile(String name, String path, byte[] content);


    /** Store restricted product content using a database-backed client. */
    default Long createRestrictedProductFile(String path, byte[] content, String mimeType) {
        throw new UnsupportedOperationException("Restricted product storage is unavailable");
    }

    /** Read restricted content through a product-authorized service. */
    default byte[] getRestrictedProductFile(Long configId, String path) {
        throw new UnsupportedOperationException("Restricted product storage is unavailable");
    }
}
