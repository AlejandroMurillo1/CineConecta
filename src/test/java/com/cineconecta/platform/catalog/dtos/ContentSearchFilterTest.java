package com.cineconecta.platform.catalog.dtos;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ContentSearchFilterTest {

    @Test
    void genresAreCleanedAndDeduplicatedIgnoringCase() {
        var filter = new ContentSearchFilter(null, null,
                Arrays.asList(" Suspenso ", "suspenso", "", null, "Drama"), null, null, null, null);

        assertEquals(List.of("Suspenso", "Drama"), filter.genres());
    }

    @Test
    void missingGenresBecomeAnEmptyList() {
        assertEquals(List.of(), new ContentSearchFilter(null, null, null, null, null, null, null).genres());
        assertEquals(List.of(), ContentSearchFilter.none().genres());
    }

    @Test
    void genreCaseIsPreservedSoTheUrlMatchesWhatWasChosen() {
        assertEquals(List.of("Suspenso"),
                new ContentSearchFilter(null, null, List.of("Suspenso"), null, null, null, null).genres());
    }

    @Test
    void typesAndAudioLanguagesAreDeduplicatedAndNeverNull() {
        var filter = new ContentSearchFilter(null,
                Arrays.asList(com.cineconecta.platform.catalog.ContentType.MOVIE, null,
                        com.cineconecta.platform.catalog.ContentType.MOVIE),
                null, Arrays.asList("es", " es ", "", null, "en"), null, null, null);

        assertEquals(List.of(com.cineconecta.platform.catalog.ContentType.MOVIE), filter.types());
        assertEquals(List.of("es", "en"), filter.audioLanguages());
        assertEquals(List.of(), ContentSearchFilter.none().types());
        assertEquals(List.of(), ContentSearchFilter.none().audioLanguages());
    }
}
