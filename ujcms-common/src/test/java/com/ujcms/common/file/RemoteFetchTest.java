package com.ujcms.common.file;

import com.sun.net.httpserver.HttpServer;
import com.ujcms.common.file.RemoteFetch.InternalAddressException;
import com.ujcms.common.file.RemoteFetch.PublicOnlyDnsResolver;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.core5.http.HttpHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 按外部给出的地址发出请求：内网判定在建立连接时的域名解析上（检查过的地址就是连接的地址），不跟随重定向，
 * 内容不超过大小上限（响应头声明的长度超过时不读取，分块传输时边读边数，超过后不再读取剩余内容），
 * 地址里已有的 %XX 原样发出。协议、端口由 {@link FilesExUrlGuardTest} 检查。
 * 测试服务在本机，需要连上时使用不拦截内网地址的客户端。
 */
class RemoteFetchTest {
    private static final int CONNECT_TIMEOUT = 5_000;
    private static final int READ_TIMEOUT = 15_000;

    private HttpServer server;
    private ExecutorService executor;
    private int port;
    private String base;
    private final AtomicInteger requests = new AtomicInteger();
    /**
     * 测试服务收到的请求行里的地址和 User-Agent
     */
    private final List<String> received = new CopyOnWriteArrayList<>();
    /**
     * 不拦截内网地址、不经代理的客户端
     */
    private RemoteFetch.Client open;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        executor = Executors.newCachedThreadPool();
        server.setExecutor(executor);
        byte[] body = new byte[2000];
        Arrays.fill(body, (byte) 'x');
        // 带 Content-Length
        server.createContext("/sized", exchange -> {
            requests.incrementAndGet();
            exchange.getResponseHeaders().add("Content-Type", "image/png");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        // 分块传输，没有 Content-Length
        server.createContext("/chunked", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        // 没有尽头的内容：一直发送，直到对方断开
        server.createContext("/endless", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                while (true) {
                    out.write(body);
                    out.flush();
                }
            } catch (IOException e) {
                // 对方已断开
            }
        });
        server.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().add("Location", "/sized");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        // 记下请求行里的地址、方法和 User-Agent
        server.createContext("/echo", exchange -> {
            received.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getRawPath()
                    + (exchange.getRequestURI().getRawQuery() == null ? "" : "?" + exchange.getRequestURI().getRawQuery())
                    + " " + exchange.getRequestHeaders().getFirst("User-Agent"));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        port = server.getAddress().getPort();
        base = "http://" + server.getAddress().getHostString() + ":" + port;
        open = client(SystemDefaultDnsResolver.INSTANCE, null);
    }

    @AfterEach
    void tearDown() {
        open.close();
        server.stop(0);
        executor.shutdownNow();
    }

    private static RemoteFetch.Client client(DnsResolver resolver, ProxySelector proxySelector) {
        return new RemoteFetch.Client(CONNECT_TIMEOUT, READ_TIMEOUT, false, resolver, () -> proxySelector);
    }

    private RemoteFetch fetch(String path) throws IOException {
        RemoteFetch remote = RemoteFetch.open(new URL(base + path), open);
        assertEquals(200, remote.getStatus());
        return remote;
    }

    /**
     * 把指定的域名解析到本机，其余交给系统
     */
    private static DnsResolver loopbackFor(String name) {
        return new DnsResolver() {
            @Override
            public InetAddress[] resolve(String host) throws UnknownHostException {
                return name.equals(host) ? new InetAddress[]{InetAddress.getLoopbackAddress()}
                        : SystemDefaultDnsResolver.INSTANCE.resolve(host);
            }

            @Override
            public String resolveCanonicalHostname(String host) {
                return host;
            }
        };
    }

    private static ProxySelector selector(List<Proxy> proxies) {
        return new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                return proxies;
            }

            @Override
            public void connectFailed(URI uri, SocketAddress address, IOException e) {
                // 不处理
            }
        };
    }

    /**
     * 所有地址都经本机测试服务这个“代理”访问
     */
    private ProxySelector viaLocalProxy() {
        return selector(List.of(new Proxy(Proxy.Type.HTTP,
                new InetSocketAddress(InetAddress.getLoopbackAddress(), port))));
    }

    private static InetAddress address(String literal) throws UnknownHostException {
        return InetAddress.getByName(literal);
    }

    @Test
    void theDefaultClientRefusesAnInternalAddressWhenConnecting() {
        // 没有任何事先检查，直接抓取本机地址：在连接时被拒绝，请求没有发出
        InternalAddressException e = assertThrows(InternalAddressException.class,
                () -> RemoteFetch.open(new URL(base + "/sized")));
        assertEquals("127.0.0.1", e.getHost());
        assertEquals(0, requests.get());
    }

    @Test
    void theConnectionGoesToTheAddressTheResolverReturned() throws IOException {
        // fetch.test 在系统的域名解析里不存在：能连上，说明连接用的是这个解析给出的地址，没有另外解析一次
        try (RemoteFetch.Client client = client(loopbackFor("fetch.test"), null);
             RemoteFetch remote = RemoteFetch.open(new URL("http://fetch.test:" + port + "/sized"), client)) {
            assertEquals(200, remote.getStatus());
            assertEquals("image/png", remote.getContentType());
        }
        assertEquals(1, requests.get());
    }

    @Test
    void aNameThatResolvesToAnInternalAddressAtConnectTimeIsRefused() throws IOException {
        // DNS rebinding：事先检查时是公网地址，连接时解析成了本机。把关的是连接时的这一次解析
        try (RemoteFetch.Client client = client(new PublicOnlyDnsResolver(loopbackFor("rebind.test")), null)) {
            URL url = new URL("http://rebind.test:" + port + "/sized");
            InternalAddressException e = assertThrows(InternalAddressException.class,
                    () -> RemoteFetch.open(url, client));
            assertEquals("rebind.test", e.getHost());
            assertThrows(InternalAddressException.class, () -> client.head(URI.create(url.toString()), null));
        }
        assertEquals(0, requests.get());
    }

    @Test
    void theResolverRefusesWhenAnyAddressIsInternal() throws UnknownHostException {
        InetAddress[] publicOnly = {address("8.8.8.8"), address("2001:4860:4860::8888")};
        InetAddress[] mixed = {address("8.8.8.8"), address("10.0.0.5")};
        InetAddress[] metadata = {address("169.254.169.254")};
        InetAddress[][] answers = {publicOnly, mixed, metadata};
        AtomicInteger calls = new AtomicInteger();
        PublicOnlyDnsResolver resolver = new PublicOnlyDnsResolver(new DnsResolver() {
            @Override
            public InetAddress[] resolve(String host) {
                return answers[calls.getAndIncrement()];
            }

            @Override
            public String resolveCanonicalHostname(String host) {
                return host;
            }
        });
        // 每一次解析的结果各自判定：同一个域名先后给出不同的地址，后面的不沾前面的光
        assertSame(publicOnly, resolver.resolve("example.com"));
        assertThrows(InternalAddressException.class, () -> resolver.resolve("example.com"));
        assertThrows(InternalAddressException.class, () -> resolver.resolve("example.com"));
        // 连接时调用的是带端口的重载，同样经过判定
        calls.set(1);
        assertThrows(InternalAddressException.class, () -> resolver.resolve("example.com", 80));
    }

    @Test
    void aJvmProxyIsUsedAndTheTargetIsCheckedBeforeTheRequest() throws IOException {
        // 直连的域名解析拦截内网地址：请求仍然发给了本机的代理，说明连接代理不受这一判定影响
        try (RemoteFetch.Client client = client(new PublicOnlyDnsResolver(SystemDefaultDnsResolver.INSTANCE),
                viaLocalProxy())) {
            // 目标是公网地址：请求发给代理
            try (RemoteFetch remote = RemoteFetch.open(new URL("http://8.8.8.8/sized"), client)) {
                assertEquals(200, remote.getStatus());
            }
            assertEquals(1, requests.get());
            // 目标是内网地址：不交给代理
            for (String url : List.of("http://10.0.0.5/sized", "http://169.254.169.254/sized",
                    "http://localhost/sized")) {
                assertThrows(InternalAddressException.class, () -> RemoteFetch.open(new URL(url), client), url);
            }
            assertEquals(1, requests.get());
        }
    }

    @Test
    void theProxiedClientNeverConnectsDirectly() throws IOException {
        // 没有给出代理时拒绝发出请求，而不是退回没有连接时判定的直连
        try (CloseableHttpClient proxied = RemoteFetch.newProxiedClient(CONNECT_TIMEOUT, READ_TIMEOUT, false)) {
            assertThrows(IOException.class, () -> proxied.executeOpen(null, new HttpGet(base + "/sized"), null));
        }
        assertEquals(0, requests.get());
    }

    @Test
    void theProxyIsTheFirstDirectOrHttpEntry() {
        URI uri = URI.create("http://example.com/a");
        Proxy http = new Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("proxy.test", 3128));
        Proxy socks = new Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("socks.test", 1080));
        assertNull(RemoteFetch.selectProxy(uri, null));
        assertNull(RemoteFetch.selectProxy(uri, selector(List.of(Proxy.NO_PROXY, http))));
        assertNull(RemoteFetch.selectProxy(uri, selector(List.of(socks))));
        assertEquals(new HttpHost("proxy.test", 3128), RemoteFetch.selectProxy(uri, selector(List.of(socks, http))));
    }

    @Test
    void redirectsAreNotFollowed() throws IOException {
        try (RemoteFetch remote = RemoteFetch.open(new URL(base + "/redirect"), open)) {
            assertEquals(302, remote.getStatus());
        }
        assertEquals(0, requests.get());
    }

    @Test
    void onlyHttpAndHttpsCanBeFetched(@TempDir Path dir) throws IOException {
        File local = Files.writeString(dir.resolve("a.txt"), "x").toFile();
        assertThrows(IOException.class, () -> RemoteFetch.open(local.toURI().toURL(), open));
        assertThrows(IOException.class, () -> RemoteFetch.open(new URL("ftp://example.com/a.txt"), open));
    }

    @Test
    void theRequestedAddressKeepsEscapesAndDropsUserInfoAndFragment() throws IOException {
        // 已有的 %XX 原样保留（不会再转一遍变成 %25XX）；空格、中文、不成对的百分号等转成 %XX
        assertEquals("https://img.example.com/a%20b/%E5%9B%BE.png?x=%2F1&y=a+b",
                RemoteFetch.toUri(new URL("https://img.example.com/a%20b/%E5%9B%BE.png?x=%2F1&y=a+b")).toString());
        assertEquals("http://example.com/a%20b/%E5%9B%BE%F0%9F%98%80.png?q=%E4%B8%AD%20%7C",
                RemoteFetch.toUri(new URL("http://example.com/a b/图😀.png?q=中 |")).toString());
        assertEquals("http://example.com/100%25/%E5%25.png",
                RemoteFetch.toUri(new URL("http://example.com/100%/%E5%.png")).toString());
        // 用户信息、# 之后的部分不发送；端口保留
        assertEquals("http://example.com:8080/a?b=1",
                RemoteFetch.toUri(new URL("http://user:pass@example.com:8080/a?b=1#frag")).toString());
        // @ 之前的是用户信息：检查的和请求的都是 @ 之后的主机
        assertEquals("http://10.0.0.5/", RemoteFetch.toUri(new URL("http://example.com@10.0.0.5/")).toString());
        assertEquals("http://[2001:db8::1]/a", RemoteFetch.toUri(new URL("http://[2001:db8::1]/a")).toString());
        assertEquals("http://xn--fiq228c.example.com/a", RemoteFetch.toUri(new URL("http://中文.example.com/a")).toString());
        assertThrows(IOException.class, () -> RemoteFetch.toUri(new URL("http:///a")));
        assertThrows(IOException.class, () -> RemoteFetch.toUri(new URL("http://exa mple.com/a")));
    }

    @Test
    void theServerReceivesTheAddressAsWritten() throws IOException {
        try (RemoteFetch remote = RemoteFetch.open(new URL(base + "/echo/a%20b/%E5%9B%BE.png?x=%2F1"), open)) {
            assertEquals(200, remote.getStatus());
        }
        try (RemoteFetch remote = RemoteFetch.open(new URL(base + "/echo/a b/图.png"), open)) {
            assertEquals(200, remote.getStatus());
        }
        assertTrue(received.get(0).startsWith("GET /echo/a%20b/%E5%9B%BE.png?x=%2F1 "), received.get(0));
        assertTrue(received.get(1).startsWith("GET /echo/a%20b/%E5%9B%BE.png "), received.get(1));
    }

    @Test
    void aClientSendsHeadAndGetWithTheGivenUserAgent() throws IOException {
        try (RemoteFetch.Client client = new RemoteFetch.Client(CONNECT_TIMEOUT, READ_TIMEOUT, true,
                SystemDefaultDnsResolver.INSTANCE, () -> null)) {
            URI uri = URI.create(base + "/echo/a");
            try (RemoteFetch remote = client.head(uri, "Test-Agent/1.0")) {
                assertEquals(200, remote.getStatus());
            }
            try (RemoteFetch remote = client.get(uri, "Test-Agent/1.0")) {
                assertEquals(200, remote.getStatus());
            }
        }
        assertEquals(List.of("HEAD /echo/a Test-Agent/1.0", "GET /echo/a Test-Agent/1.0"), received);
    }

    @Test
    void aFileWithinTheLimitIsWrittenWhole(@TempDir Path dir) throws IOException {
        File file = dir.resolve("a").toFile();
        try (RemoteFetch remote = fetch("/chunked")) {
            remote.copyTo(file, 2000);
        }
        assertEquals(2000, file.length());
    }

    @Test
    void aDeclaredLengthOverTheLimitIsRefusedBeforeReading(@TempDir Path dir) throws IOException {
        File file = dir.resolve("a").toFile();
        try (RemoteFetch remote = fetch("/sized")) {
            FilesEx.FetchLimitException e = assertThrows(FilesEx.FetchLimitException.class,
                    () -> remote.copyTo(file, 1000));
            assertEquals(FilesEx.FetchLimitException.Reason.SIZE, e.getReason());
            assertEquals(1000, e.getLimit());
        }
        assertFalse(file.exists());
    }

    @Test
    void aChunkedBodyIsCutOffAtTheLimit(@TempDir Path dir) throws IOException {
        File file = dir.resolve("a").toFile();
        try (RemoteFetch remote = fetch("/chunked")) {
            FilesEx.FetchLimitException e = assertThrows(FilesEx.FetchLimitException.class,
                    () -> remote.copyTo(file, 1000));
            assertEquals(FilesEx.FetchLimitException.Reason.SIZE, e.getReason());
        }
        assertEquals(true, file.length() <= 1000, "wrote " + file.length());
    }

    @Test
    void closingAfterTheLimitDoesNotReadTheRestOfTheBody(@TempDir Path dir) {
        File file = dir.resolve("a").toFile();
        // 内容没有尽头：关闭时若把剩余内容读完，就永远不会返回
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            try (RemoteFetch remote = fetch("/endless")) {
                assertThrows(FilesEx.FetchLimitException.class, () -> remote.copyTo(file, 1000));
            }
        });
    }

    @Test
    void closingWithoutReadingDoesNotReadTheBody() {
        // 只看状态码就关闭（如链接检查）：同样不读取内容
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> fetch("/endless").close());
    }

    @Test
    void noLimitMeansTheDefaultLimit(@TempDir Path dir) throws IOException {
        File file = dir.resolve("a").toFile();
        try (RemoteFetch remote = fetch("/sized")) {
            remote.copyTo(file, 0);
        }
        byte[] expected = new byte[2000];
        Arrays.fill(expected, (byte) 'x');
        assertArrayEquals(expected, Files.readAllBytes(file.toPath()));
    }

    @Test
    void getFileFromUrlStillRefusesInternalAddresses(@TempDir Path dir) throws IOException {
        File file = dir.resolve("a").toFile();
        assertFalse(FilesEx.getFileFromUrl(new URL("http://127.0.0.1/a"), file, null));
        assertFalse(file.exists());
    }
}
