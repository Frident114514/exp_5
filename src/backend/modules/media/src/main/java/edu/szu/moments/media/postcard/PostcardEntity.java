package edu.szu.moments.media.postcard;

import java.time.Instant;
import java.time.LocalDate;

import jakarta.persistence.*;

/** 记忆明信片持久化实体。一个用户一个自然周只有一张（幂等由唯一键 + 服务层保证）。 */
@Entity(name = "MemoryPostcard")
@Table(name = "memory_postcards")
public class PostcardEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private long userId;

    @Column(name = "week_start", nullable = false)
    private LocalDate weekStart;

    @Column(name = "week_end", nullable = false)
    private LocalDate weekEnd;

    @Column(nullable = false, length = 64)
    private String title;

    @Column(nullable = false, length = 2000)
    private String body;

    @Column(name = "post_count", nullable = false)
    private int postCount;

    @Column(name = "top_tags", length = 255)
    private String topTags;

    @Column(name = "background_url", length = 512)
    private String backgroundUrl;

    @Column(name = "source_post_ids", length = 1024)
    private String sourcePostIds;

    @Column(nullable = false, length = 16)
    private String status;

    @Column(name = "read_at")
    private Instant readAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PostcardEntity() {}

    public PostcardEntity(long userId, LocalDate weekStart, LocalDate weekEnd, Instant now) {
        this.userId = userId;
        this.weekStart = weekStart;
        this.weekEnd = weekEnd;
        // 占位文案（非空），生成完成后由 complete() 覆盖；保证中间状态不写 NULL。
        this.title = "这一周的校园";
        this.body = "";
        this.postCount = 0;
        this.status = "GENERATING";
        this.createdAt = now;
        this.updatedAt = now;
    }

    public Long getId() { return id; }
    public long getUserId() { return userId; }
    public LocalDate getWeekStart() { return weekStart; }
    public LocalDate getWeekEnd() { return weekEnd; }
    public String getTitle() { return title; }
    public String getBody() { return body; }
    public int getPostCount() { return postCount; }
    public String getTopTags() { return topTags; }
    public String getBackgroundUrl() { return backgroundUrl; }
    public String getSourcePostIds() { return sourcePostIds; }
    public String getStatus() { return status; }
    public Instant getReadAt() { return readAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    public void complete(String title, String body, int postCount, String topTags,
                         String backgroundUrl, String sourcePostIds, Instant now) {
        this.title = title;
        this.body = body;
        this.postCount = postCount;
        this.topTags = topTags;
        this.backgroundUrl = backgroundUrl;
        this.sourcePostIds = sourcePostIds;
        this.status = "READY";
        this.updatedAt = now;
    }

    public void markEmpty(int postCount, Instant now) {
        this.postCount = postCount;
        this.status = "EMPTY";
        this.updatedAt = now;
    }

    public void markRead(Instant now) {
        this.readAt = now;
        this.updatedAt = now;
    }

    /** 依据动态被删除而失效：清空来源与快照，回到 GENERATING 以便下次按真实数据重算。 */
    public void invalidateAfterSourceDeletion(Instant now) {
        this.sourcePostIds = null;
        // 保留非空占位文案，满足 title/body NOT NULL；READY/EMPTY 会由重算覆盖。
        this.title = "这一周的校园";
        this.body = "";
        this.topTags = null;
        this.postCount = 0;
        this.status = "GENERATING";
        // 已读状态保留：内容重算不应让已关闭的明信片再次弹窗提醒。
        this.updatedAt = now;
    }
}
