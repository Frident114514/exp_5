package edu.szu.moments.posts;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Locale;

/**
 * 公开/管理列表过滤条件。
 * kind 与 aidStatus 由 M07 第三周新增：aidStatus 只在 kind=HELP 时生效，避免误筛缺人、失物和普通动态。
 * status 由 M07 第 4 周新增：统一的对外中文状态筛选（未解决 / 招募中 / 寻找中等），
 * 中文状态可推断 kind；内部枚举值需显式提供 kind。
 */
public record PostFilter(Instant from, Instant until, String tag, String keyword,
                         Long authorId, PostEntity.Kind kind, PostEntity.AidStatus aidStatus,
                         PostStatus status, int page, int pageSize) {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuu-MM-dd")
        .withResolverStyle(ResolverStyle.STRICT);

    /** 兼容旧调用方：不带分类条件。 */
    public static PostFilter parse(String from, String to, String tag, String keyword,
                                   Long authorId, int page, int pageSize) {
        return parse(from, to, tag, keyword, authorId, null, null, null, page, pageSize);
    }

    public static PostFilter parse(String from, String to, String tag, String keyword,
                                   Long authorId, String kind, String aidStatus,
                                   int page, int pageSize) {
        return parse(from, to, tag, keyword, authorId, kind, aidStatus, null, page, pageSize);
    }

    public static PostFilter parse(String from, String to, String tag, String keyword,
                                   Long authorId, String kind, String aidStatus, String status,
                                   int page, int pageSize) {
        if (page < 1 || pageSize < 1 || pageSize > 50
                || (long) (page - 1) * pageSize > Integer.MAX_VALUE) {
            throw PostFailure.invalid("分页参数超出范围");
        }
        if (authorId != null && authorId < 1) {
            throw PostFailure.invalid("作者 ID 必须为正整数");
        }
        LocalDate start = date(from);
        LocalDate end = date(to);
        if (start != null && end != null && start.isAfter(end)) {
            throw PostFailure.invalid("开始日期不能晚于结束日期");
        }
        tag = clean(tag, 20, "标签");
        keyword = clean(keyword, 100, "关键词");
        StatusFilter parsed = status(kind, status);
        PostEntity.Kind parsedKind = parsed.kind();
        PostEntity.AidStatus parsedStatus = aidStatus(aidStatus, parsedKind);
        if (parsed.status() != null && parsedKind == PostEntity.Kind.HELP) {
            PostEntity.AidStatus derived = parsed.status() == PostStatus.UNRESOLVED
                ? PostEntity.AidStatus.UNRESOLVED : PostEntity.AidStatus.RESOLVED;
            if (parsedStatus != null && parsedStatus != derived) {
                throw PostFailure.invalid("aidStatus 与 status 冲突");
            }
            parsedStatus = derived;
        }
        return new PostFilter(start == null ? null : start.atStartOfDay(ZONE).toInstant(),
            end == null ? null : end.plusDays(1).atStartOfDay(ZONE).toInstant(),
            tag, keyword, authorId, parsedKind, parsedStatus, parsed.status(), page, pageSize);
    }

    /** 解析后的类型与业务状态；中文状态可推断 kind，未提供 kind 时内部状态值无法消歧。 */
    public record StatusFilter(PostEntity.Kind kind, PostStatus status) {}

    public static StatusFilter status(String kind, String status) {
        PostEntity.Kind parsedKind = kind(kind);
        if (status == null || status.isBlank()) {
            return new StatusFilter(parsedKind, null);
        }
        PostStatus byLabel = PostStatus.fromLabel(status);
        if (byLabel != null && parsedKind == null) {
            parsedKind = byLabel.kind();
        }
        if (parsedKind == PostEntity.Kind.NORMAL) {
            throw PostFailure.invalid("普通动态没有互助状态");
        }
        return new StatusFilter(parsedKind, PostStatus.parse(status, parsedKind));
    }

    private static PostEntity.Kind kind(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return PostEntity.Kind.valueOf(value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException failure) {
            throw PostFailure.invalid("kind 须为 NORMAL、HELP、HELP_WANTED 或 LOST_FOUND");
        }
    }

    /** 只有 kind=HELP 时才应用求助状态，其余情况忽略，保证“未解决”筛选不误伤其他分类。 */
    private static PostEntity.AidStatus aidStatus(String value, PostEntity.Kind kind) {
        if (value == null || value.isBlank() || kind != PostEntity.Kind.HELP) {
            return null;
        }
        try {
            return PostEntity.AidStatus.valueOf(value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException failure) {
            throw PostFailure.invalid("aidStatus 须为 UNRESOLVED 或 RESOLVED");
        }
    }

    private static LocalDate date(String value) {
        if (value == null) {
            return null;
        }
        try {
            if (!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
                throw PostFailure.invalid("日期格式须为 YYYY-MM-DD");
            }
            LocalDate date = LocalDate.parse(value, DATE);
            if (date.getYear() < 1000 || date.getYear() > 9998) {
                throw PostFailure.invalid("日期超出支持范围");
            }
            return date;
        } catch (DateTimeParseException ex) {
            throw PostFailure.invalid("日期无效");
        }
    }

    private static String clean(String value, int max, String name) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String clean = value.strip();
        if (clean.codePointCount(0, clean.length()) > max) {
            throw PostFailure.invalid(name + "过长");
        }
        return clean;
    }
}
