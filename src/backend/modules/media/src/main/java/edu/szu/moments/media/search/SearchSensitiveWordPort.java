package edu.szu.moments.media.search;

/**
 * 热搜词敏感词检查端口（优先对接 M04 公共敏感词服务；独立运行时提供基础安全兜底实现）。
 */
public interface SearchSensitiveWordPort {
    static boolean baseline(String text) {
        return text != null && (text.contains("代写服务") || text.contains("外挂推广") || text.contains("刷单兼职"));
    }

    boolean containsSensitive(String text);
}
