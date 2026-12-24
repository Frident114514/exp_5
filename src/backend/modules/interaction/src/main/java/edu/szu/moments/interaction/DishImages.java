package edu.szu.moments.interaction;

import java.time.Instant;

/** 与菜品写入共用同一事务。 */
public interface DishImages {
    void claim(long actorId, long mediaId, Instant now);
    void release(long actorId, long entityId, String url, Instant now);
}
