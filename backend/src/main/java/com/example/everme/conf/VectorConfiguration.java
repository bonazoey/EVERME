package com.example.everme.conf;

import java.util.ArrayList;
import java.util.List;

import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;

import com.example.everme.ai.Ai;

// 세션 원문과 장기기억의 VectorStore를 구성한다. DB 스키마는 자동 변경하지 않는다.
@Configuration(proxyBeanMethods = false)
@Profile("!clone-lab")
public class VectorConfiguration {
  // 최근 세션 원문 검색용 저장소를 등록한다.
  @Bean("sessionMessageStore")
  PgVectorStore contextStore(JdbcTemplate jdbc, Ai ai) {
    return store(jdbc, ai, "session_messages");
  }

  // 장기기억 검색용 저장소를 별도로 등록한다.
  @Bean("memoryStore")
  PgVectorStore memoryStore(JdbcTemplate jdbc, Ai ai) {
    return store(jdbc, ai, "vector_store");
  }

  private PgVectorStore store(JdbcTemplate jdbc, Ai ai, String table) {
    EmbeddingModel embeddings =
        new EmbeddingModel() {
          @Override
          public EmbeddingResponse call(EmbeddingRequest request) {
            List<float[]> vectors = ai.embed(request.getInstructions());
            List<Embedding> results = new ArrayList<Embedding>();
            for (int i = 0; i < vectors.size(); i++) results.add(new Embedding(vectors.get(i), i));
            return new EmbeddingResponse(results);
          }

          @Override
          public float[] embed(Document document) {
            return ai.embed(List.of(document.getText())).getFirst();
          }

          @Override
          public int dimensions() {
            return 1536;
          }
        };
    return PgVectorStore.builder(jdbc, embeddings)
        .schemaName("clone_lab")
        .vectorTableName(table)
        .idType(PgVectorStore.PgIdType.BIGSERIAL)
        .dimensions(1536)
        .initializeSchema(false)
        .vectorTableValidationsEnabled(false)
        .build();
  }
}
