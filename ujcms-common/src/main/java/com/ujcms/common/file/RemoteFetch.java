package com.ujcms.common.file;

import com.ujcms.common.file.FilesEx.FetchLimitException;
import com.ujcms.common.ip.IpAddresses;
import org.apache.commons.io.IOUtils;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.classic.methods.HttpHead;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.impl.routing.DefaultRoutePlanner;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.HttpException;
import org.apache.hc.core5.http.HttpHeaders;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.apache.hc.core5.util.Timeout;
import org.jspecify.annotations.Nullable;

import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.IDN;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * 按外部给出的地址发出的一次请求（防止服务端请求伪造）。
 *
 * <p>内网判定放在建立连接时的域名解析上：连接用的就是判定过的那一组地址，中间没有第二次解析，
 * 域名解析结果在“检查”与“连接”之间变化（DNS rebinding）也过不去。IP 字面量同样经过这里。
 * 解析出的地址只要有一个属于内部网络（判定见 {@link IpAddresses#isInternal(InetAddress)}）就拒绝，
 * 抛 {@link InternalAddressException}。
 *
 * <p>例外是 JVM 设置了 HTTP 代理（{@code http.proxyHost}、{@code https.proxyHost}）且该地址要经代理访问时：
 * 域名由代理解析，本机连接的是代理，只能在发出请求前按本机的解析结果判定一次，代理解析出什么地址由代理自己的访问规则把关。
 *
 * <p>不跟随重定向，不重试。抓取文件用 {@link #open(URL)}：连接超时 {@link FilesEx#FETCH_CONNECT_TIMEOUT_MILLIS}，
 * 读取超时 {@link FilesEx#FETCH_READ_TIMEOUT_MILLIS}；协议、端口是否允许由调用方先行检查，见 {@link FilesEx#isAllowedUrl(URL)}。
 * 用完必须关闭：
 * <pre>{@code
 * try (RemoteFetch remote = RemoteFetch.open(url)) {
 *     if (remote.getStatus() == 200) {
 *         remote.copyTo(file, maxBytes);
 *     }
 * }
 * }</pre>
 * 要用别的超时、发 HEAD 请求或成批访问时，自己建一个 {@link Client}。
 *
 * @author PONY
 */
public final class RemoteFetch implements Closeable {
    /**
     * 同时进行的请求数上限。超过时排队，等待时间不超过读取超时
     */
    private static final int MAX_CONNECTIONS = 50;
    /**
     * 请求上下文里存放代理的属性名
     */
    private static final String PROXY_ATTRIBUTE = "ujcms.fetch.proxy";
    /**
     * 地址的路径、查询串里除百分号外需要转成 %XX 的 ASCII 字符（URI 不允许直接出现）
     */
    private static final String ILLEGAL_CHARS = "<>\"{}|\\^`[]";
    private static final int HEX_RADIX = 16;
    private static final int ESCAPE_LENGTH = 2;

    private final HttpUriRequestBase request;
    private final ClassicHttpResponse response;
    /**
     * 响应内容是否已读完
     */
    private boolean consumed;

    private RemoteFetch(HttpUriRequestBase request, ClassicHttpResponse response) {
        this.request = request;
        this.response = response;
    }

    /**
     * 发出 GET 请求并读到响应头。地址里的用户信息和 {@code #} 之后的部分不发送；路径、查询串里已有的 {@code %XX} 原样保留，
     * 空格、中文等不能直接出现的字符转成 {@code %XX}。
     *
     * @throws InternalAddressException 主机指向内部网络
     * @throws IOException              地址不是 http / https、域名无法解析或访问失败；超时为 {@link java.net.SocketTimeoutException}
     */
    public static RemoteFetch open(URL url) throws IOException {
        return open(url, Holder.CLIENT);
    }

    static RemoteFetch open(URL url, Client client) throws IOException {
        URI uri = toUri(url);
        // 经代理访问：本机不解析目标域名来建立连接，连接时的判定用不上，在这里事先判定
        if (client.isProxied(uri) && IpAddresses.isInternalHost(uri.getHost())) {
            throw new InternalAddressException(uri.getHost());
        }
        return client.get(uri, null);
    }

    /**
     * 用地址的协议、主机、端口、路径、查询串重新拼出要请求的地址：检查过的主机就是请求的主机。
     */
    static URI toUri(URL url) throws IOException {
        String host = url.getHost();
        if (host == null || host.isEmpty()) {
            throw new IOException("URL has no host: " + url);
        }
        StringBuilder buff = new StringBuilder(url.toString().length());
        try {
            String asciiHost = IDN.toASCII(host);
            buff.append(url.getProtocol()).append("://").append(asciiHost);
            if (url.getPort() != -1) {
                buff.append(':').append(url.getPort());
            }
            buff.append(escapeIllegal(url.getPath()));
            if (url.getQuery() != null) {
                buff.append('?').append(escapeIllegal(url.getQuery()));
            }
            URI uri = new URI(buff.toString());
            // 两种解析对主机的理解必须一致，否则检查的和连接的不是同一个主机
            if (uri.getHost() == null || !uri.getHost().equalsIgnoreCase(asciiHost)) {
                throw new IOException("Invalid URL: " + url);
            }
            return uri;
        } catch (URISyntaxException | IllegalArgumentException e) {
            throw new IOException("Invalid URL: " + url, e);
        }
    }

    /**
     * 把 URI 不允许直接出现的字符（空格、控制字符、非 ASCII 字符等）按 UTF-8 转成 %XX；已有的 %XX 原样保留，
     * 后面不是两位十六进制数的百分号转成 %25。
     */
    static String escapeIllegal(String value) {
        StringBuilder buff = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); ) {
            int codePoint = value.codePointAt(i);
            int length = Character.charCount(codePoint);
            boolean escape = codePoint == '%' && i + ESCAPE_LENGTH < value.length()
                    && Character.digit(value.charAt(i + 1), HEX_RADIX) >= 0
                    && Character.digit(value.charAt(i + 2), HEX_RADIX) >= 0;
            boolean illegal = codePoint <= 0x20 || codePoint >= 0x7F || ILLEGAL_CHARS.indexOf(codePoint) >= 0
                    || (codePoint == '%' && !escape);
            if (illegal) {
                for (byte b : value.substring(i, i + length).getBytes(StandardCharsets.UTF_8)) {
                    buff.append('%').append(String.format("%02X", b & 0xFF));
                }
            } else {
                buff.appendCodePoint(codePoint);
            }
            i += length;
        }
        return buff.toString();
    }

    /**
     * 响应状态码
     */
    public int getStatus() {
        return response.getCode();
    }

    /**
     * 响应头 Content-Type 的原文；没有时为 {@code null}
     */
    @Nullable
    public String getContentType() {
        Header header = response.getFirstHeader(HttpHeaders.CONTENT_TYPE);
        return header == null ? null : header.getValue();
    }

    /**
     * 把响应的内容写入文件，大小不超过 {@code maxBytes}，总时长不超过 {@link FilesEx#FETCH_TOTAL_TIMEOUT_MILLIS}。
     * 响应头的 Content-Length 已超过上限时不读取内容。
     *
     * @param file     要写入的文件
     * @param maxBytes 大小上限（字节）；0 或负数时使用 {@link FilesEx#FETCH_MAX_BYTES}
     * @throws FetchLimitException 超过大小上限或总时长上限。文件里可能已有部分内容，由调用方删除
     * @throws IOException         IO 异常，读取超时为 {@link java.net.SocketTimeoutException}
     */
    public void copyTo(File file, long maxBytes) throws IOException {
        long limit = maxBytes > 0 ? maxBytes : FilesEx.FETCH_MAX_BYTES;
        HttpEntity entity = response.getEntity();
        if (entity != null && entity.getContentLength() > limit) {
            throw new FetchLimitException(FetchLimitException.Reason.SIZE, limit);
        }
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(FilesEx.FETCH_TOTAL_TIMEOUT_MILLIS);
        byte[] buffer = new byte[IOUtils.DEFAULT_BUFFER_SIZE];
        long total = 0;
        try (OutputStream output = new FileOutputStream(file)) {
            if (entity == null) {
                return;
            }
            // 输入流不在这里关闭：关闭未读完的流会把剩余内容读完（为了复用连接），超过上限时正是不能再读的时候。
            // 读完时连接自行释放，没读完时由 close() 直接断开
            InputStream input = entity.getContent();
            int read;
            while ((read = input.read(buffer)) != IOUtils.EOF) {
                total += read;
                if (total > limit) {
                    throw new FetchLimitException(FetchLimitException.Reason.SIZE, limit);
                }
                if (System.nanoTime() - deadline > 0) {
                    throw new FetchLimitException(FetchLimitException.Reason.TIME,
                            FilesEx.FETCH_TOTAL_TIMEOUT_MILLIS);
                }
                output.write(buffer, 0, read);
            }
            consumed = true;
        }
    }

    /**
     * 结束这次请求。响应内容没有读完时直接断开连接，不再读取剩余部分。
     */
    @Override
    public void close() {
        // 有内容没读完：先中止请求（立即关闭套接字），再关闭响应。只关闭响应会先把剩余内容读完
        if (!consumed && response.getEntity() != null) {
            request.cancel();
        }
        IOUtils.closeQuietly(response);
    }

    /**
     * 发出请求的客户端：一组超时设置和连接。可在多个线程中同时使用，不再使用时关闭。
     *
     * <p>直连时内网判定在建立连接时的域名解析上（见 {@link RemoteFetch}）。经 JVM 设置的 HTTP 代理访问时这里不做判定
     * （{@link #isProxied(URI)} 为 {@code true}），由调用方在发出请求前自行判定。
     */
    public static final class Client implements Closeable {
        private final CloseableHttpClient direct;
        private final CloseableHttpClient proxied;
        private final Supplier<@Nullable ProxySelector> proxySelector;

        /**
         * 只访问公网地址的客户端。
         *
         * @param connectTimeoutMillis 连接超时（毫秒）
         * @param readTimeoutMillis    读取超时（毫秒）：两次收到数据之间最长等待的时间
         * @param keepAlive            是否复用连接。成批访问时开启；开启后空闲的连接保留到客户端关闭
         */
        public Client(int connectTimeoutMillis, int readTimeoutMillis, boolean keepAlive) {
            this(connectTimeoutMillis, readTimeoutMillis, keepAlive,
                    new PublicOnlyDnsResolver(SystemDefaultDnsResolver.INSTANCE), ProxySelector::getDefault);
        }

        /**
         * @param dnsResolver   直连时的域名解析
         * @param proxySelector JVM 的代理设置；给出 {@code null} 时一律直连
         */
        Client(int connectTimeoutMillis, int readTimeoutMillis, boolean keepAlive, DnsResolver dnsResolver,
               Supplier<@Nullable ProxySelector> proxySelector) {
            this.direct = newBuilder(connectTimeoutMillis, readTimeoutMillis, keepAlive, dnsResolver).build();
            this.proxied = newProxiedClient(connectTimeoutMillis, readTimeoutMillis, keepAlive);
            this.proxySelector = proxySelector;
        }

        /**
         * 不拦截内部网络地址的客户端：只用于访问系统自己的地址（如站点首页），不能用于外部给出的地址。
         */
        public static Client unrestricted(int connectTimeoutMillis, int readTimeoutMillis, boolean keepAlive) {
            return new Client(connectTimeoutMillis, readTimeoutMillis, keepAlive, SystemDefaultDnsResolver.INSTANCE,
                    ProxySelector::getDefault);
        }

        /**
         * 该地址是否经 JVM 设置的 HTTP 代理访问
         */
        public boolean isProxied(URI uri) {
            return selectProxy(uri, proxySelector.get()) != null;
        }

        /**
         * 发出 GET 请求并读到响应头。
         *
         * @param uri       http / https 地址
         * @param userAgent 请求头 User-Agent；为 {@code null} 时用客户端默认的
         * @throws InternalAddressException 直连时主机指向内部网络
         * @throws IOException              访问失败；超时为 {@link java.net.SocketTimeoutException}
         */
        public RemoteFetch get(URI uri, @Nullable String userAgent) throws IOException {
            return execute(new HttpGet(uri), uri, userAgent);
        }

        /**
         * 发出 HEAD 请求并读到响应头。参数与异常同 {@link #get(URI, String)}
         */
        public RemoteFetch head(URI uri, @Nullable String userAgent) throws IOException {
            return execute(new HttpHead(uri), uri, userAgent);
        }

        private RemoteFetch execute(HttpUriRequestBase request, URI uri, @Nullable String userAgent)
                throws IOException {
            if (userAgent != null) {
                request.setHeader(HttpHeaders.USER_AGENT, userAgent);
            }
            HttpHost proxy = selectProxy(uri, proxySelector.get());
            if (proxy == null) {
                return new RemoteFetch(request, direct.executeOpen(null, request, null));
            }
            HttpClientContext context = HttpClientContext.create();
            context.setAttribute(PROXY_ATTRIBUTE, proxy);
            return new RemoteFetch(request, proxied.executeOpen(null, request, context));
        }

        @Override
        public void close() {
            IOUtils.closeQuietly(direct);
            IOUtils.closeQuietly(proxied);
        }
    }

    /**
     * 该地址要经哪个 HTTP 代理访问。取代理设置给出的第一个直连或 HTTP 代理；SOCKS 代理在套接字一层生效，这里不处理。
     *
     * @return 代理；直连时为 {@code null}
     */
    @Nullable
    static HttpHost selectProxy(URI uri, @Nullable ProxySelector proxySelector) {
        if (proxySelector == null) {
            return null;
        }
        List<Proxy> proxies = proxySelector.select(uri);
        if (proxies == null) {
            return null;
        }
        for (Proxy candidate : proxies) {
            if (candidate.type() == Proxy.Type.DIRECT) {
                return null;
            }
            if (candidate.type() == Proxy.Type.HTTP && candidate.address() instanceof InetSocketAddress address) {
                return new HttpHost(address.getHostString(), address.getPort());
            }
        }
        return null;
    }

    /**
     * 建立经代理访问用的客户端：代理取自每次请求的上下文（由 {@link #selectProxy} 决定），没有给出代理时拒绝发出请求，
     * 不会退回直连。连接的是代理，域名解析不拦截内网地址（代理一般就在内网）。
     */
    static CloseableHttpClient newProxiedClient(int connectTimeoutMillis, int readTimeoutMillis, boolean keepAlive) {
        return newBuilder(connectTimeoutMillis, readTimeoutMillis, keepAlive, SystemDefaultDnsResolver.INSTANCE)
                .setRoutePlanner(new DefaultRoutePlanner(null) {
                    @Override
                    protected HttpHost determineProxy(HttpHost target, HttpContext context) throws HttpException {
                        if (context.getAttribute(PROXY_ATTRIBUTE) instanceof HttpHost proxy) {
                            return proxy;
                        }
                        throw new HttpException("No proxy given for " + target);
                    }
                })
                .build();
    }

    private static HttpClientBuilder newBuilder(int connectTimeoutMillis, int readTimeoutMillis, boolean keepAlive,
                                                DnsResolver dnsResolver) {
        Timeout connectTimeout = Timeout.ofMilliseconds(connectTimeoutMillis);
        Timeout readTimeout = Timeout.ofMilliseconds(readTimeoutMillis);
        HttpClientBuilder builder = HttpClientBuilder.create()
                .setConnectionManager(PoolingHttpClientConnectionManagerBuilder.create()
                        .setDnsResolver(dnsResolver)
                        .setMaxConnTotal(MAX_CONNECTIONS)
                        .setMaxConnPerRoute(MAX_CONNECTIONS)
                        .setDefaultConnectionConfig(ConnectionConfig.custom()
                                .setConnectTimeout(connectTimeout)
                                .setSocketTimeout(readTimeout)
                                .build())
                        .build())
                .setDefaultRequestConfig(RequestConfig.custom()
                        .setConnectionRequestTimeout(readTimeout)
                        .setResponseTimeout(readTimeout)
                        .setRedirectsEnabled(false)
                        .build())
                // 不跟随重定向（防止跳转到内网地址）；不重试（重试间隔可由对方的 Retry-After 指定）；
                // 不自动解压（大小上限按传输的字节数计算，与 Content-Length 一致）
                .disableRedirectHandling()
                .disableAutomaticRetries()
                .disableContentCompression()
                .disableCookieManagement()
                .disableAuthCaching();
        if (!keepAlive) {
            // 不复用连接，不留下空闲连接
            builder.setConnectionReuseStrategy((request, response, context) -> false);
        }
        return builder;
    }

    /**
     * 拒绝内部网络地址的域名解析：解析出的地址只要有一个属于内部网络就抛 {@link InternalAddressException}。
     */
    static final class PublicOnlyDnsResolver implements DnsResolver {
        private final DnsResolver delegate;

        PublicOnlyDnsResolver(DnsResolver delegate) {
            this.delegate = delegate;
        }

        @Override
        public InetAddress[] resolve(String host) throws UnknownHostException {
            InetAddress[] addresses = delegate.resolve(host);
            if (addresses == null || addresses.length == 0) {
                throw new UnknownHostException(host);
            }
            for (InetAddress address : addresses) {
                if (IpAddresses.isInternal(address)) {
                    throw new InternalAddressException(host);
                }
            }
            return addresses;
        }

        @Override
        public String resolveCanonicalHostname(String host) throws UnknownHostException {
            return delegate.resolveCanonicalHostname(host);
        }
    }

    /**
     * 主机指向内部网络（本机、局域网、云服务器元数据地址等），拒绝访问
     */
    public static class InternalAddressException extends UnknownHostException {
        private static final long serialVersionUID = 1L;

        private final String host;

        public InternalAddressException(String host) {
            super("Access to internal network address is not allowed: " + host);
            this.host = host;
        }

        public String getHost() {
            return host;
        }
    }

    /**
     * 首次抓取时才建立客户端。不复用连接：这个客户端不关闭，不留下空闲连接
     */
    private static final class Holder {
        private static final Client CLIENT =
                new Client(FilesEx.FETCH_CONNECT_TIMEOUT_MILLIS, FilesEx.FETCH_READ_TIMEOUT_MILLIS, false);
    }
}
