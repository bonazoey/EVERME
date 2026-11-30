package com.example.everme.conf;

import java.io.IOException;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import com.example.everme.ai.AiSchemas;
import com.example.everme.support.Catalog;
import com.fasterxml.jackson.databind.ObjectMapper;

// 일반 백엔드 분석에 필요한 명세만 등록하며 DB 초기화와 실험 복구는 실행하지 않는다.
@Configuration(proxyBeanMethods = false)
@Profile("!clone-lab")
public class AnalysisConfiguration {
  // 분석 출력 JSON 스키마를 등록한다.
  @Bean
  AiSchemas analysisSchemas() {
    return new AiSchemas();
  }

  // 검증된 140개 요소 카탈로그를 읽는다.
  @Bean
  Catalog analysisCatalog(ObjectMapper json) throws IOException {
    return Catalog.load(json);
  }
}
