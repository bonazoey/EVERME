package com.example.everme.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.everme.dao.MemoryDao;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.SessionDao;
import com.example.everme.dao.MemberDao;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSender;

class MemberDataExportTest {
    @Test
    void exportsOnlyAuthenticatedMembersSelectedRecords() {
        SessionDao sessions = mock(SessionDao.class);
        MessageDao messages = mock(MessageDao.class);
        MemoryDao memories = mock(MemoryDao.class);
        when(sessions.selectAllOwnerSessions("owner@example.com"))
                .thenReturn(List.of(Map.of("id", 12L, "topic", "내 이야기")));
        when(messages.selectAllSessionMessages(12L))
                .thenReturn(List.of(Map.of("id", 34L, "user_text", "안녕", "assistant_text", "반가워")));
        when(memories.selectExportMemories("owner@example.com"))
                .thenReturn(List.of(Map.of("id", 56L, "content", "저장된 기억")));

        Map<String, Object> exported = new MemberService(mock(MemberDao.class), sessions, messages, memories,
                mock(JavaMailSender.class), "", "http://localhost:3000").exportData("owner@example.com");

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> conversations = (List<Map<String, Object>>) exported.get("conversations");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> turns = (List<Map<String, Object>>) conversations.get(0).get("messages");
        assertEquals("내 이야기", conversations.get(0).get("title"));
        assertEquals("안녕", turns.get(0).get("user"));
        assertEquals("반가워", turns.get(0).get("assistant"));
        assertEquals(1, ((List<?>) exported.get("memories")).size());
        verify(sessions).selectAllOwnerSessions("owner@example.com");
        verify(memories).selectExportMemories("owner@example.com");
    }
}
