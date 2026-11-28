package com.cineconecta.platform.viewing.internal.service;

import com.cineconecta.platform.accounts.ProfileView;
import com.cineconecta.platform.billing.SubscriptionApi;
import com.cineconecta.platform.catalog.ICatalogApi;
import com.cineconecta.platform.catalog.PlayableRef;
import com.cineconecta.platform.viewing.internal.persistence.PlaybackSessionStore;
import org.bson.types.ObjectId;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;

@Service
public class PlaybackService {
    private final ViewingAccess access;
    private final ICatalogApi catalog;
    private final SubscriptionApi subscriptions;
    private final PlaybackSessionStore store;
    private final Clock clock;

    public PlaybackService(ViewingAccess access, ICatalogApi catalog, SubscriptionApi subscriptions,
                           PlaybackSessionStore store, Clock clock) {
        this.access = access;
        this.catalog = catalog;
        this.subscriptions = subscriptions;
        this.store = store;
        this.clock = clock;
    }

    public PlaybackSession start(int profileId, String contentId, String episodeId) {
        var profile = access.requireEligibleProfile(profileId).profile();
        String id = validId(contentId);
        String episode = episodeId == null || episodeId.isBlank() ? null : validEpisodeId(episodeId);
        return startAt(profile, requirePlayable(profile, id, episode), 0);
    }

    private PlaybackSession startAt(ProfileView profile, PlayableRef title, int position) {
        Instant startedAt = now();
        int planId = subscriptions.planAt(profile.accountId(), startedAt)
                .orElseThrow(() -> new AccessDeniedException("Necesitas una suscripción vigente")).planId();
        var session = new PlaybackSession(new ObjectId().toHexString(), profile.accountId(), profile.profileId(),
                title.contentId(), title.episodeId(), title.type(), planId, title.durationSeconds(),
                startedAt, startedAt, null, 0, position, false, 0, startedAt);
        store.insert(session);
        return session;
    }

    public PlaybackSession find(int profileId, String sessionId) {
        return find(access.requireEligibleProfile(profileId).profile(), sessionId);
    }

    private PlaybackSession find(ProfileView profile, String sessionId) {
        if (sessionId == null || !ObjectId.isValid(sessionId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        PlaybackSession session = store.find(sessionId, profile.accountId(), profile.profileId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        PlaybackSession closed = session.closeIfAbandoned(now());
        if (closed == session || store.saveAction(session, closed)) {
            return closed;
        }
        return store.find(sessionId, profile.accountId(), profile.profileId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    /**
     * Títulos pendientes del perfil, del más reciente al más antiguo, uno por título:
     * <ul>
     *   <li>Película o documental sin terminar: dónde quedó.</li>
     *   <li>Serie cuyo último episodio visto quedó a medias: ese episodio, donde quedó.</li>
     *   <li>Serie cuyo último episodio visto se terminó: mientras queden episodios sin ver, el primero
     *       que falta (si ya lo había empezado, donde quedó; si no, "siguiente episodio" desde el inicio).
     *       Con todos los episodios vistos, la serie sale de la lista.</li>
     * </ul>
     */
    public List<ContinueItem> continueWatching(int profileId) {
        var profile = access.requireEligibleProfile(profileId).profile();
        var all = store.latestPerTitle(profile.accountId(), profileId);

        // Serie → su sesión más reciente. Si esa quedó terminada, la serie avanza al episodio que falta.
        var latestBySeries = all.stream().filter(session -> session.episodeId() != null)
                .collect(java.util.stream.Collectors.toMap(PlaybackSession::contentId, session -> session,
                        (a, b) -> a.lastActivityAt().isAfter(b.lastActivityAt()) ? a : b));
        Set<String> advancing = latestBySeries.values().stream().filter(PlaybackSession::completed)
                .map(PlaybackSession::contentId).collect(java.util.stream.Collectors.toSet());

        var sessions = all.stream()
                .filter(session -> !session.completed() && session.lastPosition() > 0)
                .filter(session -> !advancing.contains(session.contentId()))
                .sorted(Comparator.comparing(PlaybackSession::lastActivityAt).reversed())
                .toList();
        var titles = catalog.findPlayables(sessions.stream().map(PlaybackSession::key).toList());
        // Una tarjeta por título: de una serie se muestra solo el episodio con actividad más reciente
        // (las sesiones ya vienen ordenadas así).
        Set<String> shownContents = new HashSet<>();

        List<Dated> items = new java.util.ArrayList<>(sessions.stream()
                .filter(session -> {
                    PlayableRef title = titles.get(session.key());
                    return title != null && title.ageRating() <= profile.maxAgeRating()
                            && (long) session.lastPosition() * 10 < (long) title.durationSeconds() * 9;
                })
                .filter(session -> shownContents.add(session.contentId()))
                .map(session -> {
                    PlayableRef title = titles.get(session.key());
                    return new Dated(session.lastActivityAt(), new ContinueItem(session.id(), title.contentId(),
                            title.title(), title.episodeTitle(), title.seasonNumber(), title.episodeNumber(),
                            session.lastPosition(), title.durationSeconds(), title.posterUrl()));
                })
                .toList());

        if (!advancing.isEmpty()) {
            var watched = store.completedKeys(profile.accountId(), profileId);
            for (String seriesId : advancing) {
                nextEpisodeItem(seriesId, latestBySeries.get(seriesId).lastActivityAt(), all, watched,
                        profile.maxAgeRating()).ifPresent(items::add);
            }
        }
        return items.stream().sorted(Comparator.comparing(Dated::activity).reversed()).map(Dated::item).toList();
    }

    private record Dated(Instant activity, ContinueItem item) {
    }

    /** El primer episodio sin ver de una serie, como tarjeta; vacío si ya los vio todos o no es visible. */
    private java.util.Optional<Dated> nextEpisodeItem(String seriesId, Instant activity,
                                                     List<PlaybackSession> sessions,
                                                     List<com.cineconecta.platform.catalog.PlaybackKey> watched,
                                                     int maxAgeRating) {
        Set<String> watchedEpisodes = watched.stream()
                .filter(key -> seriesId.equals(key.contentId()) && key.episodeId() != null)
                .map(com.cineconecta.platform.catalog.PlaybackKey::episodeId)
                .collect(java.util.stream.Collectors.toSet());
        return catalog.findEpisodes(seriesId).stream()
                .filter(episode -> !watchedEpisodes.contains(episode.episodeId()))
                .findFirst()
                .filter(episode -> episode.ageRating() <= maxAgeRating)
                .map(episode -> {
                    // Si ese episodio ya estaba empezado, se retoma donde quedó en lugar de volver al inicio.
                    var started = sessions.stream()
                            .filter(session -> seriesId.equals(session.contentId())
                                    && episode.episodeId().equals(session.episodeId())
                                    && !session.completed() && session.lastPosition() > 0
                                    && (long) session.lastPosition() * 10 < (long) episode.durationSeconds() * 9)
                            .findFirst();
                    return new Dated(activity, new ContinueItem(started.map(PlaybackSession::id).orElse(null),
                            episode.contentId(), episode.title(), episode.episodeTitle(), episode.seasonNumber(),
                            episode.episodeNumber(), started.map(PlaybackSession::lastPosition).orElse(0),
                            episode.durationSeconds(), episode.posterUrl(), episode.episodeId()));
                });
    }

    public PlaybackSession resume(int profileId, String sessionId) {
        var profile = access.requireEligibleProfile(profileId).profile();
        var session = find(profile, sessionId);
        var title = requirePlayable(profile, session.contentId(), session.episodeId());
        if (session.completed() || session.lastPosition() <= 0
                || (long) session.lastPosition() * 10 >= (long) title.durationSeconds() * 9) {
            throw new IllegalArgumentException("Ya no hay una posición pendiente para este título.");
        }
        return session.endedAt() == null ? session : startAt(profile, title, session.lastPosition());
    }

    public boolean checkpoint(int profileId, String sessionId) {
        var session = find(profileId, sessionId);
        if (session.endedAt() != null) {
            return false;
        }
        var next = session.apply(PlaybackSession.Action.CHECKPOINT, null, now());
        if (next != session) {
            store.saveAction(session, next);
        }
        return true;
    }

    public void apply(int profileId, String sessionId, PlaybackSession.Action action, Integer position) {
        PlaybackSession session = find(profileId, sessionId);
        saveAction(session, session.apply(action, position, now()));
    }

    private void saveAction(PlaybackSession session, PlaybackSession next) {
        if (next != session && !store.saveAction(session, next)) {
            throw new IllegalArgumentException("La sesión cambió en otra pestaña. Intenta de nuevo.");
        }
    }

    /** Lo que el perfil ya vio (finalizado o con el 90 % o más), para marcarlo en el catálogo. */
    public WatchedTitles watched(ProfileView profile) {
        return new WatchedTitles(store.completedKeys(profile.accountId(), profile.profileId()));
    }

    /** Sesión reanudable más reciente por {@code contentId} para mostrar "Continuar viendo" en el catálogo. */
    public java.util.Map<String, String> resumableSessionIds(ProfileView profile) {
        return store.latestPerTitle(profile.accountId(), profile.profileId()).stream()
                .filter(session -> !session.completed() && session.lastPosition() > 0)
                .sorted(Comparator.comparing(PlaybackSession::lastActivityAt).reversed())
                .collect(java.util.stream.Collectors.toMap(
                        PlaybackSession::contentId,
                        PlaybackSession::id,
                        (first, _) -> first));
    }

    /** Título y episodio de la sesión, para mostrarlos en el reproductor (vacío si ya no está publicado). */
    public java.util.Optional<PlayableRef> describe(PlaybackSession session) {
        return catalog.findPlayable(session.contentId(), session.episodeId());
    }

    public int currentPosition(PlaybackSession session) {
        return session.positionAt(clock.instant());
    }

    private PlayableRef requirePlayable(ProfileView profile, String id, String episode) {
        var title = catalog.findPlayable(id, episode)
                .orElseThrow(() -> new IllegalArgumentException("El título o episodio no está disponible."));
        if (title.ageRating() > profile.maxAgeRating()) {
            throw new IllegalArgumentException("La clasificación del título no está permitida para el perfil.");
        }
        return title;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    /** Título pendiente del perfil: dónde quedó y cuánto falta, con lo necesario para mostrarlo en una tarjeta. */
    public record ContinueItem(String sessionId, String contentId, String title, String episodeTitle,
                               Integer seasonNumber, Integer episodeNumber, int position,
                               int durationSeconds, String posterUrl, String episodeId) {

        /** Sin episodio propio: películas, documentales y episodios que ya tienen una sesión para retomar. */
        public ContinueItem(String sessionId, String contentId, String title, String episodeTitle,
                            Integer seasonNumber, Integer episodeNumber, int position,
                            int durationSeconds, String posterUrl) {
            this(sessionId, contentId, title, episodeTitle, seasonNumber, episodeNumber, position,
                    durationSeconds, posterUrl, null);
        }

        /** true si no hay sesión que retomar: es el "siguiente episodio" de una serie, que se empieza de cero. */
        public boolean nextEpisode() {
            return sessionId == null;
        }

        /** Porcentaje visto (0 a 100), para la barra de progreso. */
        public int progressPercent() {
            return durationSeconds <= 0 ? 0 : (int) Math.min(100, (long) position * 100 / durationSeconds);
        }

        /** Minutos que faltan, redondeados hacia arriba (al menos 1). */
        public int remainingMinutes() {
            return Math.max(1, (Math.max(0, durationSeconds - position) + 59) / 60);
        }

        /** "T1 · E2" en las series; null en películas y documentales. */
        public String episodeLabel() {
            return seasonNumber == null || episodeNumber == null ? null : "T" + seasonNumber + " · E" + episodeNumber;
        }
    }

    private String validId(String value) {
        if (value == null || !ObjectId.isValid(value.strip())) {
            throw new IllegalArgumentException("Ingresa un ID de contenido válido.");
        }
        return new ObjectId(value.strip()).toHexString();
    }

    /** Los episodios se identifican con un UUID (lo genera el catálogo al crear el episodio). */
    private String validEpisodeId(String value) {
        try {
            return UUID.fromString(value.strip()).toString();
        } catch (IllegalArgumentException error) {
            throw new IllegalArgumentException("Ingresa un ID de episodio válido.");
        }
    }
}
