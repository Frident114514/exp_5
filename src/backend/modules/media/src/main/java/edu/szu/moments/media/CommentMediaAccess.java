package edu.szu.moments.media;

import java.util.List;

public interface CommentMediaAccess {
    long visibleParent(long mediaId);
    List<Long> deletedAttachments();
}
