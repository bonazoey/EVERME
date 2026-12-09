package com.example.everme.conversation.support;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import com.example.everme.exception.ApiException;
import com.example.everme.common.Log;
import org.springframework.ai.tool.ToolCallback;

// 한 질문의 도구 예산·원문 읽기 범위·페이지 커서를 서버에서 관리한다.
public final class KnowledgeToolSession {
  private final Map<String, ToolCallback> tools = new HashMap<>();
  private final Map<String, String> cache = new HashMap<>();
  private final Map<String, Map<String, Object>> cursors = new HashMap<>();
  private final Set<String> readable = new HashSet<>();
  private final Map<String, Object> originals = new HashMap<>();
  private int calls;
  private int searches;
  private final long startedAt = System.nanoTime();

  public void registerTool(ToolCallback tool) { tools.put(tool.getToolDefinition().name(), tool); }
  public Map<String, ToolCallback> tools() { return Map.copyOf(tools); }
  public boolean isBudgetExhausted() { return calls >= 6 || System.nanoTime() - startedAt > 120_000_000_000L; }

  public String invoke(String name, String arguments, Supplier<String> action) {
    String key = name + ":" + arguments;
    if (cache.containsKey(key)) return cache.get(key);
    if (isBudgetExhausted() || (name.startsWith("search") && searches >= 3))
      return "{\"limited\":true,\"message\":\"검색 예산을 사용했습니다. 확인한 근거로 답하거나 정보 부족을 안내하세요.\"}";
    calls++;
    if (name.startsWith("search")) searches++;
    long start = System.nanoTime();
    String result = action.get(); cache.put(key, result);
    org.slf4j.LoggerFactory.getLogger(KnowledgeToolSession.class).info(
        "knowledge_tool req={} tool={} calls={} searches={} elapsedMs={}", Log.requestNumber(), name, calls, searches, (System.nanoTime() - start) / 1_000_000);
    return result;
  }

  public void allow(String id, boolean viewer) { readable.add((viewer ? "viewer:" : "owner:") + id); }
  public void preserve(String id, Object item) { originals.put(id, item); }
  public boolean canRead(String id, boolean viewer) { return readable.contains((viewer ? "viewer:" : "owner:") + id); }

  public String createCursor(String queryKey, int offset) {
    String token = UUID.randomUUID().toString();
    cursors.put(token, Map.of("query", queryKey, "offset", offset)); return token;
  }
  public int resolveCursorOffset(String cursor, String queryKey) {
    if (cursor == null || cursor.isBlank()) return 0;
    Map<String, Object> page = cursors.get(cursor);
    if (page == null || !queryKey.equals(page.get("query"))) throw ApiException.badGateway("검색 커서가 유효하지 않습니다.");
    return (Integer) page.get("offset");
  }
}
