package com.example.everme.conversation.support;

import java.util.ArrayList;
import java.util.List;

// 생성 중인 답변과 저장된 답변에 동일한 첫 음성 구간 경계를 적용한다.
public final class AnswerAudioSegments {
  private AnswerAudioSegments() {}

  public static int findFirstSegmentEnd(String text, boolean complete) {
    int limit = Math.min(160, text.length());
    for (int i = 0; i < limit; i++) {
      char c = text.charAt(i);
      if ((c == '\n' || (".!?。！？".indexOf(c) >= 0 && i + 1 < text.length()
          && Character.isWhitespace(text.charAt(i + 1)))) && !text.substring(0, i + 1).isBlank())
        return i + 1;
    }
    if (text.length() <= 160) return complete ? text.length() : -1;
    int space = text.lastIndexOf(' ', limit - 1);
    if (space > limit / 2) return space + 1;
    return Character.isHighSurrogate(text.charAt(limit - 1)) ? limit - 1 : limit;
  }

  public static List<String> split(String answer) {
    List<String> segments = new ArrayList<>();
    int start = 0;
    while (start < answer.length() && !answer.substring(start).isBlank()) {
      int end = start + findFirstSegmentEnd(answer.substring(start), true);
      segments.add(answer.substring(start, end));
      start = end;
    }
    return segments;
  }
}
