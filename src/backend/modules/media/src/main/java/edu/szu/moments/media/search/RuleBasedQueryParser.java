package edu.szu.moments.media.search;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import edu.szu.moments.media.search.SearchModels.ContentFilterType;
import edu.szu.moments.media.search.SearchModels.ParsedSearchIntent;
import edu.szu.moments.media.search.SearchModels.TargetType;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * 本地规则/关键词解析器：在未配置模型密钥、模型超时或额度用尽时自动兜底。
 */
@Component
public class RuleBasedQueryParser {
    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");
    private static final Pattern TAG_PATTERN = Pattern.compile("#([^\\s#]{1,20})");
    private static final Pattern DATE_PATTERN = Pattern.compile("\\b([0-9]{4}-[0-9]{2}-[0-9]{2})\\b");
    private static final List<String> FILLER_PHRASES = List.of(
        "能不能看到啊", "有没有看到", "能不能看到", "帮我找一下", "帮我搜一下", "请帮我找",
        "我想找一下", "帮我查一下", "想看一下", "帮我找", "帮我搜", "搜索一下", "查一下",
        "找一下", "我想看", "想看", "有没有", "相关的", "关于", "发布的", "发过的",
        "的短视频", "短视频", "的视频", "视频", "的图片", "图片", "的照片", "照片",
        "的图文", "图文", "纯文字", "的动态", "动态", "帖子", "最近7天", "最近七天",
        "近7天", "近七天", "最近一周", "这周", "本周", "上周", "昨天", "今天",
        "谢谢大家了", "谢谢大家", "谢谢", "看看", "一下", "的", "啊", "呢", "吗", "吧"
    );

    private final Clock clock;

    public RuleBasedQueryParser(@Qualifier("mediaClock") Clock clock) {
        this.clock = clock;
    }

    public ParsedSearchIntent parse(String rawQuery,
                                    List<TargetType> requestedTargets,
                                    ContentFilterType requestedContentType) {
        String text = rawQuery == null ? "" : rawQuery.trim();
        LocalDate today = LocalDate.now(clock.withZone(BEIJING));

        String tag = extractTag(text);
        List<String> explicitDates = extractDates(text);
        String dateFrom = null;
        String dateTo = null;
        if (!explicitDates.isEmpty()) {
            dateFrom = explicitDates.getFirst();
            dateTo = explicitDates.size() > 1 ? explicitDates.get(1) : explicitDates.getFirst();
        } else if (containsAny(text, "最近7天", "最近七天", "近7天", "近七天", "最近一周", "这周", "本周")) {
            dateFrom = today.minusDays(6).toString();
            dateTo = today.toString();
        } else if (text.contains("上周")) {
            dateFrom = today.minusDays(13).toString();
            dateTo = today.minusDays(7).toString();
        } else if (text.contains("昨天")) {
            LocalDate y = today.minusDays(1);
            dateFrom = y.toString();
            dateTo = y.toString();
        } else if (text.contains("今天")) {
            dateFrom = today.toString();
            dateTo = today.toString();
        }

        ContentFilterType contentType = requestedContentType != null && requestedContentType != ContentFilterType.ALL
            ? requestedContentType
            : detectContentType(text);

        List<TargetType> targetTypes = resolveTargetTypes(text, requestedTargets);
        String keyword = extractKeyword(text);
        String hotTerm = buildHotTerm(keyword, tag, text);

        StringBuilder summary = new StringBuilder("普通关键词检索");
        if (keyword != null) {
            summary.append("：").append(keyword);
        }
        if (tag != null) {
            summary.append(" #").append(tag);
        }
        if (contentType == ContentFilterType.VIDEO) {
            summary.append("（仅看视频）");
        } else if (contentType == ContentFilterType.IMAGE) {
            summary.append("（仅看图片）");
        } else if (contentType == ContentFilterType.TEXT) {
            summary.append("（仅看纯文字）");
        }

        return new ParsedSearchIntent(
            keyword,
            tag,
            dateFrom,
            dateTo,
            contentType,
            targetTypes,
            hotTerm,
            summary.toString()
        );
    }

    private static String extractTag(String text) {
        Matcher m = TAG_PATTERN.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    private static List<String> extractDates(String text) {
        List<String> dates = new ArrayList<>();
        Matcher m = DATE_PATTERN.matcher(text);
        while (m.find() && dates.size() < 2) {
            dates.add(m.group(1));
        }
        return dates;
    }

    private static ContentFilterType detectContentType(String text) {
        String lower = text.toLowerCase();
        if (containsAny(lower, "短视频", "视频", "vlog", "mp4")) {
            return ContentFilterType.VIDEO;
        }
        if (containsAny(lower, "图片", "照片", "图文", "摄影", "封面图")) {
            return ContentFilterType.IMAGE;
        }
        if (lower.contains("纯文字")) {
            return ContentFilterType.TEXT;
        }
        return ContentFilterType.ALL;
    }

    private static List<TargetType> resolveTargetTypes(String text, List<TargetType> requested) {
        if (requested != null && !requested.isEmpty()) {
            return List.copyOf(new LinkedHashSet<>(requested));
        }
        Set<TargetType> detected = new LinkedHashSet<>();
        detected.add(TargetType.POST);
        if (containsAny(text, "菜品", "食堂", "窗口", "饭", "面", "吃")) {
            detected.add(TargetType.DISH);
        }
        if (containsAny(text, "老师", "教授", "讲师", "课程", "课")) {
            detected.add(TargetType.TEACHER);
        }
        return List.copyOf(detected);
    }

    private static String extractKeyword(String text) {
        String cleaned = TAG_PATTERN.matcher(text).replaceAll(" ");
        cleaned = DATE_PATTERN.matcher(cleaned).replaceAll(" ");
        for (String filler : FILLER_PHRASES) {
            cleaned = cleaned.replace(filler, " ");
        }
        cleaned = cleaned.replaceAll("[\\p{Punct}，。！？、；：“”‘’（）【】]+", " ")
            .replaceAll("\\s+", " ")
            .trim();
        if (cleaned.isEmpty()) {
            return null;
        }
        if (cleaned.codePointCount(0, cleaned.length()) > 100) {
            int end = cleaned.offsetByCodePoints(0, 100);
            cleaned = cleaned.substring(0, end).trim();
        }
        return cleaned.isEmpty() ? null : cleaned;
    }

    private static String buildHotTerm(String keyword, String tag, String rawText) {
        String candidate = keyword != null ? keyword : (tag != null ? tag : rawText);
        if (candidate == null) {
            return null;
        }
        String normalized = candidate.replaceAll("\\s+", " ").trim();
        if (normalized.codePointCount(0, normalized.length()) > 20) {
            int end = normalized.offsetByCodePoints(0, 20);
            normalized = normalized.substring(0, end).trim();
        }
        return normalized.isEmpty() ? null : normalized;
    }

    private static boolean containsAny(String text, String... terms) {
        for (String term : terms) {
            if (text.contains(term)) {
                return true;
            }
        }
        return false;
    }
}
