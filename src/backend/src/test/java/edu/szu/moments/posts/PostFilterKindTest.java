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
}
