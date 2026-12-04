package com.example.everme.support;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class KnowledgeToolSessionTests {
  @Test
  void limitsSearchesAndCachesRepeatedCallsWithoutSpendingBudget() {
    KnowledgeToolSession session = new KnowledgeToolSession();
    AtomicInteger executions = new AtomicInteger();
    for (int i = 0; i < 10; i++) assertEquals("ok", session.invoke("searchOwnerRecords", "same", () -> { executions.incrementAndGet(); return "ok"; }));
    assertEquals(1, executions.get());
    session.invoke("searchOwnerRecords", "second", () -> "ok");
    session.invoke("searchViewerHistory", "third", () -> "ok");
    assertTrue(session.invoke("searchOwnerRecords", "fourth", () -> "should not execute").contains("limited"));
    assertEquals("read", session.invoke("readConversation", "1", () -> "read"));
  }

  @Test
  void cursorAndReadPermissionsCannotCrossQueryOrParticipantScope() {
    KnowledgeToolSession session = new KnowledgeToolSession();
    String cursor = session.cursor("fruit", 8);
    assertEquals(8, session.offset(cursor, "fruit"));
    assertThrows(RuntimeException.class, () -> session.offset(cursor, "health"));
    assertThrows(RuntimeException.class, () -> new KnowledgeToolSession().offset(cursor, "fruit"));
    session.allow("101", true);
    assertTrue(session.canRead("101", true));
    assertFalse(session.canRead("101", false));
  }
}
