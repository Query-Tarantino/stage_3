package org.ulpgc.tarantino.desktop;

import com.sun.net.httpserver.*;
import org.ulpgc.tarantino.common.json.TarantinoJson;
import java.awt.Desktop;
import java.io.*;
import java.net.*;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.Executors;

public final class Launcher {
    private Launcher() {}

    public static void main(String[] args) throws Exception {
        Path defaultHome = Path.of(System.getProperty("user.home"), ".tarantino-desktop");
        Path home = Path.of(System.getProperty("tarantino.home", System.getenv().getOrDefault("TARANTINO_DESKTOP_HOME", defaultHome.toString()))).toAbsolutePath();
        Files.createDirectories(home);
        if (args.length > 0 && args[0].equals("--cli")) {
            ConsoleClient.run(home,args);
            return;
        }
        Path urlFile = home.resolve("console.url");
        try (var channel = FileChannel.open(home.resolve("machine.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
             var lock = channel.tryLock()) {
            if (lock == null) {
                if (Files.exists(urlFile)) browse(URI.create(Files.readString(urlFile).trim()));
                return;
            }
            Path packaged = Path.of(Launcher.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getParent();
            Path bundle = Path.of(System.getProperty("tarantino.bundle",Files.exists(packaged.resolve("image-tag.txt"))
                ? packaged.toString() : System.getProperty("user.dir")));
            Path lab = Path.of(System.getenv().getOrDefault("TARANTINO_LAB_CHECKOUT",Path.of(System.getProperty("user.home"),"tarantino","stage_3").toString()));
            String host = System.getProperty("tarantino.host", System.getenv().getOrDefault("TARANTINO_DESKTOP_HOST", GroupNetwork.lanAddress()));
            var network = new GroupNetwork(home,host,Integer.getInteger("tarantino.peer.port", Integer.parseInt(System.getenv().getOrDefault("TARANTINO_PEER_PORT","41752"))));
            try (var console = new Console(home,bundle,network,new BenchmarkJobs(home,lab,bundle))) {
                HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1",Integer.getInteger("tarantino.ui.port",0)),32);
                URI url = URI.create("http://127.0.0.1:"+server.getAddress().getPort());
                server.createContext("/",exchange -> handle(exchange,url,console));
                server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
                server.start();
                Files.writeString(urlFile,url.toString());
                System.out.println(url);
                if (!List.of(args).contains("--no-browser")) browse(url);
                try { new java.util.concurrent.CountDownLatch(1).await(); }
                finally { server.stop(0); }
            }
        }
    }

    private static void browse(URI url) throws IOException {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) Desktop.getDesktop().browse(url);
    }

    private static void handle(HttpExchange exchange,URI origin,Console console) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            try {
                if (!origin.getAuthority().equals(exchange.getRequestHeaders().getFirst("Host"))) throw new SecurityException("Invalid host");
                if (!path.startsWith("/api/")) {
                    if (!exchange.getRequestMethod().equals("GET")) throw new IllegalArgumentException("GET required");
                    String resource = switch(path) {
                        case "/" -> "index.html"; case "/app.js" -> "app.js"; case "/style.css" -> "style.css";
                        default -> throw new NoSuchElementException("Not found");
                    };
                    try (InputStream stream = Launcher.class.getResourceAsStream("/web/"+resource)) {
                        if (stream == null) throw new IOException("Missing asset");
                        send(exchange,200,resource.endsWith("html") ? "text/html" : resource.endsWith("js") ? "text/javascript" : "text/css",stream.readAllBytes());
                    }
                    return;
                }
                Object result;
                if ("GET".equals(exchange.getRequestMethod())) result = console.read(path.substring(4),Objects.toString(exchange.getRequestURI().getQuery(),"0"));
                else {
                    if (!"POST".equals(exchange.getRequestMethod()) || !origin.toString().equals(exchange.getRequestHeaders().getFirst("Origin"))
                            || !"application/json".equals(exchange.getRequestHeaders().getFirst("Content-Type"))) throw new SecurityException("Same-origin JSON POST required");
                    byte[] data = exchange.getRequestBody().readNBytes(16385);
                    if (data.length > 16384) throw new IllegalArgumentException("Request too large");
                    result = console.change(path.substring(4),TarantinoJson.mapper().readTree(data));
                }
                send(exchange,200,"application/json",TarantinoJson.mapper().writeValueAsBytes(result));
            } catch (Exception e) {
                int status = e instanceof SecurityException ? 403 : e instanceof NoSuchElementException ? 404 :
                    e instanceof IllegalArgumentException ? 400 : e instanceof IllegalStateException ? 409 : 503;
                send(exchange,status,"application/json",TarantinoJson.mapper().writeValueAsBytes(Map.of("error",Objects.toString(e.getMessage(),"Operación no disponible"))));
            }
        }
    }

    private static void send(HttpExchange exchange,int status,String type,byte[] bytes) throws IOException {
        var headers = exchange.getResponseHeaders();
        headers.set("Content-Type",type+"; charset=utf-8");
        headers.set("Cache-Control","no-store");
        headers.set("X-Content-Type-Options","nosniff");
        headers.set("Content-Security-Policy","default-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'");
        exchange.sendResponseHeaders(status,bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
