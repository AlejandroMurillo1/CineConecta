package com.cineconecta.platform.catalog.dtos;

import com.cineconecta.platform.catalog.ContentType;
import com.cineconecta.platform.catalog.utils.DtoLists;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Locale;

public record ContentSearchFilter(
        @Size(max = 100) String title,
        @Size(max = 3) List<ContentType> types,
        @Size(max = 20) List<@Size(max = 50) String> genres,
        @Size(max = 20) List<@Pattern(regexp = ContentMetadata.LANGUAGE) String> audioLanguages,
        @Min(1888) @Max(2100) Integer year,
        // Integer (no int): al abrir /catalog sin parámetros, Spring no puede asignar "nada" a un
        // primitivo y registraba un error de conversión, que se mostraba como "filtro no válido".
        Integer page,
        Integer size
) {
    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 50;

    public ContentSearchFilter {
        title = DtoLists.blankToNull(title);
        genres = cleanGenres(genres);
        types = types == null ? List.of()
                : types.stream().filter(java.util.Objects::nonNull).distinct().toList();
        audioLanguages = audioLanguages == null ? List.of()
                : audioLanguages.stream().map(DtoLists::blankToNull).filter(java.util.Objects::nonNull)
                .distinct().toList();
        page = page == null ? 0 : Math.max(page, 0);
        size = size == null || size <= 0 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
    }

    /** Sin filtros, primera página. */
    public static ContentSearchFilter none() {
        return new ContentSearchFilter(null, null, null, null, null, 0, DEFAULT_SIZE);
    }

    /**
     * Sin vacíos ni repetidos (sin distinguir mayúsculas): el catálogo guarda "Drama" y "drama" según
     * quién cargó el contenido, y el filtro los trata como el mismo género.
     */
    private static List<String> cleanGenres(List<String> genres) {
        if (genres == null) {
            return List.of();
        }
        var seen = new java.util.LinkedHashMap<String, String>();
        for (String genre : genres) {
            String clean = DtoLists.blankToNull(genre);
            if (clean != null) {
                seen.putIfAbsent(clean.toLowerCase(Locale.ROOT), clean);
            }
        }
        return List.copyOf(seen.values());
    }
}
