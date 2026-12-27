package edu.szu.moments.posts;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BlankStatusTest {
    @Test
    void blankStatusKeepsKindAndClearsStatus() {
        var filter = PostFilter.status("HELP", "   ");
        assertEquals(PostEntity.Kind.HELP, filter.kind());
        assertNull(filter.status());
    }
}
