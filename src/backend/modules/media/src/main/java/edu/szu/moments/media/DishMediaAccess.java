package edu.szu.moments.media;

import java.util.Optional;

public interface DishMediaAccess {
    /** 空值表示非菜品附件。 */
    Optional<Boolean> approved(long mediaId, long uploadedBy);
}
