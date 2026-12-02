package com.example.everme.service;

import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.dao.ProfileDao;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.SessionDao;
import com.example.everme.dao.RunDao;
import com.example.everme.entity.CloneAssessments;
import com.example.everme.entity.CloneAssessmentDomains;
import com.example.everme.support.Catalog;
import com.example.everme.support.MessageWriter;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SuppressWarnings("unchecked")
class OwnerConversationStartersTests {
  private ProfileDao dao;
  private MessageDao messages;
  private MemberDataService records;
  private Ai ai;
  private OwnerConversationService service;

  @BeforeEach
  void setup() throws Exception {
    dao = mock(ProfileDao.class);
    messages = mock(MessageDao.class);
    records = mock(MemberDataService.class);
    ai = mock(Ai.class);
    ObjectMapper json = new ObjectMapper();
    service = new OwnerConversationService(mock(SessionDao.class), messages, mock(RunDao.class), records,
        json, mock(TransactionTemplate.class), Catalog.load(json), new AiSchemas(), ai,
        mock(MessageWriter.class), mock(ContextService.class), mock(MemoryService.class), dao);
  }

  @Test
  void conversationStartersUseAssessmentGapsAndRecentMessages() {
    CloneAssessments assessment = new CloneAssessments();
    assessment.setId(7L);
    CloneAssessmentDomains domain = new CloneAssessmentDomains();
    domain.setMissingInformation(List.of(Map.of("type", "missingInformation", "text", "기다림에 대한 경험")));
    when(dao.selectLatestCloneAssessment("owner")).thenReturn(assessment);
    when(dao.selectAllCloneAssessmentDomains(7L)).thenReturn(List.of(domain));
    when(messages.selectAllRecentOwnerMessages("owner")).thenReturn(List.of(Map.of("user_text", "기다릴 때 산책했어")));
    when(ai.structured(eq("generation"), anyString(), anyMap(), anyMap())).thenReturn(new Ai.Result(
        Map.of("questions", List.of("산책하며 어떤 생각을 했나요?", "최근 기억에 남은 기다림이 있나요?", "요즘 즐기는 일은 무엇인가요?")),
        "mock", 0, 0, 0));

    assertEquals(3, service.conversationStarters("owner").size());
    ArgumentCaptor<Map<String, Object>> input = ArgumentCaptor.forClass(Map.class);
    verify(ai).structured(eq("generation"), anyString(), input.capture(), anyMap());
    assertEquals(List.of("기다림에 대한 경험"), input.getValue().get("analysisGaps"));
    assertEquals(List.of("기다릴 때 산책했어"), input.getValue().get("recentUserMessages"));
  }

  @Test
  void conversationStartersGenerateWithoutAssessment() {
    when(records.personalityPrompt("owner")).thenReturn("차분하고 담백하게 대화하세요.");
    when(ai.structured(eq("generation"), anyString(), anyMap(), anyMap())).thenReturn(new Ai.Result(
        Map.of("questions", List.of("오늘 어땠나요?", "기억에 남은 순간은요?", "요즘 관심사는 무엇인가요?")),
        "mock", 0, 0, 0));

    assertEquals(3, service.conversationStarters("owner").size());
    ArgumentCaptor<Map<String, Object>> input = ArgumentCaptor.forClass(Map.class);
    ArgumentCaptor<String> instructions = ArgumentCaptor.forClass(String.class);
    verify(ai).structured(eq("generation"), instructions.capture(), input.capture(), anyMap());
    assertEquals(List.of(), input.getValue().get("analysisGaps"));
    assertEquals(List.of(), input.getValue().get("recentUserMessages"));
    assertTrue(instructions.getValue().contains("차분하고 담백하게 대화하세요."));
  }

}
