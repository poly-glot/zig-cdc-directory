package guru.junaid.directory.proof;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class FakeKubernetes implements AutoCloseable {

    static final String TOKEN = "token-of-the-application";

    private static final String CORE = "/api/v1/namespaces/zig-cdc";
    private static final String RUNNING = "{\"running\":{}}";

    private final HttpServer server;
    private final Map<String, String> data = new TreeMap<>();
    private final List<String> changes = new CopyOnWriteArrayList<>();
    private int version = 1;
    private int pods;
    private String pod;
    private String log = "";
    private boolean isDown;

    FakeKubernetes() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::answer);
        server.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    List<String> changes() {
        return changes;
    }

    synchronized String requested() {
        return data.get("requested");
    }

    synchronized void breakDown() {
        isDown = true;
    }

    synchronized void recover() {
        isDown = false;
    }

    synchronized void order(String name, String value) {
        data.put(name, value);
        version++;
    }

    synchronized void podServes(String rebuild, String text) {
        podIs("{\"terminated\":{\"exitCode\":0,\"message\":\"%s\"}}".formatted(rebuild), RUNNING);
        log = text;
    }

    synchronized void logs(String text) {
        log = text;
    }

    synchronized void podIs(String preparation, String connector) {
        pods++;
        pod = """
                {"metadata":{"uid":"pod-%d"},"status":{
                    "initContainerStatuses":[{"name":"volume-permissions","state":{"terminated":{"exitCode":0}}},
                                             {"name":"start-over","state":%s}],
                    "containerStatuses":[{"name":"zig-cdc","state":%s}]}}""".formatted(pods, preparation, connector);
    }

    synchronized void podIsLeaving() {
        pod = "{\"metadata\":{\"uid\":\"pod-%d\",\"deletionTimestamp\":\"2027-01-01T20:00:00Z\"}}".formatted(pods);
    }

    synchronized void pause() {
        pod = null;
    }

    private synchronized void answer(HttpExchange exchange) throws IOException {
        var call = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath().replace(CORE, "");
        var body = exchange.getRequestBody().readAllBytes();
        var isKnown = ("Bearer " + TOKEN).equals(exchange.getRequestHeaders().getFirst("Authorization"));

        if (isDown || !isKnown) {
            send(exchange, isKnown ? 503 : 401, "{}");
            return;
        }

        switch (call) {
            case "GET /configmaps/zig-cdc-rebuild" -> send(exchange, 200, JsonMapper.shared().writeValueAsString(
                    Map.of("data", data, "metadata", Map.of("resourceVersion", String.valueOf(version)))));
            case "PATCH /configmaps/zig-cdc-rebuild" -> patch(exchange, JsonMapper.shared().readTree(body));
            case "GET /pods/zig-cdc-0" -> send(exchange, pod == null ? 404 : 200, pod == null ? "{}" : pod);
            case "DELETE /pods/zig-cdc-0" -> delete(exchange, JsonMapper.shared().readTree(body));
            case "GET /pods/zig-cdc-0/log" -> send(exchange, 200, log);
            default -> send(exchange, 403, "{}");
        }
    }

    private void patch(HttpExchange exchange, JsonNode body) throws IOException {
        if (!String.valueOf(version).equals(body.path("metadata").path("resourceVersion").asString(""))) {
            send(exchange, 409, "{}");
            return;
        }

        body.path("data").propertyStream().forEach(entry -> {
            data.put(entry.getKey(), entry.getValue().asString());
            changes.add(entry.getKey());
        });
        version++;
        send(exchange, 200, "{}");
    }

    private void delete(HttpExchange exchange, JsonNode body) throws IOException {
        var uid = body.path("preconditions").path("uid").asString("");
        if (pod == null || !("pod-" + pods).equals(uid)) {
            send(exchange, pod == null ? 404 : 409, "{}");
            return;
        }

        changes.add("replaced " + uid);
        pod = null;
        send(exchange, 200, "{}");
    }

    private static void send(HttpExchange exchange, int status, String text) throws IOException {
        var body = text.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", text.startsWith("{") ? "application/json" : "text/plain");
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
