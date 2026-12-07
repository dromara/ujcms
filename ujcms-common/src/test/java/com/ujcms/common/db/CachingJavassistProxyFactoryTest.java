package com.ujcms.common.db;

import org.apache.ibatis.executor.loader.ResultLoaderMap;
import org.apache.ibatis.executor.loader.WriteReplaceInterface;
import org.apache.ibatis.reflection.factory.DefaultObjectFactory;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * 延迟加载代理：代理类按实体类只生成一次，属性照常复制，序列化后得到原始类型
 */
class CachingJavassistProxyFactoryTest {
    public static class Bean implements Serializable {
        private static final long serialVersionUID = 1L;
        public static final int CONSTANT = 1;
        private String name;
        private int count;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public int getCount() {
            return count;
        }

        public void setCount(int count) {
            this.count = count;
        }
    }

    private final CachingJavassistProxyFactory factory = new CachingJavassistProxyFactory();
    private final Configuration configuration = new Configuration();

    private Bean proxy(String name, int count) {
        Bean target = new Bean();
        target.setName(name);
        target.setCount(count);
        return (Bean) factory.createProxy(target, new ResultLoaderMap(), configuration, new DefaultObjectFactory(),
                List.of(), List.of());
    }

    @Test
    void proxyClassIsCreatedOncePerType() {
        Bean a = proxy("a", 1);
        Bean b = proxy("b", 2);
        assertNotSame(Bean.class, a.getClass());
        assertSame(a.getClass(), b.getClass());
        assertSame(a.getClass(), factory.proxyClass(Bean.class));
        assertInstanceOf(WriteReplaceInterface.class, a);
    }

    @Test
    void propertiesAreCopiedAndAccessorsWork() {
        Bean bean = proxy("title", 3);
        assertEquals("title", bean.getName());
        assertEquals(3, bean.getCount());
        bean.setCount(4);
        assertEquals(4, bean.getCount());
    }

    @Test
    void serializesToOriginalType() throws Exception {
        Bean bean = proxy("serial", 5);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(bean);
        }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            Object read = in.readObject();
            assertSame(Bean.class, read.getClass());
            assertEquals("serial", ((Bean) read).getName());
            assertEquals(5, ((Bean) read).getCount());
        }
    }
}
