package com.ujcms.cms.core.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;

import com.ujcms.common.file.LocalFileHandler;
import com.ujcms.common.file.RemoteFileHandlers;
import com.ujcms.common.web.PathResolver;
import com.ujcms.common.web.exception.LogicException;

/**
 * 远程存储（FTP 服务器、对象存储）的实现在商业版标准版：ujcms-cms 的测试类路径上没有它，与社区版、基础版相同。
 * 此时本地存储照常可用，已存的远程类型报错而不是改存到本地。
 */
class ConfigStorageRemoteTest {
    private final PathResolver pathResolver = mock(PathResolver.class);

    @Test
    void noRemoteImplementationOnTheCoreClasspath() {
        assertNull(RemoteFileHandlers.get());
    }

    @Test
    void localStorageNeedsNoRemoteImplementation() {
        Config.Storage storage = new Config.Storage(Config.Storage.TYPE_LOCAL, "/uploads", "/uploads");
        assertInstanceOf(LocalFileHandler.class, storage.getFileHandler(pathResolver));
    }

    @Test
    void storedFtpTypeIsRefusedWithoutTheImplementation() {
        Config.Storage storage = new Config.Storage(Config.Storage.TYPE_FTP, "/uploads", "https://files.example.com");
        LogicException e = assertThrows(LogicException.class, () -> storage.getFileHandler(pathResolver));
        assertEquals("error.storageTypeLocked", e.getCode());
    }

    @Test
    void storedObjectStorageTypeIsRefusedWithoutTheImplementation() {
        Config.Storage storage = new Config.Storage(Config.Storage.TYPE_MINIO, "/uploads", "https://oss.example.com");
        LogicException e = assertThrows(LogicException.class, () -> storage.getFileHandler(pathResolver));
        assertEquals("error.storageTypeLocked", e.getCode());
    }
}
