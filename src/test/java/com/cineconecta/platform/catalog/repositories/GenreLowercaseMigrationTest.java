package com.cineconecta.platform.catalog.repositories;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GenreLowercaseMigrationTest {

    @Mock
    private MongoTemplate mongoTemplate;

    private ApplicationRunner migration() {
        return new GenreLowercaseMigration().genreLowercaseMigrationRunner(mongoTemplate);
    }

    @Test
    void lowercasesAndDeduplicatesTheGenresOfContentsThatStillHaveUppercase() throws Exception {
        Document legacy = new Document("_id", "c1").append("genres", List.of("Drama", "drama", "Ciencia ficción"));
        when(mongoTemplate.find(any(Query.class), eq(Document.class), eq("contents"))).thenReturn(List.of(legacy));

        migration().run(null);

        ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
        ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
        verify(mongoTemplate).updateFirst(query.capture(), update.capture(), eq("contents"));
        assertEquals("c1", query.getValue().getQueryObject().get("_id"));
        assertEquals(List.of("drama", "ciencia ficción"), ((Document) update.getValue().getUpdateObject().get("$set")).get("genres"));
    }

    @Test
    void doesNothingWhenEveryGenreIsAlreadyLowercase() throws Exception {
        when(mongoTemplate.find(any(Query.class), eq(Document.class), eq("contents"))).thenReturn(List.of());

        migration().run(null);

        verify(mongoTemplate, never()).updateFirst(any(Query.class), any(Update.class), eq("contents"));
    }
}
