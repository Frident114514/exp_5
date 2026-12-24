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
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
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
    private static final Pattern PHONE_LIKE = Pattern.compile(".*(?:1[3-9]\\d{9}|\\d{7,}).*");
    private static final Pattern EMAIL_LIKE = Pattern.compile(".*[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}.*");
    private static final Pattern REPEATED_SINGLE_CHAR = Pattern.compile("^(.)\\1+$");
    private static final Set<String> MEANINGLESS_TERMS = Set.of(
        "哈哈", "哈哈哈", "哈哈哈哈", "呵呵", "嘿嘿", "嘻嘻", "测试", "测试测试",
        "test", "testing", "asdf", "qwer", "null", "undefined", "none", "无", "没有", "不知道", "随便", "看看"
    );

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

    public boolean containsPrivacyInfo(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        String half = toHalfWidth(raw).trim();
        return PHONE_LIKE.matcher(half).matches() || EMAIL_LIKE.matcher(half).matches();
    }

    public boolean isPublicHotTermAllowed(String normalized) {
        if (normalized == null || normalized.isBlank()) {
            return false;
        }
        if (PHONE_LIKE.matcher(normalized).matches() || EMAIL_LIKE.matcher(normalized).matches()) {
            return false;
        }
        if (REPEATED_SINGLE_CHAR.matcher(normalized).matches() || MEANINGLESS_TERMS.contains(normalized)) {
            return false;
        }
        return !sensitiveWordPort.containsSensitive(normalized);
    }

    public boolean recordSearch(long userId, String candidateTerm) {
        if (userId <= 0) {
            return false;
        }
        String normalized = normalizeTerm(candidateTerm);
        if (!isPublicHotTermAllowed(normalized)) {
            return false;
        }
        String display = toHalfWidth(candidateTerm).replaceAll("\\s+", " ").trim();
        if (display.codePointCount(0, display.length()) > 20) {
            display = normalized;
        }
        Instant now = clock.instant();
        LocalDate statDate = LocalDate.now(clock.withZone(BEIJING));
        LocalDate weekStart = statDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate weekEnd = weekStart.plusDays(6);

        if (isDbTablesReady()) {
            return recordInDatabase(statDate, weekStart, weekEnd, userId, normalized, display, now);
        }
        return recordInFile(statDate, weekStart, weekEnd, userId, normalized, display, now);
    }

    public HotSearchResponse topHotSearches() {
        int limit = Math.max(1, properties.getHotTopLimit());
        LocalDate today = LocalDate.now(clock.withZone(BEIJING));
        LocalDate weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate weekEnd = weekStart.plusDays(6);
        int windowDays = (int) ChronoUnit.DAYS.between(weekStart, weekEnd) + 1;
        Instant generatedAt = clock.instant();

        List<AggregatedTerm> rawRows = isDbTablesReady()
            ? queryFromDatabase(weekStart, weekEnd)
            : queryFromFile(weekStart, weekEnd);

        var demo = edu.szu.moments.posts.RankingDemo.current(today);
        if (!demo.searches().isEmpty()) {
            var blocked = listBlockedTerms().stream().map(BlockedHotTermItem::normalizedTerm).toList();
            var combined = new HashMap<String, AggregatedTerm>();
            rawRows.forEach(row -> combined.put(row.term(), row));
            demo.searches().forEach((term, count) -> {
                if (!term.equals(normalizeTerm(term)) || blocked.contains(term)) return;
                combined.merge(term, new AggregatedTerm(term, term, count, weekStart.atStartOfDay(BEIJING).toInstant()),
                    (actual, extra) -> new AggregatedTerm(term, actual.displayTerm(),
                        Math.max(actual.heatCount(), extra.heatCount()), actual.lastSearchedAt()));
            });
            rawRows = new ArrayList<>(combined.values());
        }

        List<AggregatedTerm> filtered = rawRows.stream()
            .filter(r -> isPublicHotTermAllowed(r.term()))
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
        return new HotSearchResponse(windowDays, weekStart.toString(), weekEnd.toString(), generatedAt, items);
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

    private boolean recordInDatabase(LocalDate statDate, LocalDate weekStart, LocalDate weekEnd,
                                     long userId, String normalized, String display, Instant now) {
        Integer blockedCount = jdbc.queryForObject(
            "SELECT COUNT(*) FROM search_hot_blocked_terms WHERE normalized_term = ?",
            Integer.class,
            normalized
        );
        if (blockedCount != null && blockedCount > 0) {
            return false;
        }
        Integer existsThisWeek = jdbc.queryForObject(
            "SELECT COUNT(*) FROM search_hot_records WHERE stat_date >= ? AND stat_date <= ? AND user_id = ? AND normalized_term = ?",
            Integer.class,
            Date.valueOf(weekStart),
            Date.valueOf(weekEnd),
            userId,
            normalized
        );
        if (existsThisWeek != null && existsThisWeek > 0) {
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
            // 同一用户同一自然周重复搜索同一词条，只计 1 次热度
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

    private boolean recordInFile(LocalDate statDate, LocalDate weekStart, LocalDate weekEnd,
                                 long userId, String normalized, String display, Instant now) {
        synchronized (fileLock) {
            FileSnapshot snap = loadSnapshot();
            if (snap.blockedEntries.containsKey(normalized)) {
                return false;
            }
            String day = statDate.toString();
            long userDayCount = snap.records.stream()
                .filter(r -> r.statDate.equals(day) && r.userId == userId)
                .count();
            boolean existsThisWeek = snap.records.stream().anyMatch(r -> {
                if (r.userId != userId || !r.normalizedTerm.equals(normalized)) {
                    return false;
                }
                LocalDate d = LocalDate.parse(r.statDate);
                return !d.isBefore(weekStart) && !d.isAfter(weekEnd);
            });
            if (existsThisWeek || userDayCount >= properties.getHotMaxTermsPerUserPerDay()) {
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
