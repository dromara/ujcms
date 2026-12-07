package com.ujcms.common.file;

import org.jspecify.annotations.Nullable;

/**
 * {@link RemoteFileHandlerFactory} 的登记处。
 * <p>
 * 存储点配置是普通的域对象，拿不到 Spring 容器，所以用静态登记：商业版标准版的配置类在静态初始化块里登记实现
 * （与版本级别的登记方式相同），没有实现的版本 {@link #get()} 返回 {@code null}，由调用方决定如何报错。
 *
 * @author PONY
 */
public final class RemoteFileHandlers {
    @Nullable
    private static volatile RemoteFileHandlerFactory factory;

    public static void register(RemoteFileHandlerFactory factory) {
        RemoteFileHandlers.factory = factory;
    }

    /**
     * @return 已登记的工厂；当前版本不含远程存储时为 {@code null}
     */
    @Nullable
    public static RemoteFileHandlerFactory get() {
        return factory;
    }

    private RemoteFileHandlers() {
        throw new IllegalStateException("Utility class");
    }
}
