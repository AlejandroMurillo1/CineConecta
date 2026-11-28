package com.cineconecta.platform.catalog.dtos;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ContentSearchFilterTest {

    @Test
    void genresAreCleanedLowercasedAndDeduplicated() {
        var filter = new ContentSearchFilter(null, null,
                Arrays.asList(" Suspenso ", "suspenso", "", null, "Drama"), null, null, null, null);

        assertEquals(List.of("suspenso", "drama"), filter.genres());
    }

    @Test
    void missingGenresBecomeAnEmptyList() {
        assertEquals(List.of(), new ContentSearchFilter(null, null, null, null, null, null, null).genres());
        assertEquals(List.of(), ContentSearchFilter.none().genres());
    }

    @Test
    void genresAreLowercasedLikeWhenAContentIsSaved() {
        // Se guardan en minúsculas (ContentMetadata) y el filtro compara exacto: "Ciencia Ficción" = "ciencia ficción".
        assertEquals(List.of("ciencia ficción"),
                new ContentSearchFilter(null, null, List.of("Ciencia Ficción"), null, null, null, null).genres());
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
