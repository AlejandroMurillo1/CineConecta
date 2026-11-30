package com.cineconecta.platform.viewing.internal.service;

import com.cineconecta.platform.accounts.ProfileView;
import com.cineconecta.platform.billing.PlanSummaryView;
import com.cineconecta.platform.billing.SubscriptionApi;
import com.cineconecta.platform.catalog.ContentType;
import com.cineconecta.platform.catalog.ICatalogApi;
import com.cineconecta.platform.catalog.PlayableRef;
import com.cineconecta.platform.catalog.PlaybackKey;
import com.cineconecta.platform.viewing.internal.persistence.PlaybackSessionStore;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

class ContinueWatchingTest {
    private static final Instant NOW = Instant.parse("2026-11-26T15:00:00Z");
    private static final String ID = "65f1a2b3c4d5e6f708192a01";
    private final ICatalogApi catalog = mock(ICatalogApi.class);
    private final SubscriptionApi billing = mock(SubscriptionApi.class);
    private final PlaybackSessionStore store = mock(PlaybackSessionStore.class);
    private final ViewingAccess access = mock(ViewingAccess.class);
    private final PlaybackService service = new PlaybackService(access, catalog, billing, store,
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void listsOnlyAvailableUnfinishedTitlesInActivityOrder() {
        allowProfile();
        var older = session(ID, 10, NOW.minusSeconds(100));
        var newer = session("65f1a2b3c4d5e6f708192a02", 20, NOW.minusSeconds(30));
        var complete = session("65f1a2b3c4d5e6f708192a03", 90, NOW.minusSeconds(20));
        var withdrawn = session("65f1a2b3c4d5e6f708192a04", 35, NOW.minusSeconds(10));
        when(store.latestPerTitle(7, 42)).thenReturn(List.of(older, newer, complete, withdrawn));
        when(catalog.findPlayables(List.of(withdrawn.key(), newer.key(), older.key())))
                .thenReturn(Map.of(older.key(), title(older), newer.key(), title(newer)));

        assertEquals(List.of(20, 10), service.continueWatching(42).stream()
                .map(PlaybackService.ContinueItem::position).toList());
    }

    @Test
    void showsEachSeriesOnceWithItsMostRecentEpisode() {
        allowProfile();
        var olderEpisode = episode("65f1a2b3c4d5e6f708192b01", "ep-1", 10, NOW.minusSeconds(300));
        var newerEpisode = episode("65f1a2b3c4d5e6f708192b02", "ep-2", 20, NOW.minusSeconds(60));
        var movie = session("65f1a2b3c4d5e6f708192b03", 30, NOW.minusSeconds(120));
        when(store.latestPerTitle(7, 42)).thenReturn(List.of(olderEpisode, newerEpisode, movie));
        when(catalog.findPlayables(org.mockito.ArgumentMatchers.anyList())).thenReturn(Map.of(
                olderEpisode.key(), title(olderEpisode), newerEpisode.key(), title(newerEpisode),
                movie.key(), title(movie)));

        var items = service.continueWatching(42);

        assertEquals(List.of("65f1a2b3c4d5e6f708192b02", "65f1a2b3c4d5e6f708192b03"),
                items.stream().map(PlaybackService.ContinueItem::sessionId).toList());
    }

    @Test
    void seriesWithPendingEpisodesStaysInContinueWatchingAfterFinishingOne() {
        allowProfile();
        var finished = episode("65f1a2b3c4d5e6f708192c01", "ep-1", 95, NOW.minusSeconds(60));
        when(store.latestPerTitle(7, 42)).thenReturn(List.of(finished));
        when(store.completedKeys(7, 42)).thenReturn(List.of(new PlaybackKey(ID, "ep-1")));
        when(catalog.findPlayables(anyList())).thenReturn(Map.of());
        when(catalog.findEpisodes(ID)).thenReturn(List.of(ref("ep-1", 1), ref("ep-2", 2), ref("ep-3", 3)));

        var items = service.continueWatching(42);

        assertEquals(1, items.size());
        var next = items.getFirst();
        assertTrue(next.nextEpisode());
        assertEquals("ep-2", next.episodeId());
        assertEquals(2, next.episodeNumber());
        assertEquals(0, next.position());
    }

    @Test
    void seriesWithEveryEpisodeWatchedLeavesContinueWatching() {
        allowProfile();
        var finished = episode("65f1a2b3c4d5e6f708192c01", "ep-2", 95, NOW.minusSeconds(60));
        when(store.latestPerTitle(7, 42)).thenReturn(List.of(finished));
        when(store.completedKeys(7, 42)).thenReturn(List.of(new PlaybackKey(ID, "ep-1"), new PlaybackKey(ID, "ep-2")));
        when(catalog.findPlayables(anyList())).thenReturn(Map.of());
        when(catalog.findEpisodes(ID)).thenReturn(List.of(ref("ep-1", 1), ref("ep-2", 2)));

        assertTrue(service.continueWatching(42).isEmpty());
    }

    @Test
    void finishedEpisodeAdvancesToAnEpisodeAlreadyStartedAndResumesItsSession() {
        allowProfile();
        var startedEarlier = episode("65f1a2b3c4d5e6f708192c01", "ep-1", 40, NOW.minusSeconds(500));
        var finishedLater = episode("65f1a2b3c4d5e6f708192c02", "ep-2", 96, NOW.minusSeconds(60));
        when(store.latestPerTitle(7, 42)).thenReturn(List.of(startedEarlier, finishedLater));
        when(store.completedKeys(7, 42)).thenReturn(List.of(new PlaybackKey(ID, "ep-2")));
        when(catalog.findPlayables(anyList())).thenReturn(Map.of());
        when(catalog.findEpisodes(ID)).thenReturn(List.of(ref("ep-1", 1), ref("ep-2", 2)));

        var items = service.continueWatching(42);

        assertEquals(1, items.size());
        assertFalse(items.getFirst().nextEpisode());
        assertEquals("65f1a2b3c4d5e6f708192c01", items.getFirst().sessionId());
        assertEquals(40, items.getFirst().position());
    }

    @Test
    void nextEpisodeAboveTheProfileRatingIsNotOffered() {
        allowProfile();
        var finished = episode("65f1a2b3c4d5e6f708192c01", "ep-1", 95, NOW.minusSeconds(60));
        when(store.latestPerTitle(7, 42)).thenReturn(List.of(finished));
        when(store.completedKeys(7, 42)).thenReturn(List.of(new PlaybackKey(ID, "ep-1")));
        when(catalog.findPlayables(anyList())).thenReturn(Map.of());
        when(catalog.findEpisodes(ID)).thenReturn(List.of(ref("ep-1", 1), refRated("ep-2", 2, 18)));

        assertTrue(service.continueWatching(42).isEmpty());
    }

    @Test
    void resumesClosedSessionAtSavedPositionWithoutCopyingConsumption() {
        allowProfile();
        var previous = session(ID, 35, NOW.minusSeconds(100));
        when(store.find(ID, 7, 42)).thenReturn(Optional.of(previous));
        when(catalog.findPlayable(ID, null)).thenReturn(Optional.of(title(previous)));
        when(billing.planAt(7, NOW)).thenReturn(Optional.of(new PlanSummaryView(9, "Estándar",
                BigDecimal.ONE, 3, true)));

        var resumed = service.resume(42, ID);

        assertNotEquals(previous.id(), resumed.id());
        assertEquals(35, resumed.lastPosition());
        assertEquals(0, resumed.watchedSeconds());
        assertEquals(9, resumed.planIdAtStart());
        verify(store).insert(resumed);
    }

    private void allowProfile() {
        when(access.requireEligibleProfile(42)).thenReturn(new ViewingAccess.EligibleProfile(
                new ProfileView(42, 7, "Principal", 13, true), null));
    }

    private PlaybackSession session(String id, int position, Instant activity) {
        return new PlaybackSession(id, 7, 42, id, null, ContentType.MOVIE, 3, 100,
                NOW.minusSeconds(500), null, activity, position, position, false, 1, activity);
    }

    private PlaybackSession episode(String id, String episodeId, int position, Instant activity) {
        return new PlaybackSession(id, 7, 42, ID, episodeId, ContentType.SERIES, 3, 100,
                NOW.minusSeconds(500), null, activity, position, position, false, 1, activity);
    }

    private PlayableRef ref(String episodeId, int number) {
        return refRated(episodeId, number, 12);
    }

    private PlayableRef refRated(String episodeId, int number, int ageRating) {
        return new PlayableRef(ID, episodeId, ContentType.SERIES, "La serie", "Episodio " + number,
                1, number, 100, ageRating, null);
    }

    private PlayableRef title(PlaybackSession session) {
        return new PlayableRef(session.contentId(), null, ContentType.MOVIE, "La película",
                null, null, null, 100, 12, null);
    }
}
