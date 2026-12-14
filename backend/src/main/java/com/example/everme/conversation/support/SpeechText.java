package com.example.everme.conversation.support;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

// 답변 글을 TTS로 읽기 위한 규칙을 모은다.
// 구간 나누기: 생성 중인 답변과 저장된 답변에 같은 음성 구간 경계를 적용한다. 첫 구간은 짧게 끊어 첫 소리를 빨리 내고,
// 나머지 구간은 첫 구간을 재생하는 동안 문장 단위로 만든다.
// 읽기 정리: 소리 내어 읽으면 안 되는 표기를 TTS 입력에서만 지운다. 화면 글과 구간 경계는 바꾸지 않는다.
public final class SpeechText {
  // 첫 구간 최대 길이. 이 안에서 문장 끝이나 쉼표에서 끊는다.
  private static final int FIRST_LIMIT = 60;
  // 쉼표에서 끊을 때 첫 구간의 최소 길이. 너무 짧은 조각으로 끊기지 않게 한다.
  private static final int FIRST_COMMA_MIN = 10;
  // 나머지 구간 최대 길이. 이 안에서 문장 끝에서 끊는다.
  private static final int REST_LIMIT = 160;
  // 주소는 한 글자씩 읽히므로 뺀다.
  private static final Pattern URL = Pattern.compile("https?://\\S+|www\\.\\S+");
  // 이모지(그림 문자)와 이모지를 잇거나 꾸미는 보이지 않는 문자
  private static final Pattern EMOJI = Pattern.compile("[\\p{IsExtended_Pictographic}\\x{1F3FB}-\\x{1F3FF}\\x{FE0F}\\x{200D}\\x{20E3}]");
  // 줄 앞의 마크다운 제목·인용·목록 기호
  private static final Pattern LINE_MARKERS = Pattern.compile("(?m)^[ \\t]*(#{1,6}|>|[-*+•])[ \\t]+");
  // 강조·코드 표시 기호
  private static final Pattern EMPHASIS = Pattern.compile("[*_`~]+");
  // 괄호는 내용만 남기고 기호는 공백으로 바꾼다.
  private static final Pattern BRACKETS = Pattern.compile("[\\[\\](){}「」『』<>]");
  private static final Pattern SPACES = Pattern.compile("[ \\t]{2,}");

  private SpeechText() {}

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

  // TTS 입력으로 보낼 문장을 만든다. 읽을 내용이 없으면 빈 문자열이다.
  public static String forTts(String text) {
    String speech = URL.matcher(text).replaceAll(" ");
    speech = EMOJI.matcher(speech).replaceAll("");
    speech = LINE_MARKERS.matcher(speech).replaceAll("");
    speech = EMPHASIS.matcher(speech).replaceAll("");
    speech = BRACKETS.matcher(speech).replaceAll(" ");
    return SPACES.matcher(speech).replaceAll(" ").strip();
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
