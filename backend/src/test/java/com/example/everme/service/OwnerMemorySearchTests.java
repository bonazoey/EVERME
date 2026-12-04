package com.example.everme.service;

import com.example.everme.ai.Ai;
import com.example.everme.dao.MemoryDao;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.SessionDao;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class OwnerMemorySearchTests {
    private Document document(String text, double score, String session) {
        return Document.builder().text(text).score(score)
                .metadata(Map.of("user_text", text, "session_id", session)).build();
    }

    @Test
    void mergesBothStoresByScoreBeforeDeduplicatingAndLimiting() {
        PgVectorStore recent = mock(PgVectorStore.class);
        PgVectorStore archived = mock(PgVectorStore.class);
        MessageDao messages = mock(MessageDao.class);
        MemoryDao memories = mock(MemoryDao.class);
        when(messages.selectAllRecentOwnerMessages("owner")).thenReturn(List.of(Map.of("id", 1L)));
        when(memories.selectActiveArchivedMessageIds("owner")).thenReturn(List.of("2"));
        List<Document> recentResults = new ArrayList<>();
        recentResults.add(document("current room", 1, "99"));
        recentResults.add(document("duplicate", .95, "1"));
        recentResults.add(document(" ", .94, "1"));
        for (int i = 0; i < 17; i++) recentResults.add(document("recent-" + i, .8 - i * .01, "1"));
        when(recent.similaritySearch(any(SearchRequest.class))).thenReturn(recentResults);
        when(archived.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(
                document("hamburger", .99, "2"), document("duplicate", .7, "2")));
        MemoryService service = new MemoryService(recent, archived, mock(SessionDao.class), messages, memories, mock(Ai.class));

        List<String> result = service.ownerRelated("owner", 99L, "preferences");

        assertEquals(15, result.size());
        assertEquals("hamburger", result.get(0));
        assertEquals("duplicate", result.get(1));
        assertEquals(1, result.stream().filter("duplicate"::equals).count());
        assertFalse(result.contains("current room"));
        assertFalse(result.contains(" "));
        for (PgVectorStore store : List.of(recent, archived)) {
            ArgumentCaptor<SearchRequest> request = ArgumentCaptor.forClass(SearchRequest.class);
            verify(store).similaritySearch(request.capture());
            assertEquals(20, request.getValue().getTopK());
            assertTrue(request.getValue().getFilterExpression().toString().contains("99"));
        }
    }

    @Test
    void carriesQuestionAndShortAnswerTogetherUsingOriginalMessageId() {
        PgVectorStore recent = mock(PgVectorStore.class);
        PgVectorStore archived = mock(PgVectorStore.class);
        MessageDao messages = mock(MessageDao.class);
        when(messages.selectAllRecentOwnerMessages("owner")).thenReturn(List.of(Map.of("id", 10L)));
        // 장기기억의 벡터 행 ID가 아닌 원본 message_id로 문맥을 조회해야 한다.
        Document anchor = Document.builder().id("900").text("나는 게임을 좋아한다").score(.9)
                .metadata(Map.of("message_id", "10", "session_id", "1", "user_text", "나는 게임을 좋아한다")).build();
        MemoryDao memories = mock(MemoryDao.class);
        when(memories.selectActiveArchivedMessageIds("owner")).thenReturn(List.of("10"));
        when(archived.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(anchor));
        when(messages.selectAllOwnerSearchContexts("owner", List.of(10L), 99L)).thenReturn(List.of(
                Map.of("anchor_id", 10L, "id", 10L, "session_id", 1L,
                        "user_text", "나는 게임을 좋아한다", "assistant_text", "어떤 게임 좋아해?"),
                Map.of("anchor_id", 10L, "id", 11L, "session_id", 1L,
                        "user_text", "gta6", "assistant_text", "어떤 점이 기대돼?")));
        MemoryService service = new MemoryService(recent, archived, mock(SessionDao.class), messages, memories, mock(Ai.class));

        List<String> result = service.ownerRelated("owner", 99L, "내가 무슨 게임을 좋아해?");

        assertEquals(1, result.size());
        assertTrue(result.get(0).contains("USER (): 나는 게임을 좋아한다"));
        assertTrue(result.get(0).contains("ASSISTANT (): 어떤 게임 좋아해?"));
        assertTrue(result.get(0).contains("USER (): gta6"));
        assertTrue(result.get(0).indexOf("어떤 게임 좋아해?") < result.get(0).indexOf("gta6"));
        verify(messages).selectAllOwnerSearchContexts("owner", List.of(10L), 99L);
    }

    @Test
    void emptyHistoryNeedsNoVectorSearch() {
        PgVectorStore recent = mock(PgVectorStore.class);
        PgVectorStore archived = mock(PgVectorStore.class);
        MemoryService service = new MemoryService(recent, archived, mock(SessionDao.class),
                mock(MessageDao.class), mock(MemoryDao.class), mock(Ai.class));
        assertTrue(service.ownerRelated("owner", null, "question").isEmpty());
        verifyNoInteractions(recent, archived);
    }
}
