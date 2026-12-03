package com.example.everme.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.dao.MemberDao;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.ProfileDao;
import com.example.everme.dao.SessionDao;
import com.example.everme.support.Catalog;
import com.example.everme.support.Validation;
import com.fasterxml.jackson.databind.ObjectMapper;

class ProfileReadTests {
  // 초기 행이 없어도 조회는 INSERT 없이 140개 요소를 미수집 상태로 반환한다.
  @Test
  void missingProfileCanBeReadWithoutCreatingRows() throws Exception {
    MemberDao members = mock(MemberDao.class);
    ProfileDao profiles = mock(ProfileDao.class);
    MessageDao messages = mock(MessageDao.class);
    TransactionTemplate transactions = mock(TransactionTemplate.class);
    AnalysisService service = new AnalysisService(members, mock(SessionDao.class), messages,
        mock(MemberDataService.class), new ObjectMapper(), transactions, Catalog.load(new ObjectMapper()),
        mock(AiSchemas.class), mock(Ai.class), mock(Validation.class), profiles, mock(MemoryService.class));

    Map<String, Object> result = service.getProfile("reader@example.invalid");

    assertEquals(140, result.size());
    for (Object value : result.values()) {
      Map<?, ?> element = (Map<?, ?>) value;
      assertTrue(element.containsKey("score"));
      assertNull(element.get("score"));
      assertEquals(0, element.get("weight"));
    }
    verifyNoInteractions(members, messages, transactions);
    for (var invocation : mockingDetails(profiles).getInvocations()) {
      assertTrue(invocation.getMethod().getName().startsWith("select"),
          "프로필 조회 중에는 DB를 변경하지 않아야 한다.");
    }
  }
}
