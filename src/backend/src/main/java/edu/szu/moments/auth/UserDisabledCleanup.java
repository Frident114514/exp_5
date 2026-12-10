package edu.szu.moments.auth;

import edu.szu.moments.interaction.InteractionService;
import edu.szu.moments.interaction.CampusRankingService;
import edu.szu.moments.posts.AuthorPosts;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
class UserDisabledCleanup {
    private final AuthorPosts authorPosts;
    private final InteractionService interactions;
    private final CampusRankingService campusRankings;

    UserDisabledCleanup(AuthorPosts authorPosts, InteractionService interactions,
                        CampusRankingService campusRankings) {
        this.authorPosts = authorPosts;
        this.interactions = interactions;
        this.campusRankings = campusRankings;
    }

    @EventListener
    @org.springframework.core.annotation.Order(0)
    @Transactional(propagation = Propagation.MANDATORY)
    public void onUserDisabled(UserDisabled event) {
        authorPosts.hideByAuthor(event.userId());
        interactions.cleanupDisabledUser(event.userId());
        campusRankings.cleanupDisabledUser(event.userId());
    }
}
