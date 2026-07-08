package com.nse.prism;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

public class PrismWebServer {
    private final PrismNativeEngine nativeEngine = new PrismNativeEngine();
    private final PrismOracleRepository oracleRepository = new PrismOracleRepository(
            System.getenv().getOrDefault("PRISM_ORACLE_URL", "jdbc:sqlite:out/prism.db"),
            System.getenv().getOrDefault("PRISM_ORACLE_USER", ""),
            System.getenv().getOrDefault("PRISM_ORACLE_PASSWORD", "")
    );
    private final List<PrismNativeEngine.EvaluationResult> scenarios = new ArrayList<PrismNativeEngine.EvaluationResult>();
    private final List<String> backendLog = new ArrayList<String>();
    private final Map<String, Object> marketData = new LinkedHashMap<String, Object>();

    public static void main(String[] args) throws Exception {
        PrismWebServer server = new PrismWebServer();
        server.start(8080);
    }

    public PrismWebServer() {
        scenarios.add(new PrismNativeEngine.EvaluationResult("Loading", "Pending", "Pending", "Pending", 0.0, 0.0, 0.0, 0.0, "PENDING", "NO_BREACH", 0.0, "ALLOW", "MONITOR", "V1", "INTRADAY", 1, 25000.0, 1000.0, 0.0, 0.0, 1000000.0, "Waiting for market input", "Waiting for live calculation."));
        scenarios.add(new PrismNativeEngine.EvaluationResult("Loading", "Pending", "Pending", "Pending", 0.0, 0.0, 0.0, 0.0, "PENDING", "NO_BREACH", 0.0, "ALLOW", "MONITOR", "V1", "INTRADAY", 1, 25000.0, 1000.0, 0.0, 0.0, 1000000.0, "Waiting for market input", "Waiting for live calculation."));
        scenarios.add(new PrismNativeEngine.EvaluationResult("Loading", "Pending", "Pending", "Pending", 0.0, 0.0, 0.0, 0.0, "PENDING", "NO_BREACH", 0.0, "ALLOW", "MONITOR", "V1", "INTRADAY", 1, 25000.0, 1000.0, 0.0, 0.0, 1000000.0, "Waiting for market input", "Waiting for live calculation."));
        scenarios.add(new PrismNativeEngine.EvaluationResult("Loading", "Pending", "Pending", "Pending", 0.0, 0.0, 0.0, 0.0, "PENDING", "NO_BREACH", 0.0, "ALLOW", "MONITOR", "V1", "INTRADAY", 1, 25000.0, 1000.0, 0.0, 0.0, 1000000.0, "Waiting for market input", "Waiting for live calculation."));
    }

    public void start(int port) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", new StaticHandler("src/web/index.html"));
        server.createContext("/api/scenarios", new ApiHandler());
        server.createContext("/api/market-data", new MarketDataHandler());
        server.createContext("/api/backend-log", new BackendLogHandler());
        server.createContext("/api/sql-view", new SqlViewHandler());
        server.createContext("/api/health", new HealthHandler());
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        System.out.println("PRISM dashboard launched at http://localhost:" + port);
    }

    private synchronized void refreshScenarios(String marketPayload) {
        try {
            oracleRepository.persistMarketSnapshot(marketPayload);
            appendBackendLog("[" + System.currentTimeMillis() + "] ORACLE :: market snapshot persisted");
        } catch (SQLException exception) {
            appendBackendLog("[" + System.currentTimeMillis() + "] ORACLE :: market snapshot persistence failed -> " + exception.getMessage());
        }

        List<PrismNativeEngine.EvaluationResult> evaluations = nativeEngine.evaluateAllScenarios(marketPayload);
        scenarios.clear();
        scenarios.addAll(evaluations);
        for (PrismNativeEngine.EvaluationResult result : evaluations) {
            appendBackendLog("[" + System.currentTimeMillis() + "] INTAKE :: " + result.getSegment() + " -> exposure=" + String.format("%.2f", result.getCurrentExposure()));
            appendBackendLog("[" + System.currentTimeMillis() + "] RULE :: " + result.getViolationStatus() + " / " + result.getViolationType() + " / penalty ₹" + String.format("%.2f", result.getPenaltyAmount()));
            appendBackendLog("[" + System.currentTimeMillis() + "] ACTION :: " + result.getActionRequired() + " | disable=" + result.getDisablementStatus());
            try {
                oracleRepository.persistScenario(result.getSegment(), result.getCurrentExposure(), result.getPenaltyAmount(), result.getDisablementStatus());
                appendBackendLog("[" + System.currentTimeMillis() + "] LEDGER :: penalty event persisted to Oracle-ready ledger");
            } catch (SQLException exception) {
                appendBackendLog("[" + System.currentTimeMillis() + "] LEDGER :: persistence skipped -> " + exception.getMessage());
            }
        }

        String latestSnapshot = oracleRepository.loadLatestMarketSnapshot();
        if (!latestSnapshot.isEmpty()) {
            marketData.put("oracleSnapshot", latestSnapshot);
        }
    }

    private synchronized void appendBackendLog(String entry) {
        backendLog.add(entry);
        if (backendLog.size() > 40) {
            backendLog.remove(0);
        }
    }

    private synchronized String buildScenarioJson() {
        StringBuilder builder = new StringBuilder();
        builder.append("{");
        builder.append("\"scenarios\":[");
        for (int i = 0; i < scenarios.size(); i++) {
            if (i > 0) {
                builder.append(",");
            }
            builder.append(scenarios.get(i).toJson());
        }
        builder.append("]");
        builder.append(",\"market\":");
        builder.append(marketData.containsKey("payload") ? "\"" + marketData.get("payload").toString().replace("\\", "\\\\").replace("\"", "\\\"") + "\"" : "null");
        builder.append("}");
        return builder.toString();
    }

    private class ApiHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            byte[] response = buildScenarioJson().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream stream = exchange.getResponseBody()) {
                stream.write(response);
            }
        }
    }

    private class BackendLogHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            StringBuilder builder = new StringBuilder();
            builder.append("{");
            builder.append("\"entries\":[");
            for (int i = 0; i < backendLog.size(); i++) {
                if (i > 0) {
                    builder.append(",");
                }
                builder.append("\"").append(backendLog.get(i).replace("\"", "\\\"")).append("\"");
            }
            builder.append("]}");
            byte[] response = builder.toString().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream stream = exchange.getResponseBody()) {
                stream.write(response);
            }
        }
    }

    private class MarketDataHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (!"POST".equals(exchange.getRequestMethod())) {
                byte[] response = "{\"status\":\"method-not-allowed\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(405, response.length);
                try (OutputStream stream = exchange.getResponseBody()) {
                    stream.write(response);
                }
                return;
            }

            byte[] body = readAllBytes(exchange.getRequestBody());
            String payload = new String(body, StandardCharsets.UTF_8);
            synchronized (PrismWebServer.this) {
                marketData.clear();
                marketData.put("payload", payload);
                refreshScenarios(payload);
            }
            appendBackendLog("[" + System.currentTimeMillis() + "] MARKET :: incoming market snapshot accepted");

            byte[] response = "{\"status\":\"accepted\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream stream = exchange.getResponseBody()) {
                stream.write(response);
            }
        }
    }

    private class SqlViewHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            try {
                String body = oracleRepository.getSqlViewJson();
                byte[] response = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, response.length);
                try (OutputStream stream = exchange.getResponseBody()) {
                    stream.write(response);
                }
            } catch (SQLException exception) {
                byte[] response = ("{\"error\":\"" + exception.getMessage().replace("\"", "\\\"") + "\"}").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(500, response.length);
                try (OutputStream stream = exchange.getResponseBody()) {
                    stream.write(response);
                }
            }
        }
    }

    private class HealthHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            byte[] response = "{\"status\":\"ok\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream stream = exchange.getResponseBody()) {
                stream.write(response);
            }
        }
    }

    private class StaticHandler implements HttpHandler {
        private final String filePath;

        private StaticHandler(String filePath) {
            this.filePath = filePath;
        }

        @Override
        public void handle(HttpExchange exchange) throws IOException {
            Path path = Paths.get(filePath);
            if (!Files.exists(path)) {
                byte[] response = "Not Found".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(404, response.length);
                try (OutputStream stream = exchange.getResponseBody()) {
                    stream.write(response);
                }
                return;
            }
            byte[] response = readAllBytes(Files.newInputStream(path));
            exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream stream = exchange.getResponseBody()) {
                stream.write(response);
            }
        }
    }

    private byte[] readAllBytes(InputStream inputStream) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int bytesRead;
        while ((bytesRead = inputStream.read(chunk)) != -1) {
            buffer.write(chunk, 0, bytesRead);
        }
        return buffer.toByteArray();
    }
}
