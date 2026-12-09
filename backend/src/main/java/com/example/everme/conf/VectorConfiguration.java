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
import org.springframework.jdbc.core.JdbcTemplate;

import com.example.everme.ai.Ai;

// 세션 원문과 장기기억의 VectorStore를 구성한다. DB 스키마는 자동 변경하지 않는다.
@Configuration(proxyBeanMethods = false)
public class VectorConfiguration {
  // 세션 원문 테이블을 검색할 벡터 저장소를 등록한다.
  @Bean("sessionMessageStore")
  PgVectorStore contextStore(JdbcTemplate jdbc, Ai ai) {
    return store(jdbc, ai, "session_messages");
  }

  // 장기기억 테이블을 검색할 벡터 저장소를 등록한다.
  @Bean("memoryStore")
  PgVectorStore memoryStore(JdbcTemplate jdbc, Ai ai) {
    return store(jdbc, ai, "vector_store");
  }

  // 지정한 테이블에 벡터 검색을 연결한다. DB 테이블과 인덱스는 자동 생성하지 않는다.
  private PgVectorStore store(JdbcTemplate jdbc, Ai ai, String table) {
    EmbeddingModel embeddings =
        new EmbeddingModel() {
          // 문장 목록을 공통 AI 기능으로 임베딩하고 입력 순서대로 결과를 묶는다.
          @Override
          public EmbeddingResponse call(EmbeddingRequest request) {
            List<float[]> vectors = ai.embed(request.getInstructions());
            List<Embedding> results = new ArrayList<Embedding>();
            for (int i = 0; i < vectors.size(); i++) results.add(new Embedding(vectors.get(i), i));
            return new EmbeddingResponse(results);
          }

          // 문서 본문 하나를 공통 AI 기능으로 임베딩한다.
          @Override
          public float[] embed(Document document) {
            return ai.embed(List.of(document.getText())).getFirst();
          }

          // 저장소와 모델에서 사용하는 벡터 차원 수 1536을 돌려준다.
          @Override
          public int dimensions() {
            return 1536;
          }
        };
    return PgVectorStore.builder(jdbc, embeddings)
        .vectorTableName(table)
        .idType(PgVectorStore.PgIdType.BIGSERIAL)
        .dimensions(1536)
        .initializeSchema(false)
        .vectorTableValidationsEnabled(false)
        .build();
  }
}
