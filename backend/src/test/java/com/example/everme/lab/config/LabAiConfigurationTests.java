package com.example.everme.lab.config;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.ai.openai.*;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.example.everme.lab.ai.LabAi;
import com.example.everme.lab.ai.LabResponsesChatModel;
import com.example.everme.lab.ai.OpenAiLabClient;
import com.example.everme.lab.common.LabJson;
import com.fasterxml.jackson.databind.ObjectMapper;

class LabAiConfigurationTests {
  @Test
  void labWiresQualifiedSpringAiModelsWithoutMakingRequests() {
    new ApplicationContextRunner()
        .withUserConfiguration(LabAiConfiguration.class, OpenAiLabClient.class)
        .withBean(ObjectMapper.class, ObjectMapper::new)
        .withPropertyValues(
            "spring.profiles.active=clone-lab",
            "lab.api-key=",
            "lab.api-base=http://127.0.0.1:1/v1",
            "lab.generation-model=gpt-6.1-sol",
            "lab.analysis-model=gpt-6.1-sol",
            "lab.answer-model=gpt-6.1-terra",
            "lab.embedding-model=text-embedding-3-small")
        .run(
            context -> {
              assertNull(context.getStartupFailure());
              assertInstanceOf(OpenAiChatModel.class, context.getBean("labChatModel"));
              assertInstanceOf(OpenAiEmbeddingModel.class, context.getBean("labEmbeddingModel"));
              assertInstanceOf(
                  LabResponsesChatModel.class, context.getBean("labResponsesChatModel"));
              assertEquals(1, context.getBeansOfType(LabAi.class).size());
              assertEquals(
                  "spring-ai",
                  LabJson.text(context.getBean(LabAi.class).models().get("framework")));
              assertFalse(LabJson.bool(context.getBean(LabAi.class).models().get("keyConfigured")));
            });
  }
}
