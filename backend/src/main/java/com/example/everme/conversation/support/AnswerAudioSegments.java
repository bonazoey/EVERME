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
      int end = segments.isEmpty() ? findFirstSegmentEnd(answer, true) : Math.min(start + 320, answer.length());
      if (!segments.isEmpty() && end < answer.length()) {
        int boundary = -1;
        for (int i = start; i < end; i++) {
          char c = answer.charAt(i);
          if (c == '\n' || (".!?。！？".indexOf(c) >= 0 && Character.isWhitespace(answer.charAt(i + 1))))
            boundary = i + 1;
        }
        if (boundary > start) end = boundary;
        else {
          int space = answer.lastIndexOf(' ', end - 1);
          if (space > start + 160) end = space + 1;
          else if (Character.isHighSurrogate(answer.charAt(end - 1))) end--;
        }
      }
      segments.add(answer.substring(start, end));
      start = end;
    }
    return segments;
  }
}
