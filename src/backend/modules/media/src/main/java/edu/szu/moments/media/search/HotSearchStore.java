package edu.szu.moments.media.search;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.szu.moments.media.MediaStorage;
import edu.szu.moments.media.search.SearchModels.BlockedHotTermItem;
import edu.szu.moments.media.search.SearchModels.HotSearchItem;
import edu.szu.moments.media.search.SearchModels.HotSearchResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 十大热搜词统计与防刷存储：
 * - 时间窗：按北京时间自然日滚动最近 N 天（默认 7 天）；
 * - 去重：按 (stat_date, user_id, normalized_term) 每日每用户每词仅计 1 次，且单用户每日最多贡献 30 个词；
 * - 隐私与合规：限制 2–20 字，剔除纯数字/纯标点，调用敏感词过滤与管理员屏蔽表；
 * - 兼容未合入 V8 迁移的主工程：若数据库存在 search_hot_records 则直接落库，否则优雅降级到 {storageDir}/.search/ 本地持久化。
 */
@Component
public class HotSearchStore {
    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");
    private static final Pattern PUNCTUATION_OR_DIGITS_ONLY = Pattern.compile("^[\\p{Punct}\\p{IsPunctuation}0-9\\s]+$");

    private final JdbcTemplate jdbc;
    private final MediaStorage storage;
    private final SearchProperties properties;
    private final SearchSensitiveWordPort sensitiveWordPort;
    private final ObjectMapper json;
    private final Clock clock;

    private final Object fileLock = new Object();
    private volatile Boolean dbTablesReady;

    public HotSearchStore(JdbcTemplate jdbc,
                          MediaStorage storage,
                          SearchProperties properties,
                          SearchSensitiveWordPort sensitiveWordPort,
                          ObjectMapper json,
                          @Qualifier("mediaClock") Clock clock) {
        this.jdbc = jdbc;
        this.storage = storage;
        this.properties = properties;
        this.sensitiveWordPort = sensitiveWordPort;
        this.json = json;
        this.clock = clock;
    }

    public String normalizeTerm(String rawTerm) {
        if (rawTerm == null || rawTerm.isBlank()) {
            return null;
        }
        String half = toHalfWidth(rawTerm)
            .replaceAll("\\s+", " ")
            .trim()
            .toLowerCase(Locale.ROOT);
        int len = half.codePointCount(0, half.length());
        if (len < 2 || len > 20) {
            return null;
        }
        if (PUNCTUATION_OR_DIGITS_ONLY.matcher(half).matches()) {
            return null;
        }
        return half;
    }

    public boolean recordSearch(long userId, String candidateTerm) {
        if (userId <= 0) {
            return false;
        }
        String normalized = normalizeTerm(candidateTerm);
        if (normalized == null || sensitiveWordPort.containsSensitive(normalized)) {
            return false;
        }
        String display = toHalfWidth(candidateTerm).replaceAll("\\s+", " ").trim();
        if (display.codePointCount(0, display.length()) > 20) {
            display = normalized;
        }
        Instant now = clock.instant();
        LocalDate statDate = LocalDate.now(clock.withZone(BEIJING));

        if (isDbTablesReady()) {
            return recordInDatabase(statDate, userId, normalized, display, now);
        }
        return recordInFile(statDate, userId, normalized, display, now);
    }

    public HotSearchResponse topHotSearches() {
        int windowDays = Math.max(1, properties.getHotWindowDays());
        int limit = Math.max(1, properties.getHotTopLimit());
        LocalDate endDate = LocalDate.now(clock.withZone(BEIJING));
        LocalDate startDate = endDate.minusDays(windowDays - 1L);
        Instant generatedAt = clock.instant();

        List<AggregatedTerm> rawRows = isDbTablesReady()
            ? queryFromDatabase(startDate, endDate)
            : queryFromFile(startDate, endDate);

        List<AggregatedTerm> filtered = rawRows.stream()
            .filter(r -> !sensitiveWordPort.containsSensitive(r.term()))
            .sorted(Comparator
                .comparingLong(AggregatedTerm::heatCount).reversed()
                .thenComparing(AggregatedTerm::lastSearchedAt, Comparator.reverseOrder())
                .thenComparing(AggregatedTerm::term))
            .limit(limit)
            .toList();

        List<HotSearchItem> items = new ArrayList<>(filtered.size());
        for (int i = 0; i < filtered.size(); i++) {
            AggregatedTerm row = filtered.get(i);
            items.add(new HotSearchItem(i + 1, row.displayTerm(), row.heatCount(), row.lastSearchedAt()));
        }
        return new HotSearchResponse(windowDays, startDate.toString(), endDate.toString(), generatedAt, items);
    }

    public String setBlocked(String term, boolean blocked, long adminId, String reason) {
        String normalized = normalizeTerm(term);
        if (normalized == null) {
            throw new IllegalArgumentException("热搜屏蔽词长度须在 2–20 个有效字符之间");
        }
        String cleanReason = reason == null ? "" : reason.trim();
        Instant now = clock.instant();
        if (isDbTablesReady()) {
            if (blocked) {
                jdbc.update("DELETE FROM search_hot_blocked_terms WHERE normalized_term = ?", normalized);
                jdbc.update(
                    "INSERT INTO search_hot_blocked_terms(normalized_term, reason, blocked_by, created_at) VALUES (?, ?, ?, ?)",
                    normalized,
                    cleanReason,
                    adminId,
                    Timestamp.from(now)
                );
            } else {
                jdbc.update("DELETE FROM search_hot_blocked_terms WHERE normalized_term = ?", normalized);
            }
            return normalized;
        }
        synchronized (fileLock) {
            FileSnapshot snap = loadSnapshot();
            if (blocked) {
                snap.blockedEntries.put(
                    normalized,
                    new FileBlockedEntry(normalized, cleanReason, adminId, now.toEpochMilli())
                );
            } else {
                snap.blockedEntries.remove(normalized);
            }
            saveSnapshot(snap);
            return normalized;
        }
    }

    public List<BlockedHotTermItem> listBlockedTerms() {
        if (isDbTablesReady()) {
            return jdbc.query(
                """
                SELECT normalized_term, reason, blocked_by, created_at
                FROM search_hot_blocked_terms
                ORDER BY created_at DESC, normalized_term ASC
                """,
                (rs, rowNum) -> {
                    String term = rs.getString("normalized_term");
                    String reason = rs.getString("reason");
                    long blockedBy = rs.getLong("blocked_by");
                    Timestamp ts = rs.getTimestamp("created_at");
                    Instant createdAt = ts != null ? ts.toInstant() : Instant.EPOCH;
                    return new BlockedHotTermItem(
                        term,
                        term,
                        reason == null ? "" : reason,
                        blockedBy,
                        createdAt
                    );
                }
            );
        }
        synchronized (fileLock) {
            FileSnapshot snap = loadSnapshot();
            return snap.blockedEntries.values().stream()
                .sorted(Comparator
                    .comparingLong(FileBlockedEntry::createdAtEpochMilli).reversed()
                    .thenComparing(FileBlockedEntry::normalizedTerm))
                .map(entry -> new BlockedHotTermItem(
                    entry.normalizedTerm(),
                    entry.normalizedTerm(),
                    entry.reason(),
                    entry.blockedBy(),
                    Instant.ofEpochMilli(entry.createdAtEpochMilli())
                ))
                .toList();
        }
    }

    private boolean recordInDatabase(LocalDate statDate, long userId, String normalized, String display, Instant now) {
        Integer blockedCount = jdbc.queryForObject(
            "SELECT COUNT(*) FROM search_hot_blocked_terms WHERE normalized_term = ?",
            Integer.class,
            normalized
        );
        if (blockedCount != null && blockedCount > 0) {
            return false;
        }
        Date sqlDate = Date.valueOf(statDate);
        Integer todayDistinct = jdbc.queryForObject(
            "SELECT COUNT(*) FROM search_hot_records WHERE stat_date = ? AND user_id = ?",
            Integer.class,
            sqlDate,
            userId
        );
        if (todayDistinct != null && todayDistinct >= properties.getHotMaxTermsPerUserPerDay()) {
            return false;
        }
        try {
            jdbc.update(
                "INSERT INTO search_hot_records(stat_date, user_id, normalized_term, display_term, created_at) VALUES (?, ?, ?, ?, ?)",
                sqlDate,
                userId,
                normalized,
                display,
                Timestamp.from(now)
            );
            return true;
        } catch (DuplicateKeyException dup) {
            // 同一用户同一自然日重复搜索同一词条，只计 1 次热度
            return false;
        }
    }

    private List<AggregatedTerm> queryFromDatabase(LocalDate startDate, LocalDate endDate) {
        String sql = """
            SELECT r.normalized_term,
                   MAX(r.display_term) AS display_term,
                   COUNT(*) AS heat_count,
                   MAX(r.created_at) AS last_searched_at
            FROM search_hot_records r
            WHERE r.stat_date >= ? AND r.stat_date <= ?
              AND NOT EXISTS (
                  SELECT 1 FROM search_hot_blocked_terms b WHERE b.normalized_term = r.normalized_term
              )
            GROUP BY r.normalized_term
            """;
        return jdbc.query(
            sql,
            (rs, rowNum) -> {
                Timestamp ts = rs.getTimestamp("last_searched_at");
                Instant last = ts != null ? ts.toInstant() : Instant.EPOCH;
                return new AggregatedTerm(
                    rs.getString("normalized_term"),
                    rs.getString("display_term"),
                    rs.getLong("heat_count"),
                    last
                );
            },
            Date.valueOf(startDate),
            Date.valueOf(endDate)
        );
    }

    private boolean recordInFile(LocalDate statDate, long userId, String normalized, String display, Instant now) {
        synchronized (fileLock) {
            FileSnapshot snap = loadSnapshot();
            if (snap.blockedEntries.containsKey(normalized)) {
                return false;
            }
            String day = statDate.toString();
            long userDayCount = snap.records.stream()
                .filter(r -> r.statDate.equals(day) && r.userId == userId)
                .count();
            boolean existsToday = snap.records.stream()
                .anyMatch(r -> r.statDate.equals(day) && r.userId == userId && r.normalizedTerm.equals(normalized));
            if (existsToday || userDayCount >= properties.getHotMaxTermsPerUserPerDay()) {
                return false;
            }
            snap.records.add(new FileRecord(day, userId, normalized, display, now.toEpochMilli()));
            saveSnapshot(snap);
            return true;
        }
    }

    private List<AggregatedTerm> queryFromFile(LocalDate startDate, LocalDate endDate) {
        synchronized (fileLock) {
            FileSnapshot snap = loadSnapshot();
            Map<String, List<FileRecord>> grouped = new HashMap<>();
            for (FileRecord rec : snap.records) {
                if (snap.blockedEntries.containsKey(rec.normalizedTerm)) {
                    continue;
                }
                LocalDate d = LocalDate.parse(rec.statDate);
                if (!d.isBefore(startDate) && !d.isAfter(endDate)) {
                    grouped.computeIfAbsent(rec.normalizedTerm, ignored -> new ArrayList<>()).add(rec);
                }
            }
            List<AggregatedTerm> result = new ArrayList<>();
            for (var entry : grouped.entrySet()) {
                List<FileRecord> list = entry.getValue();
                FileRecord latest = list.stream()
                    .max(Comparator.comparingLong(r -> r.createdAtEpochMilli))
                    .orElse(list.getFirst());
                result.add(new AggregatedTerm(
                    entry.getKey(),
                    latest.displayTerm,
                    list.size(),
                    Instant.ofEpochMilli(latest.createdAtEpochMilli)
                ));
            }
            return result;
        }
    }

    private Path snapshotFile() {
        return storage.rootDir().resolve(".search").resolve("hot-search.json");
    }

    private FileSnapshot loadSnapshot() {
        Path file = snapshotFile();
        FileSnapshot snap = new FileSnapshot();
        if (!Files.isRegularFile(file)) {
            return snap;
        }
        try {
            JsonNode root = json.readTree(Files.readString(file, StandardCharsets.UTF_8));
            for (JsonNode b : root.path("blockedEntries")) {
                String term = b.path("normalizedTerm").asText("");
                if (!term.isBlank()) {
                    snap.blockedEntries.put(term, new FileBlockedEntry(
                        term,
                        b.path("reason").asText(""),
                        b.path("blockedBy").asLong(0L),
                        b.path("createdAtEpochMilli").asLong(0L)
                    ));
                }
            }
            for (JsonNode b : root.path("blockedTerms")) {
                String term = b.asText("");
                if (!term.isBlank()) {
                    snap.blockedEntries.putIfAbsent(term, new FileBlockedEntry(term, "", 0L, 0L));
                }
            }
            for (JsonNode r : root.path("records")) {
                snap.records.add(new FileRecord(
                    r.path("statDate").asText(),
                    r.path("userId").asLong(),
                    r.path("normalizedTerm").asText(),
                    r.path("displayTerm").asText(),
                    r.path("createdAtEpochMilli").asLong()
                ));
            }
        } catch (Exception ignored) {
        }
        return snap;
    }

    private void saveSnapshot(FileSnapshot snap) {
        try {
            Path file = snapshotFile();
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling("hot-search.json.tmp");
            Map<String, Object> payload = Map.of(
                "blockedTerms", snap.blockedEntries.keySet(),
                "blockedEntries", snap.blockedEntries.values(),
                "records", snap.records
            );
            Files.writeString(tmp, json.writeValueAsString(payload), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception ignored) {
        }
    }

    private boolean isDbTablesReady() {
        Boolean cached = dbTablesReady;
        if (cached != null) {
            return cached;
        }
        boolean ready = Boolean.TRUE.equals(jdbc.execute((Connection conn) ->
            hasTable(conn, "search_hot_records") && hasTable(conn, "search_hot_blocked_terms")
        ));
        dbTablesReady = ready;
        return ready;
    }

    private static boolean hasTable(Connection conn, String tableName) {
        try {
            DatabaseMetaData meta = conn.getMetaData();
            String catalog = conn.getCatalog();
            String schema = conn.getSchema();
            for (String candidate : List.of(tableName, tableName.toUpperCase(Locale.ROOT))) {
                try (ResultSet rs = meta.getTables(catalog, schema, candidate, new String[] {"TABLE"})) {
                    if (rs.next()) {
                        return true;
                    }
                }
            }
            return false;
        } catch (Exception ex) {
            return false;
        }
    }

    private static String toHalfWidth(String input) {
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c == 12288) {
                sb.append(' ');
            } else if (c >= 65281 && c <= 65374) {
                sb.append((char) (c - 65248));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private record AggregatedTerm(String term, String displayTerm, long heatCount, Instant lastSearchedAt) {}

    private static final class FileSnapshot {
        final Map<String, FileBlockedEntry> blockedEntries = new TreeMap<>();
        final List<FileRecord> records = new ArrayList<>();
    }

    private record FileBlockedEntry(
        String normalizedTerm,
        String reason,
        long blockedBy,
        long createdAtEpochMilli
    ) {}

    private record FileRecord(
        String statDate,
        long userId,
        String normalizedTerm,
        String displayTerm,
        long createdAtEpochMilli
    ) {}
}
