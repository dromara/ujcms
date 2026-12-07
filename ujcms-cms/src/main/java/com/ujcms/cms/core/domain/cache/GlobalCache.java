package com.ujcms.cms.core.domain.cache;

import com.ujcms.common.db.StatementCacheScope;
import org.apache.commons.lang3.SerializationUtils;
import org.apache.ibatis.cache.Cache;
import org.jspecify.annotations.Nullable;

import java.io.Serializable;

import static com.ujcms.common.db.MyBatis.deserialize;

/**
 * @author PONY
 */
public class GlobalCache implements Cache {
    private final String id;

    public GlobalCache(String id) {
        this.id = id;
    }

    @Override
    public String getId() {
        return this.id;
    }

    @Override
    public void putObject(Object key, Object value) {
        StatementCacheScope.forget(key);
        getSpringCache().putObject(key, SerializationUtils.serialize((Serializable) value));
    }

    @Override
    @Nullable
    public Object getObject(Object key) {
        // 同一条语句之内同一个键只反序列化一次，见 StatementCacheScope
        return StatementCacheScope.read(key, () -> {
            Object value = getSpringCache().getObject(key);
            return value == null ? null : deserialize((byte[]) value);
        });
    }

    @Override
    @Nullable
    public Object removeObject(Object key) {
        StatementCacheScope.forget(key);
        return getSpringCache().removeObject(key);
    }

    @Override
    public void clear() {
        StatementCacheScope.forgetAll();
        getSpringCache().clear();
    }

    @Override
    public int getSize() {
        return GlobalSpringCache.MAXIMUM_SIZE;
    }

    private GlobalSpringCache getSpringCache() {
        return GlobalSpringCache.me();
    }
}
