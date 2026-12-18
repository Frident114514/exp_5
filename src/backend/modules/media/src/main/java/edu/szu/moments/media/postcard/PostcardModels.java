package edu.szu.moments.media.postcard;

import java.time.LocalDate;
import java.util.List;

/** 记忆明信片的请求/响应模型（M03，第5周）。所有用户可见字段均由服务端校验。 */
public final class PostcardModels {
    private PostcardModels() {}

    /** 明信片列表项：只含真实字段与固定文案，不含提示词/分析/引擎信息。 */
    public record PostcardView(
        long id,
        String weekStartDate,
        String weekEndDate,
        String title,
        String body,
        int postCount,
        List<String> topTags,
        String backgroundUrl,
        String backgroundAttribution,
        boolean read,
        String createdAt
    ) {}

    /**
     * GET /postcards/latest：仅针对本次回顾周期（上一自然周）的明信片提醒。
     * 本周回顾卡 READY 且未读时 hasNew=true；其他请求正在生成时 generating=true、postcard=null；
     * 更早周次的未读卡不再触发提醒，只保留在历史列表。
     */
    public record LatestPostcardResponse(
        boolean hasNew,
        PostcardView postcard,
        boolean generating
    ) {}

    public record PostcardListResponse(List<PostcardView> items) {}

    public record MarkReadResponse(boolean read) {}

    /** 生成来源：全部来自本人上一自然周的真实公开动态。 */
    public record SourcePost(
        long id,
        String text,
        List<String> tags,
        java.time.Instant createdAt,
        List<String> mediaUrls
    ) {}

    /** 服务端校验通过的文案载荷。 */
    public record PostcardContent(String title, String body) {}

    /** 生成窗口：目标自然周（上一周，北京时间）。 */
    public record WeekWindow(LocalDate start, LocalDate end) {}
}
