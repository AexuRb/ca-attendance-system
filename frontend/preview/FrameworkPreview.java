import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.Map;

// The isolated fixture server must be selected explicitly and never opens the database.
public class FrameworkPreview {
    private static final Map<String, String> TYPES = Map.of(
        "html", "text/html; charset=utf-8", "js", "text/javascript", "css", "text/css",
        "svg", "image/svg+xml", "png", "image/png");

    public static void main(String[] args) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 8080), 0);
        boolean demo = args.length == 1 && args[0].equals("--demo");
        if (demo) server.createContext("/__report/", com.ca.attendance.export.PreviewReports::handle);
        else {
            var store = new com.ca.attendance.export.LocalStore(java.nio.file.Path.of("data/attendance.db"));
            server.createContext("/api/", store::handle);
        }
        server.createContext("/", request -> {
            try (request) {
                String path = request.getRequestURI().getPath();
                if (path.equals("/")) path = "/index.html";
                if (!path.matches("/(index[.]html|(assets|brand)/[a-zA-Z0-9_-]+[.](js|css|svg|png))")) {
                    request.sendResponseHeaders(404, -1);
                    return;
                }
                try (var resource = FrameworkPreview.class.getResourceAsStream(path)) {
                    if (resource == null) {
                        request.sendResponseHeaders(404, -1);
                        return;
                    }
                    var headers = request.getResponseHeaders();
                    headers.set("Content-Type", TYPES.get(path.substring(path.lastIndexOf('.') + 1)));
                    headers.set("Cache-Control", "no-store");
                    headers.set("X-Frame-Options", "DENY");
                    headers.set("Referrer-Policy", "no-referrer");
                    var bytes = resource.readAllBytes();
                    if (demo && path.equals("/index.html")) {
                        var utf8 = java.nio.charset.StandardCharsets.UTF_8;
                        bytes = new String(bytes, utf8).replace("</head>", "<meta name='ca-demo'></head>").getBytes(utf8);
                    }
                    request.sendResponseHeaders(200, request.getRequestMethod().equals("HEAD") ? -1 : bytes.length);
                    if (!request.getRequestMethod().equals("HEAD")) request.getResponseBody().write(bytes);
                }
            }
        });
        server.start();
        System.out.println("Framework preview: http://127.0.0.1:8080/");
    }
}
