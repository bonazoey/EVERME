package com.example.everme.service;

import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.ProfileDao;
import com.example.everme.dao.SessionDao;
import com.example.everme.support.Catalog;
import com.example.everme.support.MessageWriter;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OwnerMemberInformationTests {
    @ParameterizedTest
    @CsvSource({"false,false", "false,true", "true,false", "true,true"})
    void passesOnlyAuthenticatedMembersInformationToBothAnswerPaths(boolean streaming, boolean empty) {
        MemberDataService records = mock(MemberDataService.class);
        MemoryService memory = mock(MemoryService.class);
        Ai ai = mock(Ai.class);
        AiSchemas schemas = mock(AiSchemas.class);
        Map<String, Object> member = new HashMap<>();
        member.put("information", empty ? null : "{\"basicFacts\":{\"name\":\"테스트\"},\"overview\":\"저장된 요약\"}");
        member.put("password", "must-not-be-in-model-input");
        when(records.requireMember("owner@example.com")).thenReturn(member);
        when(memory.ownerRelated("owner@example.com", null, "내 이름이 뭐야?")).thenReturn(List.of());
        when(schemas.ownerReplyWithClassification()).thenReturn(Map.of());
        RuntimeException stop = new RuntimeException("stop before external AI call");
        org.mockito.stubbing.Answer<Ai.Result> inspect = invocation -> {
            Map<?, ?> input = invocation.getArgument(2);
            Map<?, ?> information = (Map<?, ?>) input.get("memberInformation");
            assertNotNull(information);
            if (empty) assertTrue(information.isEmpty());
            else assertEquals(Map.of("name", "테스트"), information.get("basicFacts"));
            assertFalse(input.containsKey("password"));
            assertFalse(information.containsKey("password"));
            throw stop;
        };
        when(ai.structured(eq("answer"), anyString(), anyMap(), anyMap())).thenAnswer(inspect);
        when(ai.streamStructured(eq("answer"), anyString(), anyMap(), anyMap(), any())).thenAnswer(inspect);
        OwnerConversationService service = new OwnerConversationService(mock(SessionDao.class), mock(MessageDao.class),
                records, new ObjectMapper(), mock(TransactionTemplate.class), mock(Catalog.class), schemas, ai,
                mock(MessageWriter.class), mock(ContextService.class), memory, mock(ProfileDao.class));

        assertSame(stop, assertThrows(RuntimeException.class, () -> service.message(
                "owner@example.com", null, null, "내 이름이 뭐야?", List.of(), null,
                streaming ? delta -> {} : null, () -> false)));
        verify(records).requireMember("owner@example.com");
    }
}
