package com.nse.prism;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class PrismOracleRepository {
    private static final String STORAGE_DIR = "out";
    private static final String DB_FILE = STORAGE_DIR + "/prism.db";
    private static final String SCHEMA_FILE = "sql/prism_schema.sql";
    private static final String LEDGER_STORE = STORAGE_DIR + "/oracle_penalty_events.log";

    private final String url;
    private final String user;
    private final String password;
    private final List<String> sqlActivity = new ArrayList<String>();

    public PrismOracleRepository(String url, String user, String password) {
        this.url = url;
        this.user = user;
        this.password = password;
        initializeDatabase();
    }

    public synchronized List<String> getSqlActivity() {
        return new ArrayList<String>(sqlActivity);
    }

    public synchronized List<String> getRecentLedgerEntries() {
        try {
            if (!Files.exists(Paths.get(LEDGER_STORE))) {
                return new ArrayList<String>();
            }
            List<String> lines = Files.readAllLines(Paths.get(LEDGER_STORE), StandardCharsets.UTF_8);
            List<String> recent = new ArrayList<String>();
            int start = Math.max(0, lines.size() - 80);
            for (int i = start; i < lines.size(); i++) {
                String line = lines.get(i).trim();
                if (!line.isEmpty()) {
                    recent.add(line);
                }
            }
            return recent;
        } catch (IOException exception) {
            return new ArrayList<String>();
        }
    }

    public synchronized void persistScenario(String name, double utilization, double penalty, String action) throws SQLException {
        String sql = "INSERT INTO penalty_event (member_id, violation_type, penalty_amount, created_at) VALUES (?, ?, ?, CURRENT_TIMESTAMP)";
        recordSql("WRITE", sql, "penalty_event", "LOCAL_UI", penalty);
        try (Connection connection = openConnection()) {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, "LOCAL_UI");
                statement.setString(2, name + "::" + action);
                statement.setDouble(3, penalty);
                statement.executeUpdate();
            }
        } catch (SQLException exception) {
            recordSqlFailure("WRITE", sql, exception.getMessage());
            throw exception;
        }
    }

    public synchronized void persistMarketSnapshot(String payload) throws SQLException {
        String sql = "INSERT INTO market_snapshot (payload, created_at) VALUES (?, CURRENT_TIMESTAMP)";
        recordSql("WRITE", sql, "market_snapshot", payload, 0.0);
        try (Connection connection = openConnection()) {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, payload);
                statement.executeUpdate();
            }
            persistObservations(connection, payload);
        } catch (SQLException exception) {
            recordSqlFailure("WRITE", sql, exception.getMessage());
            throw exception;
        }
    }

    public synchronized String loadLatestMarketSnapshot() {
        String sql = "SELECT payload FROM market_snapshot ORDER BY rowid DESC LIMIT 1";
        recordSql("READ", sql, "market_snapshot", "latest", 0.0);
        try (Connection connection = openConnection();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultSet = statement.executeQuery()) {
            if (resultSet.next()) {
                return resultSet.getString(1);
            }
        } catch (SQLException exception) {
            recordSqlFailure("READ", sql, exception.getMessage());
        }
        return "";
    }

    public synchronized String getSqlViewJson() throws SQLException {
        StringBuilder builder = new StringBuilder();
        builder.append("{");
        builder.append("\"snapshots\":[");
        String snapshotSql = "SELECT market_snapshot_id, payload, created_at FROM market_snapshot ORDER BY market_snapshot_id DESC LIMIT 5";
        try (Connection connection = openConnection();
             PreparedStatement statement = connection.prepareStatement(snapshotSql);
             ResultSet resultSet = statement.executeQuery()) {
            boolean first = true;
            while (resultSet.next()) {
                if (!first) {
                    builder.append(",");
                }
                first = false;
                builder.append("{\"id\":").append(resultSet.getInt(1))
                        .append(",\"payload\":\"").append(escapeJson(resultSet.getString(2))).append("\"")
                        .append(",\"created_at\":\"").append(escapeJson(resultSet.getString(3))).append("\"")
                        .append("}");
            }
        }
        builder.append("],\"observations\":[");
        String observationSql = "SELECT observation_id, observed_at, symbol, price, source FROM market_observation ORDER BY observation_id DESC LIMIT 10";
        try (Connection connection = openConnection();
             PreparedStatement statement = connection.prepareStatement(observationSql);
             ResultSet resultSet = statement.executeQuery()) {
            boolean first = true;
            while (resultSet.next()) {
                if (!first) {
                    builder.append(",");
                }
                first = false;
                builder.append("{\"id\":").append(resultSet.getInt(1))
                        .append(",\"observed_at\":\"").append(escapeJson(resultSet.getString(2))).append("\"")
                        .append(",\"symbol\":\"").append(escapeJson(resultSet.getString(3))).append("\"")
                        .append(",\"price\":").append(resultSet.getDouble(4))
                        .append(",\"source\":\"").append(escapeJson(resultSet.getString(5))).append("\"")
                        .append("}");
            }
        }
        builder.append("]}");
        return builder.toString();
    }

    private void initializeDatabase() {
        try {
            Files.createDirectories(Paths.get(STORAGE_DIR));
            try (Connection connection = openConnection()) {
                String schema = new String(Files.readAllBytes(Paths.get(SCHEMA_FILE)), StandardCharsets.UTF_8);
                for (String statementText : schema.split(";")) {
                    String trimmed = statementText.trim();
                    if (!trimmed.isEmpty()) {
                        try (Statement statement = connection.createStatement()) {
                            statement.execute(trimmed);
                        }
                    }
                }
                recordSql("BOOT", "schema initialized", "db", "", 0.0);
            } catch (IOException | SQLException exception) {
                throw new RuntimeException("Unable to initialize Prism SQL database", exception);
            }
        } catch (IOException exception) {
            throw new RuntimeException("Unable to create db directory", exception);
        }
    }

    private Connection openConnection() throws SQLException {
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException exception) {
            throw new SQLException("SQLite JDBC driver not available", exception);
        }
        String effectiveUrl = url;
        if (effectiveUrl == null || effectiveUrl.isEmpty()) {
            effectiveUrl = "jdbc:sqlite:" + Paths.get(DB_FILE).toAbsolutePath();
        }
        return DriverManager.getConnection(effectiveUrl, user, password);
    }

    private void persistObservations(Connection connection, String payload) throws SQLException {
        String observedAt = extractString(payload, "timestamp", Instant.now().toString());
        Map<String, Double> observations = new LinkedHashMap<String, Double>();
        Double nifty = extractDouble(payload, "nifty");
        if (nifty != null) {
            observations.put("^NSEI", nifty);
        }
        Matcher matcher = Pattern.compile("\"symbols\"\\s*:\\s*\\{(.*?)\\}").matcher(payload);
        if (matcher.find()) {
            Matcher symbolMatcher = Pattern.compile("\"([^\"]+)\"\\s*:\\s*([-+]?\\d+(?:\\.\\d+)?)").matcher(matcher.group(1));
            while (symbolMatcher.find()) {
                observations.put(symbolMatcher.group(1), Double.parseDouble(symbolMatcher.group(2)));
            }
        }

        String sql = "INSERT INTO market_observation (observed_at, symbol, price, source) VALUES (?, ?, ?, 'live_feed')";
        for (Map.Entry<String, Double> entry : observations.entrySet()) {
            recordSql("WRITE", sql, "market_observation", entry.getKey() + "=" + entry.getValue(), entry.getValue());
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, observedAt);
                statement.setString(2, entry.getKey());
                statement.setDouble(3, entry.getValue());
                statement.executeUpdate();
            }
        }
    }

    private String extractString(String payload, String key, String fallback) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"([^\"]*)\"").matcher(payload);
        if (matcher.find()) {
            return matcher.group(1);
        }
        return fallback;
    }

    private Double extractDouble(String payload, String key) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*([-+]?\\d+(?:\\.\\d+)?)").matcher(payload);
        if (matcher.find()) {
            return Double.parseDouble(matcher.group(1));
        }
        return null;
    }

    private synchronized void recordSql(String operation, String sql, String target, String payload, double penalty) {
        String entry = "[" + Instant.now() + "] SQL " + operation + " :: " + target + " :: " + sql + " :: payload=" + shorten(payload) + " :: penalty=" + penalty;
        sqlActivity.add(entry);
        if (sqlActivity.size() > 50) {
            sqlActivity.remove(0);
        }
        appendLedgerEntry(entry);
    }

    private synchronized void recordSqlFailure(String operation, String sql, String error) {
        String entry = "[" + Instant.now() + "] SQL " + operation + " FAILED :: " + sql + " :: error=" + error;
        sqlActivity.add(entry);
        if (sqlActivity.size() > 50) {
            sqlActivity.remove(0);
        }
        appendLedgerEntry(entry);
    }

    private void appendLedgerEntry(String entry) {
        ensureDirectory();
        try {
            Files.write(
                    Paths.get(LEDGER_STORE),
                    (entry + System.lineSeparator()).getBytes(StandardCharsets.UTF_8),
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.APPEND
            );
        } catch (IOException exception) {
            throw new RuntimeException("Unable to append SQL ledger entry", exception);
        }
    }

    private String shorten(String value) {
        if (value == null) {
            return "";
        }
        String normalized = value.replace("\n", " ").replace("\r", " ");
        if (normalized.length() <= 120) {
            return normalized;
        }
        return normalized.substring(0, 117) + "...";
    }

    private String escapeJson(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private void ensureDirectory() {
        try {
            Files.createDirectories(Paths.get(STORAGE_DIR));
        } catch (IOException exception) {
            throw new RuntimeException("Unable to create SQL storage directory", exception);
        }
    }
}
