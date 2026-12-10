package edu.szu.moments.posts;

import java.time.Instant;

/**
 * M07 互助模块实现的创建期挂接点：POST /posts 带 kind 时，在同一个事务里补建业务记录。
 * 模块独立测试（M02 工程）没有该实现，联调工程必须提供。
 */
public interface PostMutualAidPort {
    /** 在同一事务内为新建动态补建互助业务记录；失败应抛出异常让发帖整体回滚。 */
    void attach(long postId, long authorId, PostEntity.Kind kind, Instant now);
}
