/*
 *    Copyright 2009-2024 the original author or authors.
 *
 *    Licensed under the Apache License, Version 2.0 (the "License");
 *    you may not use this file except in compliance with the License.
 *    You may obtain a copy of the License at
 *
 *       https://www.apache.org/licenses/LICENSE-2.0
 *
 *    Unless required by applicable law or agreed to in writing, software
 *    distributed under the License is distributed on an "AS IS" BASIS,
 *    WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *    See the License for the specific language governing permissions and
 *    limitations under the License.
 */
/*
 * Modified for UJCMS by 南昌蓝智科技有限公司 (https://www.ujcms.com). Derived from MyBatis 3.5.19:
 * org.apache.ibatis.executor.loader.javassist.JavassistProxyFactory (createStaticProxy and
 * EnhancedResultObjectProxyImpl). Changes: the generated proxy class is created once per entity type and cached,
 * instead of building a javassist ProxyFactory (signature computation, method sorting, a global lock) for every
 * row; deserialization proxies are delegated to MyBatis's own JavassistProxyFactory. First modified 2026-11-21.
 */

package com.ujcms.common.db;

import org.apache.ibatis.executor.ExecutorException;
import org.apache.ibatis.executor.loader.AbstractSerialStateHolder;
import org.apache.ibatis.executor.loader.ProxyFactory;
import org.apache.ibatis.executor.loader.ResultLoaderMap;
import org.apache.ibatis.executor.loader.WriteReplaceInterface;
import org.apache.ibatis.executor.loader.javassist.JavassistProxyFactory;
import org.apache.ibatis.javassist.util.proxy.MethodHandler;
import org.apache.ibatis.javassist.util.proxy.Proxy;
import org.apache.ibatis.reflection.ExceptionUtil;
import org.apache.ibatis.reflection.factory.ObjectFactory;
import org.apache.ibatis.reflection.property.PropertyCopier;
import org.apache.ibatis.reflection.property.PropertyNamer;
import org.apache.ibatis.session.Configuration;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * MyBatis 延迟加载代理工厂：按实体类缓存生成的代理类。
 * <p>
 * 结果映射里有 {@code fetchType="lazy"} 关联的实体（如文章的标签、来源文章），每一行都要创建一个代理对象。
 * MyBatis 自带的 {@link JavassistProxyFactory} 每创建一个对象都新建一个 javassist ProxyFactory：列出并排序实体的全部方法、
 * 算出签名，再在全局锁内查找已生成的代理类，文章列表页的 CPU 有一成多花在这里。本类对每个实体类只生成一次代理类，
 * 之后直接实例化；代理的行为（触发延迟加载、序列化）与 MyBatis 的相同。
 *
 * @author PONY
 */
public class CachingJavassistProxyFactory implements ProxyFactory {
    private static final String FINALIZE_METHOD = "finalize";
    private static final String WRITE_REPLACE_METHOD = "writeReplace";

    private final JavassistProxyFactory delegate = new JavassistProxyFactory();
    private final ConcurrentMap<Class<?>, Class<?>> proxyClasses = new ConcurrentHashMap<>();

    @Override
    public Object createProxy(Object target, ResultLoaderMap lazyLoader, Configuration configuration,
                              ObjectFactory objectFactory, List<Class<?>> constructorArgTypes,
                              List<Object> constructorArgs) {
        Class<?> type = target.getClass();
        EnhancedResultObjectProxyImpl callback = new EnhancedResultObjectProxyImpl(type, lazyLoader, configuration,
                objectFactory, constructorArgTypes, constructorArgs);
        Object enhanced = newInstance(proxyClass(type), callback, constructorArgTypes, constructorArgs);
        PropertyCopier.copyBeanProperties(type, target, enhanced);
        return enhanced;
    }

    /**
     * 反序列化（从二级缓存读出带未加载属性的对象）时才用到，次数很少，交给 MyBatis 自带的实现
     */
    public Object createDeserializationProxy(Object target, Map<String, ResultLoaderMap.LoadPair> unloadedProperties,
                                             ObjectFactory objectFactory, List<Class<?>> constructorArgTypes,
                                             List<Object> constructorArgs) {
        return delegate.createDeserializationProxy(target, unloadedProperties, objectFactory, constructorArgTypes,
                constructorArgs);
    }

    Class<?> proxyClass(Class<?> type) {
        return proxyClasses.computeIfAbsent(type, CachingJavassistProxyFactory::createProxyClass);
    }

    private static Class<?> createProxyClass(Class<?> type) {
        org.apache.ibatis.javassist.util.proxy.ProxyFactory enhancer =
                new org.apache.ibatis.javassist.util.proxy.ProxyFactory();
        enhancer.setSuperclass(type);
        try {
            type.getDeclaredMethod(WRITE_REPLACE_METHOD);
        } catch (NoSuchMethodException e) {
            enhancer.setInterfaces(new Class[]{WriteReplaceInterface.class});
        } catch (SecurityException e) {
            // nothing to do here
        }
        try {
            return enhancer.createClass();
        } catch (RuntimeException e) {
            throw new ExecutorException("Error creating lazy proxy class.  Cause: " + e, e);
        }
    }

    private static Object newInstance(Class<?> proxyClass, MethodHandler callback, List<Class<?>> constructorArgTypes,
                                      List<Object> constructorArgs) {
        Object enhanced;
        try {
            enhanced = proxyClass.getConstructor(constructorArgTypes.toArray(new Class[0]))
                    .newInstance(constructorArgs.toArray());
        } catch (Exception e) {
            throw new ExecutorException("Error creating lazy proxy.  Cause: " + e, e);
        }
        ((Proxy) enhanced).setHandler(callback);
        return enhanced;
    }

    private final class EnhancedResultObjectProxyImpl implements MethodHandler {
        private final Class<?> type;
        private final ResultLoaderMap lazyLoader;
        private final boolean aggressive;
        private final Set<String> lazyLoadTriggerMethods;
        private final ObjectFactory objectFactory;
        private final List<Class<?>> constructorArgTypes;
        private final List<Object> constructorArgs;
        private final ReentrantLock lock = new ReentrantLock();

        private EnhancedResultObjectProxyImpl(Class<?> type, ResultLoaderMap lazyLoader, Configuration configuration,
                                              ObjectFactory objectFactory, List<Class<?>> constructorArgTypes,
                                              List<Object> constructorArgs) {
            this.type = type;
            this.lazyLoader = lazyLoader;
            this.aggressive = configuration.isAggressiveLazyLoading();
            this.lazyLoadTriggerMethods = configuration.getLazyLoadTriggerMethods();
            this.objectFactory = objectFactory;
            this.constructorArgTypes = constructorArgTypes;
            this.constructorArgs = constructorArgs;
        }

        @Override
        @Nullable
        public Object invoke(Object enhanced, Method method, @Nullable Method methodProxy, Object[] args)
                throws Throwable {
            final String methodName = method.getName();
            lock.lock();
            try {
                if (WRITE_REPLACE_METHOD.equals(methodName)) {
                    Object original;
                    if (constructorArgTypes.isEmpty()) {
                        original = objectFactory.create(type);
                    } else {
                        original = objectFactory.create(type, constructorArgTypes, constructorArgs);
                    }
                    PropertyCopier.copyBeanProperties(type, enhanced, original);
                    if (!lazyLoader.isEmpty()) {
                        return new SerialStateHolder(original, lazyLoader.getProperties(), objectFactory,
                                constructorArgTypes, constructorArgs);
                    }
                    return original;
                }
                if (!lazyLoader.isEmpty() && !FINALIZE_METHOD.equals(methodName)) {
                    if (aggressive || lazyLoadTriggerMethods.contains(methodName)) {
                        lazyLoader.loadAll();
                    } else if (PropertyNamer.isSetter(methodName)) {
                        lazyLoader.remove(PropertyNamer.methodToProperty(methodName));
                    } else if (PropertyNamer.isGetter(methodName)) {
                        String property = PropertyNamer.methodToProperty(methodName);
                        if (lazyLoader.hasLoader(property)) {
                            lazyLoader.load(property);
                        }
                    }
                }
                if (methodProxy == null) {
                    throw new ExecutorException("Cannot invoke abstract method " + method);
                }
                return methodProxy.invoke(enhanced, args);
            } catch (Throwable t) {
                throw ExceptionUtil.unwrapThrowable(t);
            } finally {
                lock.unlock();
            }
        }
    }

    /**
     * 序列化带未加载属性的代理。反序列化时由 MyBatis 自带的实现重建代理
     */
    public static final class SerialStateHolder extends AbstractSerialStateHolder {
        private static final long serialVersionUID = 1L;

        public SerialStateHolder() {
        }

        SerialStateHolder(Object userBean, Map<String, ResultLoaderMap.LoadPair> unloadedProperties,
                          ObjectFactory objectFactory, List<Class<?>> constructorArgTypes,
                          List<Object> constructorArgs) {
            super(userBean, unloadedProperties, objectFactory, constructorArgTypes, constructorArgs);
        }

        @Override
        protected Object createDeserializationProxy(Object target,
                                                    Map<String, ResultLoaderMap.LoadPair> unloadedProperties,
                                                    ObjectFactory objectFactory, List<Class<?>> constructorArgTypes,
                                                    List<Object> constructorArgs) {
            return new JavassistProxyFactory().createDeserializationProxy(target, unloadedProperties, objectFactory,
                    constructorArgTypes, constructorArgs);
        }
    }
}
