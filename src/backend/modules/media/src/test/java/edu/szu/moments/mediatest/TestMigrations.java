package edu.szu.moments.mediatest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** 测试直接加载主工程正式迁移 V16，确保测的就是实际部署 SQL，而不是候选副本。 */
final class TestMigrations {
    private TestMigrations() {}

    static final String POSTCARD_FORMAL_RELATIVE = "src/backend/src/main/resources/db/migration/V16__memory_postcards.sql";

    static Path postcardFormalPath() {
        List<Path> candidates = List.of(
            Path.of("../../src/main/resources/db/migration/V16__memory_postcards.sql"),
            Path.of(POSTCARD_FORMAL_RELATIVE),
            Path.of("src/main/resources/db/migration/V16__memory_postcards.sql")
        );
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                return candidate.toAbsolutePath().normalize();
            }
        }
        throw new IllegalStateException("找不到正式迁移 V16__memory_postcards.sql，已检查: " + candidates);
    }

    static void copyPostcardFormal(Path target, boolean stripMySqlCollationForH2) throws IOException {
        String sql = Files.readString(postcardFormalPath(), StandardCharsets.UTF_8);
        if (stripMySqlCollationForH2) {
            sql = sql.replace("COLLATE=utf8mb4_0900_bin", "")
                     .replace("COLLATE utf8mb4_0900_bin", "");
        }
        Files.writeString(target, sql, StandardCharsets.UTF_8);
        target.toFile().deleteOnExit();
        target.getParent().toFile().deleteOnExit();
    }
}
