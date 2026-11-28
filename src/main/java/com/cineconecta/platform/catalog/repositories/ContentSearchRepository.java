package com.cineconecta.platform.catalog.repositories;

import com.cineconecta.platform.catalog.ContentStatus;
import com.cineconecta.platform.catalog.dtos.ContentSearchFilter;
import com.cineconecta.platform.catalog.models.Content;
import com.cineconecta.platform.catalog.utils.TextNormalizer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.stereotype.Repository;

import java.text.Collator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

@Repository
public class ContentSearchRepository {
    /** Lo único que necesita una tarjeta: evita traer los episodios completos de las series. */
    private static final String[] CARD_FIELDS = {"title", "type", "year", "ageRating", "posterUrl", "genres"};

    private final MongoTemplate mongoTemplate;

    @Autowired
    public ContentSearchRepository(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    /**
     * Página de resultados accesibles. Devuelve entidades PARCIALES (solo los campos de la tarjeta):
     * no usar este resultado para nada más que construir tarjetas. El orden lo trae el Pageable.
     */
    public Page<Content> searchPublished(int maxAgeRating, ContentSearchFilter filter, Pageable pageable) {
        Criteria criteria = accessible(maxAgeRating);
        if (!filter.types().isEmpty()) {
            criteria = criteria.and("type").in(filter.types());                  // cualquiera de los tipos
        }
        if (!filter.genres().isEmpty()) {
            // Cualquiera de los géneros elegidos. Sin distinguir mayúsculas: hay contenidos guardados como
            // "Suspenso" y otros como "suspenso", y el usuario no debería ver resultados distintos.
            criteria = criteria.and("genres").in(filter.genres().stream()
                    .map(genre -> Pattern.compile("^" + escapeRegex(genre) + "$", Pattern.CASE_INSENSITIVE))
                    .toList());
        }
        if (!filter.audioLanguages().isEmpty()) {
            criteria = criteria.and("audioLanguages").in(filter.audioLanguages());   // cualquiera de los idiomas
        }
        if (filter.year() != null) {
            criteria = criteria.and("year").is(filter.year());
        }
        if (filter.title() != null) {
            String text = TextNormalizer.normalize(filter.title());
            if (!text.isEmpty()) {
                criteria = criteria.and("titleNormalized").regex(escapeRegex(text));   // "contiene", sin tildes ni mayúsculas
            }
        }

        Query pageQuery = new Query(criteria).with(pageable);
        pageQuery.fields().include(CARD_FIELDS);
        List<Content> content = mongoTemplate.find(pageQuery, Content.class);

        Criteria countCriteria = criteria;
        return PageableExecutionUtils.getPage(content, pageable,
                () -> mongoTemplate.count(new Query(countCriteria), Content.class));
    }

    /** Un contenido completo, solo si es accesible con esa clasificación máxima. */
    public Optional<Content> findPublishedById(String id, int maxAgeRating) {
        Query query = new Query(accessible(maxAgeRating).and("id").is(id));
        return Optional.ofNullable(mongoTemplate.findOne(query, Content.class));
    }

    /**
     * Géneros distintos de los contenidos accesibles con esa clasificación, para el filtro del catálogo.
     * "Drama" y "drama" cuentan como uno (se prefiere la forma con mayúscula inicial), ordenados en español.
     */
    public List<String> findPublishedGenres(int maxAgeRating) {
        Map<String, String> byKey = new HashMap<>();
        for (String genre : distinctPublished("genres", maxAgeRating)) {
            byKey.merge(genre.toLowerCase(Locale.ROOT), genre,
                    (current, other) -> Character.isUpperCase(other.charAt(0)) ? other : current);
        }
        return byKey.values().stream().sorted(Collator.getInstance(Locale.forLanguageTag("es"))).toList();
    }

    /** Idiomas de audio distintos de los contenidos accesibles con esa clasificación. */
    public List<String> findPublishedAudioLanguages(int maxAgeRating) {
        return distinctPublished("audioLanguages", maxAgeRating).stream().sorted().toList();
    }

    private List<String> distinctPublished(String field, int maxAgeRating) {
        return mongoTemplate.findDistinct(new Query(accessible(maxAgeRating)), field, Content.class, String.class)
                .stream().filter(value -> value != null && !value.isBlank()).toList();
    }

    /** La regla de acceso, escrita una sola vez: publicado y con clasificación que no excede el tope. */
    private static Criteria accessible(int maxAgeRating) {
        return Criteria.where("status").is(ContentStatus.PUBLISHED)
                .and("ageRating").lte(maxAgeRating);
    }

    /** El texto del usuario se busca literalmente: ningún carácter suyo actúa como expresión regular. */
    private static String escapeRegex(String text) {
        return text.replaceAll("[\\\\.*+?^${}()|\\[\\]]", "\\\\$0");
    }
}
