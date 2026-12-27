package edu.szu.moments.posts;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** M07 第三周：kind / aidStatus 过滤器语义，重点验证“未解决”不误伤其他分类。 */
class PostFilterKindTest {

    @Test
    void helpKindWithUnresolvedKeepsBothConditions() {
        PostFilter filter = PostFilter.parse(null, null, null, null, null,
            "HELP", "UNRESOLVED", 1, 10);
        assertEquals(PostEntity.Kind.HELP, filter.kind());
        assertEquals(PostEntity.AidStatus.UNRESOLVED, filter.aidStatus());
    }

    @Test
    void aidStatusIsIgnoredWhenKindIsNotHelp() {
        PostFilter wanted = PostFilter.parse(null, null, null, null, null,
            "HELP_WANTED", "UNRESOLVED", 1, 10);
        assertEquals(PostEntity.Kind.HELP_WANTED, wanted.kind());
        assertNull(wanted.aidStatus(), "缺人不应被未解决条件筛掉");

        PostFilter lost = PostFilter.parse(null, null, null, null, null,
            "LOST_FOUND", "UNRESOLVED", 1, 10);
        assertNull(lost.aidStatus());

        PostFilter normal = PostFilter.parse(null, null, null, null, null,
            null, "UNRESOLVED", 1, 10);
        assertNull(normal.kind());
        assertNull(normal.aidStatus(), "普通动态不应被未解决条件筛掉");
    }

    @Test
    void legacyParseKeepsPreviousBehaviour() {
        PostFilter filter = PostFilter.parse("2026-12-01", "2026-12-02", "校园", null, null, 1, 10);
        assertNull(filter.kind());
        assertNull(filter.aidStatus());
        assertEquals("校园", filter.tag());
    }

    @Test
    void unknownKindAndStatusAreRejected() {
        PostFailure kind = assertThrows(PostFailure.class,
            () -> PostFilter.parse(null, null, null, null, null, "ANNOUNCE", null, 1, 10));
        assertEquals(400, kind.status());
        assertTrue(kind.getMessage().contains("kind"));

        PostFailure status = assertThrows(PostFailure.class,
            () -> PostFilter.parse(null, null, null, null, null, "HELP", "DONE", 1, 10));
        assertEquals(400, status.status());
        assertTrue(status.getMessage().contains("aidStatus"));
    }

    @Test
    void emptyValuesBehaveLikeMissingParameters() {
        PostFilter filter = PostFilter.parse(null, null, null, null, null, "  ", "", 1, 10);
        assertNull(filter.kind());
        assertNull(filter.aidStatus());
    }

    @Test
    void blankStatusBehavesLikeMissing() {
        PostFilter absent = PostFilter.parse(null, null, null, null, null,
            null, null, "   ", 1, 10);
        assertNull(absent.kind());
        assertNull(absent.status());
        assertNull(absent.aidStatus());

        PostFilter help = PostFilter.parse(null, null, null, null, null,
            "HELP", null, "", 1, 10);
        assertEquals(PostEntity.Kind.HELP, help.kind());
        assertNull(help.status());
        assertNull(help.aidStatus());
    }

    @Test
    void chineseStatusInfersKindAndMapsToInternalState() {
        PostFilter help = PostFilter.parse(null, null, null, null, null,
            null, null, "未解决", 1, 10);
        assertEquals(PostEntity.Kind.HELP, help.kind());
        assertEquals(PostEntity.AidStatus.UNRESOLVED, help.aidStatus());
        assertEquals(PostStatus.UNRESOLVED, help.status());

        PostFilter wanted = PostFilter.parse(null, null, null, null, null,
            null, null, "已满员", 1, 10);
        assertEquals(PostEntity.Kind.HELP_WANTED, wanted.kind());
        assertNull(wanted.aidStatus());
        assertEquals(PostStatus.FULL, wanted.status());

        PostFilter lost = PostFilter.parse(null, null, null, null, null,
            null, null, "已找回", 1, 10);
        assertEquals(PostEntity.Kind.LOST_FOUND, lost.kind());
        assertNull(lost.aidStatus());
        assertEquals(PostStatus.FOUND, lost.status());
    }

    @Test
    void statusAcceptsInternalEnumAndChineseUnderExplicitKind() {
        assertEquals(PostStatus.RECRUITING, PostFilter.parse(null, null, null, null, null,
            "HELP_WANTED", null, "OPEN", 1, 10).status());
        assertEquals(PostStatus.FULL, PostFilter.parse(null, null, null, null, null,
            "HELP_WANTED", null, "FULL", 1, 10).status());
        assertEquals(PostStatus.ENDED, PostFilter.parse(null, null, null, null, null,
            "HELP_WANTED", null, "DEADLINE_PASSED", 1, 10).status());
        assertEquals(PostStatus.ENDED, PostFilter.parse(null, null, null, null, null,
            "HELP_WANTED", null, "CLOSED", 1, 10).status());
        assertEquals(PostStatus.ENDED, PostFilter.parse(null, null, null, null, null,
            "HELP_WANTED", null, "RESOLVED", 1, 10).status());
        assertEquals(PostStatus.SEARCHING, PostFilter.parse(null, null, null, null, null,
            "LOST_FOUND", null, "OPEN", 1, 10).status());
        assertEquals(PostStatus.FOUND, PostFilter.parse(null, null, null, null, null,
            "LOST_FOUND", null, "RESOLVED", 1, 10).status());
        assertEquals(PostStatus.CLOSED, PostFilter.parse(null, null, null, null, null,
            "LOST_FOUND", null, "CLOSED", 1, 10).status());
        PostFilter help = PostFilter.parse(null, null, null, null, null,
            "HELP", null, "已解决", 1, 10);
        assertEquals(PostEntity.AidStatus.RESOLVED, help.aidStatus());
        assertEquals(PostStatus.RESOLVED, help.status());
    }

    @Test
    void statusKindMismatchAndLegacyAidStatusConflictAreRejected() {
        PostFailure mismatch = assertThrows(PostFailure.class,
            () -> PostFilter.parse(null, null, null, null, null, "HELP_WANTED", null, "未解决", 1, 10));
        assertEquals(400, mismatch.status());
        assertTrue(mismatch.getMessage().contains("status"));

        PostFailure normal = assertThrows(PostFailure.class,
            () -> PostFilter.parse(null, null, null, null, null, "NORMAL", null, "未解决", 1, 10));
        assertEquals(400, normal.status());

        PostFailure internalWithoutKind = assertThrows(PostFailure.class,
            () -> PostFilter.parse(null, null, null, null, null, null, null, "OPEN", 1, 10));
        assertEquals(400, internalWithoutKind.status());

        PostFailure conflict = assertThrows(PostFailure.class,
            () -> PostFilter.parse(null, null, null, null, null, "HELP", "UNRESOLVED", "已解决", 1, 10));
        assertEquals(400, conflict.status());
        assertTrue(conflict.getMessage().contains("冲突"));
    }
}
