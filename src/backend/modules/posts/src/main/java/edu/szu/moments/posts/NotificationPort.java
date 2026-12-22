package edu.szu.moments.posts;

/**
 * Optional application port for user-facing notifications.
 *
 * The interaction and appointment modules can publish notification facts without
 * depending on the concrete notification storage module. Standalone module tests
 * run without an implementation and therefore keep their existing behaviour.
 */
public interface NotificationPort {
    void recordPostInteraction(long recipientId, long actorId, long postId, String type);

    void recordRegistration(long recipientId, long actorId, long postId,
                            long registrationId, String status);
}
