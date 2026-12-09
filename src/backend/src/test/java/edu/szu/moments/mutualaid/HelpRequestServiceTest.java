package edu.szu.moments.mutualaid;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.*;
import java.util.Optional;

import edu.szu.moments.api.ApiFailure;
import edu.szu.moments.auth.UserProfile;
import edu.szu.moments.mutualaid.MutualAidModels.*;
import edu.szu.moments.posts.PostAccess;
import edu.szu.moments.posts.PostEntity;
import edu.szu.moments.posts.PostModels.PostSnapshot;
import org.junit.jupiter.api.Test;

/** 求助状态：作者可标记已解决，已解决不可重开，非作者 403，非求助分类 400。 */
class HelpRequestServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-09T02:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private final HelpRequestRepository repository = mock(HelpRequestRepository.class);
    private final PostAccess postAccess = mock(PostAccess.class);
    private final MutualAidActorProvider actors = mock(MutualAidActorProvider.class);
    private final OperationLogger logger = mock(OperationLogger.class);
    private final HelpRequestService service = new HelpRequestService(repository, postAccess, actors, logger, CLOCK);

    @Test
    void authorResolveWritesStatusMirrorAndOperationLog() {
        HelpRequestEntity entity = new HelpRequestEntity(101, NOW.minusSeconds(3600));
        when(postAccess.snapshot(101)).thenReturn(
            new PostSnapshot(101, 7, PostEntity.Kind.HELP, PostEntity.AidStatus.UNRESOLVED));
        when(actors.requireUser()).thenReturn(new UserProfile(7L, "owner", "作者", "USER"));
        when(repository.lockByPostId(101)).thenReturn(Optional.of(entity));

        HelpRequestView view = service.resolve(101, "resolve");

        assertEquals(HelpStatus.RESOLVED, view.status());
        assertEquals(7L, view.resolvedBy());
        assertEquals(NOW, view.resolvedAt());
        verify(postAccess).setAidStatus(101, PostEntity.AidStatus.RESOLVED, NOW);
        verify(logger).record(101, 7, "RESOLVE_HELP", "UNRESOLVED", "RESOLVED", null, NOW);
        verify(repository).save(entity);
    }

    @Test
    void resolvedHelpCannotBeResolvedAgain() {
        HelpRequestEntity entity = new HelpRequestEntity(101, NOW.minusSeconds(3600));
        entity.resolve(7, NOW.minusSeconds(60));
        when(postAccess.snapshot(101)).thenReturn(
            new PostSnapshot(101, 7, PostEntity.Kind.HELP, PostEntity.AidStatus.RESOLVED));
        when(actors.requireUser()).thenReturn(new UserProfile(7L, "owner", "作者", "USER"));
        when(repository.lockByPostId(101)).thenReturn(Optional.of(entity));

        ApiFailure failure = assertThrows(ApiFailure.class, () -> service.resolve(101, "RESOLVE"));
        assertEquals(409, failure.status().value());
        assertTrue(failure.getMessage().contains("不能重新打开"));
        verify(logger, never()).record(anyLong(), anyLong(), anyString(), any(), any(), any(), any());
    }

    @Test
    void nonAuthorCannotResolve() {
        when(postAccess.snapshot(101)).thenReturn(
            new PostSnapshot(101, 7, PostEntity.Kind.HELP, PostEntity.AidStatus.UNRESOLVED));
        when(actors.requireUser()).thenReturn(new UserProfile(8L, "other", "路人", "USER"));

        ApiFailure failure = assertThrows(ApiFailure.class, () -> service.resolve(101, "RESOLVE"));
        assertEquals(403, failure.status().value());
        verify(repository, never()).lockByPostId(anyLong());
    }

    @Test
    void reopenActionIsNotSupported() {
        ApiFailure failure = assertThrows(ApiFailure.class, () -> service.resolve(101, "REOPEN"));
        assertEquals(400, failure.status().value());
        verifyNoInteractions(repository, postAccess);
    }

    @Test
    void nonHelpPostIsRejected() {
        when(postAccess.snapshot(102)).thenReturn(
            new PostSnapshot(102, 7, PostEntity.Kind.HELP_WANTED, null));
        ApiFailure failure = assertThrows(ApiFailure.class, () -> service.get(102));
        assertEquals(400, failure.status().value());
    }
}
