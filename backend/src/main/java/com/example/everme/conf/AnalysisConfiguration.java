package com.example.everme.conf;

import java.io.IOException;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;


import com.example.everme.ai.AiSchemas;
import com.example.everme.clone.support.Catalog;
import com.fasterxml.jackson.databind.ObjectMapper;

// 일반 백엔드 분석에 필요한 명세만 등록하며 DB 초기화와 실험 복구는 실행하지 않는다.
@Configuration(proxyBeanMethods = false)
public class AnalysisConfiguration {
  // 분석·평가·대화에서 사용할 AI 응답 형식 객체를 등록한다.
  @Bean
  AiSchemas analysisSchemas() {
    return new AiSchemas();
  }

  // 140개 분석 요소가 담긴 카탈로그를 읽고 검증해 등록한다.
  @Bean
  Catalog analysisCatalog(ObjectMapper json) throws IOException {
    return Catalog.load(json);
  }
}
