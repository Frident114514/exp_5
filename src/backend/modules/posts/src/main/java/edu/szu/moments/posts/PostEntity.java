package edu.szu.moments.posts;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;

import jakarta.persistence.*;

@Entity(name = "MomentPost")
@Table(name = "posts")
public class PostEntity {
    public enum Status { ACTIVE, DELETED }

    /** 动态分类；默认 NORMAL，互助类由 M07 写入并用于公开列表筛选。 */
    public enum Kind { NORMAL, HELP, HELP_WANTED, LOST_FOUND }

    /** 求助状态镜像列；仅 kind=HELP 使用，缺人/失物以 appointments.business_status 为准。 */
    public enum AidStatus { UNRESOLVED, RESOLVED }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "author_id", nullable = false)
    private long authorId;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String text;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16, columnDefinition = "varchar(16) default 'NORMAL'")
    private Kind kind;

    @Enumerated(EnumType.STRING)
    @Column(name = "aid_status", length = 16)
    private AidStatus aidStatus;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @ManyToMany
    @JoinTable(name = "post_tags",
        joinColumns = @JoinColumn(name = "post_id"),
        inverseJoinColumns = @JoinColumn(name = "tag_id"))
    private Set<TagEntity> tags = new LinkedHashSet<>();

    protected PostEntity() {}

    PostEntity(long authorId, String text, Instant now) {
        this(authorId, text, Kind.NORMAL, now);
    }

    PostEntity(long authorId, String text, Kind kind, Instant now) {
        this.authorId = authorId;
        this.text = text;
        this.status = Status.ACTIVE;
        this.kind = kind == null ? Kind.NORMAL : kind;
        this.aidStatus = this.kind == Kind.HELP ? AidStatus.UNRESOLVED : null;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public Long getId() { return id; }
    public long getAuthorId() { return authorId; }
    public String getText() { return text; }
    public Status getStatus() { return status; }
    public Kind getKind() { return kind; }
    public AidStatus getAidStatus() { return aidStatus; }

    /** 仅由 M07 互助模块在求助状态变更时调用，与状态写入同事务。 */
    public void setAidStatus(AidStatus aidStatus, Instant now) {
        this.aidStatus = aidStatus;
        this.updatedAt = now;
    }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    void edit(String text, Set<TagEntity> tags, Instant now) {
        this.text = text;
        if (tags != null) {
            this.tags.clear();
            this.tags.addAll(tags);
        }
        this.updatedAt = now;
    }

    void delete(Instant now) {
        this.status = Status.DELETED;
        this.updatedAt = now;
    }
}

