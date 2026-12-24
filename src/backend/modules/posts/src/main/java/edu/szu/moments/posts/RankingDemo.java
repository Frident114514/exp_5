package edu.szu.moments.posts;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

/** Optional, week-scoped display data. Never turns sample votes into activity by real users. */
public record RankingDemo(Map<Long, Integer> dishes, Map<String, Integer> searches) {
    public static final int VOTES = 10;
    public static final RankingDemo OFF = new RankingDemo(Map.of(), Map.of());

    public static RankingDemo current(LocalDate today) {
        return read(Path.of("private", "ranking-demo.properties"), today);
    }

    public static RankingDemo read(Path file, LocalDate today) {
        if (!Files.isRegularFile(file)) return OFF;
        try (var reader = Files.newBufferedReader(file)) {
            var data = new Properties();
            data.load(reader);
            LocalDate start = LocalDate.parse(data.getProperty("week", ""));
            if (start.getDayOfWeek().getValue() != 1 || today.isBefore(start) || !today.isBefore(start.plusWeeks(1))) return OFF;
            var dishes = new HashMap<Long, Integer>();
            var searches = new HashMap<String, Integer>();
            for (var key : data.stringPropertyNames()) {
                if (key.startsWith("dish.") && today.withDayOfMonth(1).toString().equals(data.getProperty("month"))) {
                    int score = Integer.parseInt(data.getProperty(key));
                    if (score == 2 || score == 4) dishes.put(Long.parseLong(key.substring(5)), score);
                } else if (key.startsWith("hot.")) {
                    int count = Integer.parseInt(data.getProperty(key));
                    if (count > 0 && count < 1000) searches.put(key.substring(4), count);
                }
            }
            return new RankingDemo(Map.copyOf(dishes), Map.copyOf(searches));
        } catch (IOException | IllegalArgumentException | java.time.DateTimeException invalid) {
            return OFF;
        }
    }
}
