package com.cineconecta.platform.catalog.repositories;

import com.cineconecta.platform.catalog.utils.DtoLists;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import java.util.List;

/**
 * Pasa a minúsculas los géneros guardados con mayúsculas por scripts de datos anteriores.
 *
 * <p>La aplicación guarda los géneros en minúsculas ({@code ContentMetadata}) y el filtro del catálogo
 * los compara exactos, para usar el índice {@code ix_contents_status_genres_age}. Un contenido con
 * "Drama" no aparecería al filtrar por "drama". La pantalla los muestra con mayúscula inicial.</p>
 *
 * <p>Idempotente: solo toca contenidos que todavía tienen algún género con mayúsculas.</p>
 */
@Configuration
class GenreLowercaseMigration {

    private static final Logger log = LoggerFactory.getLogger(GenreLowercaseMigration.class);

    static final String COLLECTION = "contents";

    @Bean
    ApplicationRunner genreLowercaseMigrationRunner(MongoTemplate mongoTemplate) {
        return _ -> {
            Query withUppercase = Query.query(Criteria.where("genres").regex("[A-ZÁÉÍÓÚÑÜ]"));
            withUppercase.fields().include("genres");
            int migrated = 0;
            for (Document content : mongoTemplate.find(withUppercase, Document.class, COLLECTION)) {
                List<String> lowercase = DtoLists.cleanLowercase(content.getList("genres", String.class));
                mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(content.get("_id"))),
                        new Update().set("genres", lowercase), COLLECTION);
                migrated += 1;
            }
            if (migrated > 0) {
                log.info("Géneros pasados a minúsculas en {} contenidos", migrated);
            }
        };
    }
}
