package edu.szu.moments.media.search;

/**
 * 热搜词敏感词检查端口（优先对接 M04 公共敏感词服务；独立运行时提供基础安全兜底实现）。
 */
public interface SearchSensitiveWordPort {
    boolean containsSensitive(String text);
}
