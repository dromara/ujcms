package com.ujcms.common.file;

/**
 * 远程存储（FTP 服务器、对象存储）的 {@link FileHandler} 工厂。
 * <p>
 * 远程存储是商业版标准版的功能：实现及其第三方依赖（commons-net、MinIO 客户端）在商业模块里，本模块与社区版不带。
 * 实现在启动时登记到 {@link RemoteFileHandlers}，存储点按类型从那里取用。
 *
 * @author PONY
 */
public interface RemoteFileHandlerFactory {
    /**
     * FTP 服务器
     *
     * @param properties    连接参数
     * @param storePrefix   保存路径前缀
     * @param displayPrefix 显示路径前缀
     */
    FileHandler ftp(FtpClientProperties properties, String storePrefix, String displayPrefix);

    /**
     * 对象存储（MinIO 及兼容 S3 协议的服务）
     *
     * @param storePrefix   保存路径前缀
     * @param displayPrefix 显示路径前缀
     */
    @SuppressWarnings("java:S107")
    FileHandler objectStorage(String endpoint, String region, String bucket, String accessKey, String secretKey,
                              String storePrefix, String displayPrefix);
}
