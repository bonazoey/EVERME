package com.example.everme.conversation.support;

import java.util.ArrayList;
import java.util.List;

// 생성 중인 답변과 저장된 답변에 동일한 음성 구간 경계를 적용한다.
// 첫 구간은 짧게 끊어 첫 소리를 빨리 내고, 나머지 구간은 첫 구간을 재생하는 동안 문장 단위로 만든다.
public final class AnswerAudioSegments {
  // 첫 구간 최대 길이. 이 안에서 문장 끝이나 쉼표에서 끊는다.
  private static final int FIRST_LIMIT = 60;
  // 쉼표에서 끊을 때 첫 구간의 최소 길이. 너무 짧은 조각으로 끊기지 않게 한다.
  private static final int FIRST_COMMA_MIN = 10;
  // 나머지 구간 최대 길이. 이 안에서 문장 끝에서 끊는다.
  private static final int REST_LIMIT = 160;

  private AnswerAudioSegments() {}

  // 첫 구간의 끝 위치를 찾는다. 생성 중(complete=false)이고 아직 경계가 없으면 -1이다.
  public static int findFirstSegmentEnd(String text, boolean complete) {
    return findSegmentEnd(text, complete, FIRST_LIMIT, true);
  }

  // 원문을 첫 구간과 나머지 구간으로 나눈다. 구간을 이어 붙이면 원문과 같다.
  public static List<String> split(String answer) {
    List<String> segments = new ArrayList<>();
    int start = 0;
    while (start < answer.length() && !answer.substring(start).isBlank()) {
      String rest = answer.substring(start);
      int end = start + (segments.isEmpty()
          ? findFirstSegmentEnd(rest, true)
          : findSegmentEnd(rest, true, REST_LIMIT, false));
      segments.add(answer.substring(start, end));
      start = end;
    }
    return segments;
  }

  // limit 안에서 줄바꿈·문장 끝(뒤에 공백)에서 끊고, commaBreak면 최소 길이 이후의 쉼표(뒤에 공백)에서도 끊는다.
  // 경계가 없으면 limit 근처 공백, 그것도 없으면 limit에서 끊되 서로게이트 쌍은 나누지 않는다.
  private static int findSegmentEnd(String text, boolean complete, int limit, boolean commaBreak) {
    int bound = Math.min(limit, text.length());
    for (int i = 0; i < bound; i++) {
      char c = text.charAt(i);
      boolean followedBySpace = i + 1 < text.length() && Character.isWhitespace(text.charAt(i + 1));
      boolean sentenceEnd = ".!?。！？".indexOf(c) >= 0 && followedBySpace;
      boolean commaEnd = commaBreak && i + 1 >= FIRST_COMMA_MIN && ",，、".indexOf(c) >= 0 && followedBySpace;
      if ((c == '\n' || sentenceEnd || commaEnd) && !text.substring(0, i + 1).isBlank())
        return i + 1;
    }
    if (text.length() <= limit) return complete ? text.length() : -1;
    int space = text.lastIndexOf(' ', bound - 1);
    if (space > bound / 2) return space + 1;
    return Character.isHighSurrogate(text.charAt(bound - 1)) ? bound - 1 : bound;
  }
}
