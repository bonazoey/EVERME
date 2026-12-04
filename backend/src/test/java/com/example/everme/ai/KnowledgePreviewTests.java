package com.example.everme.ai;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import com.example.everme.common.JsonUtils;
import com.example.everme.service.ConversationKnowledgeService;
import com.example.everme.service.AnalysisService;
import com.example.everme.support.Catalog;
import com.example.everme.support.KnowledgeToolSession;
import com.fasterxml.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class KnowledgePreviewTests {
  @Test
  void longResultsRequireReadingAndReadReturnsWholePair() {
    ConversationKnowledgeService retrieval = mock(ConversationKnowledgeService.class);
    CloneTools tools = new CloneTools(mock(AnalysisService.class), mock(Catalog.class), new AiSchemas(), retrieval);
    when(retrieval.searchRecords(eq("owner"), eq("owner"), isNull(), eq(4), anyString(), anyList(), eq(false), eq(0)))
        .thenReturn(List.of(Map.of("id", "1", "session_id", 7L, "content", "사과", "kind", "RAW",
            "user_text", "사과", "assistant_text", "긴답".repeat(500), "similarity", 0.7)));
    KnowledgeToolSession session = tools.knowledgeSession("owner", "owner", 7L, 4, false);
    ObjectMapper json = new ObjectMapper();
    List<Object> items = JsonUtils.list(JsonUtils.parse(json, session.tools().get("searchOwnerRecords").call(
        "{\"query\":\"과일\",\"keywords\":[],\"scope\":\"ALL\",\"cursor\":\"\"}")));
    assertEquals(300, JsonUtils.text(JsonUtils.path(items.getFirst(), "assistantText")).length());
    assertTrue(JsonUtils.bool(JsonUtils.path(items.getFirst(), "requiresRead")));
    when(retrieval.readConversation("owner", "owner", false, 4, 1L, 0, 0))
        .thenReturn(List.of(Map.of("id", "1", "messageId", "1", "userText", "사과", "assistantText", "긴답".repeat(500))));
    List<Object> read = JsonUtils.list(JsonUtils.parse(json, session.tools().get("readConversation").call("{\"messageId\":\"1\",\"beforePairs\":0,\"afterPairs\":0}")));
    assertEquals(1000, JsonUtils.text(JsonUtils.path(read.getFirst(), "assistantText")).length());
    assertFalse(JsonUtils.bool(JsonUtils.path(read.getFirst(), "requiresRead")));
  }
}
