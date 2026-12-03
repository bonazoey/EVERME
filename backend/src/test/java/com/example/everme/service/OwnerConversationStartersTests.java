package com.example.everme.service;

import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.dao.ProfileDao;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.SessionDao;
import com.example.everme.entity.CloneAssessments;
import com.example.everme.entity.CloneAssessmentDomains;
import com.example.everme.support.Catalog;
import com.example.everme.support.MessageWriter;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.Arrays;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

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
    service = new OwnerConversationService(mock(SessionDao.class), messages,  records,
        json, mock(TransactionTemplate.class), Catalog.load(json), new AiSchemas(), ai,
        mock(MessageWriter.class), mock(ContextService.class), mock(MemoryService.class), dao);
  }

  @AfterEach
  void doesNotCallAiOrReadRecentConversations() {
    verifyNoInteractions(ai, messages);
  }

  private void assessment(String email, long id, List<CloneAssessmentDomains> domains) {
    CloneAssessments assessment = new CloneAssessments();
    assessment.setId(id);
    when(dao.selectLatestCloneAssessment(email)).thenReturn(assessment);
    when(dao.selectAllCloneAssessmentDomains(id)).thenReturn(domains);
  }

  private CloneAssessmentDomains domain(List<Object> entries) {
    CloneAssessmentDomains domain = new CloneAssessmentDomains();
    domain.setMissingInformation(entries);
    return domain;
  }

  @Test
  void returnsEmptyWithoutAssessment() {
    assertEquals(List.of(), service.conversationStarters("owner"));
    verify(dao).selectLatestCloneAssessment("owner");
    verify(dao, never()).selectAllCloneAssessmentDomains(anyLong());
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 1, 2, 3, 4})
  void returnsOnlyStoredQuestionsUpToThreeInOrder(int count) {
    List<Object> entries = new ArrayList<>();
    List<String> expected = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      entries.add(Map.of("type", "suggestedQuestion", "text", "질문 " + i + "?"));
      if (i < 3) expected.add("질문 " + i + "?");
    }
    assessment("owner", 7L, List.of(domain(entries)));
    assertEquals(expected, service.conversationStarters("owner"));
  }

  @Test
  void ignoresDescriptionsMalformedItemsAndDuplicatesAcrossDomains() {
    CloneAssessmentDomains first = domain(Arrays.asList(null, "legacy", 42,
        Map.of("type", "missingInformation", "text", "추천할 질문이 아닌 설명"),
        Map.of("text", "type 없음"), Map.of("type", "suggestedQuestion"),
        Map.of("type", "suggestedQuestion", "text", 123),
        Map.of("type", "suggestedQuestion", "text", "  "),
        Map.of("type", "suggestedQuestion", "text", "  첫 질문?  ")));
    CloneAssessmentDomains second = domain(List.of(
        Map.of("type", "suggestedQuestion", "text", "첫 질문?"),
        Map.of("type", "suggestedQuestion", "text", "둘째 질문?")));
    assessment("owner", 7L, List.of(domain(null), first, second));
    assertEquals(List.of("첫 질문?", "둘째 질문?"), service.conversationStarters("owner"));
  }

  @Test
  void readsOnlyTheRequestedMembersAssessment() {
    assessment("owner", 7L, List.of(domain(List.of(Map.of("type", "suggestedQuestion", "text", "본인 질문?")))));
    assessment("other", 8L, List.of(domain(List.of(Map.of("type", "suggestedQuestion", "text", "다른 회원 질문?")))));
    assertEquals("본인 질문?", service.conversationStarters("owner").getFirst());
    verify(dao, never()).selectLatestCloneAssessment("other");
    verify(dao, never()).selectAllCloneAssessmentDomains(8L);
  }

  @Test
  void readsUpdatedQuestionsOnTheNextRequest() {
    assessment("owner", 7L, List.of(domain(List.of(Map.of("type", "suggestedQuestion", "text", "이전 질문?")))));
    assertEquals("이전 질문?", service.conversationStarters("owner").getFirst());
    assessment("owner", 8L, List.of(domain(List.of(Map.of("type", "suggestedQuestion", "text", "새 질문?")))));
    assertEquals("새 질문?", service.conversationStarters("owner").getFirst());
  }
}
