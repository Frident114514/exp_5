package edu.szu.moments.posts;

public interface PostPublishRequests {
    Long replay(long authorId, String requestId, PostChange change);
    void record(long authorId, String requestId, long postId, PostChange change);
}
