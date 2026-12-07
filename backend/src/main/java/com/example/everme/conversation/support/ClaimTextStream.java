package com.example.everme.conversation.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// 대변인 답변 JSON 조각에서 문장(claims[].text)만 골라 지금까지의 초안 전체를 알린다.
// 답변 스키마에서 "text" 키는 claims 문장에만 있다. 초안은 검증 전이라 화면에 "확인 전"으로만 보여 주고,
// 검증을 마친 답변(done)이 오면 화면이 초안을 바꿔 끼운다. 해석하지 못한 조각은 무시한다(초안은 보조 표시라 답변 생성을 막지 않는다).
public final class ClaimTextStream {
  private static final Pattern TEXT = Pattern.compile("\"text\"\\s*:\\s*\"");
  private final ObjectMapper json;
  private final Consumer<String> output;
  private final StringBuilder raw = new StringBuilder();
  private String last = "";

  public ClaimTextStream(ObjectMapper json, Consumer<String> output) {
    this.json = json;
    this.output = output;
  }

  public void accept(String chunk) {
    raw.append(chunk);
    List<String> texts = new ArrayList<>();
    Matcher match = TEXT.matcher(raw);
    int from = 0;
    while (from < raw.length() && match.find(from)) {
      int start = match.end();
      int end = start;
      boolean closed = false;
      while (end < raw.length()) {
        char value = raw.charAt(end);
        if (value == '"') {
          closed = true;
          break;
        }
        if (value == '\\') {
          // 끝이 잘린 이스케이프는 다음 조각이 올 때까지 기다린다.
          int size = end + 1 < raw.length() && raw.charAt(end + 1) == 'u' ? 6 : 2;
          if (end + size > raw.length()) break;
          end += size;
        } else {
          end++;
        }
      }
      String decoded = decode(raw.substring(start, end));
      if (decoded == null) break;
      if (!decoded.isBlank()) texts.add(decoded);
      if (!closed) break;
      from = end + 1;
    }
    String draft = String.join(" ", texts);
    if (!draft.equals(last)) {
      last = draft;
      output.accept(draft);
    }
  }

  private String decode(String escaped) {
    try {
      return json.readValue("\"" + escaped + "\"", String.class);
    } catch (Exception unreadable) {
      return null;
    }
  }
}
