package com.example.everme.conversation.support;

import java.util.regex.Pattern;

// 화면 답변을 TTS로 읽기 전에 소리 내어 읽으면 안 되는 표기를 정리한다. 화면 글과 구간 경계는 바꾸지 않는다.
public final class SpeechText {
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

  // TTS 입력으로 보낼 문장을 만든다. 읽을 내용이 없으면 빈 문자열이다.
  public static String forTts(String text) {
    String speech = URL.matcher(text).replaceAll(" ");
    speech = EMOJI.matcher(speech).replaceAll("");
    speech = LINE_MARKERS.matcher(speech).replaceAll("");
    speech = EMPHASIS.matcher(speech).replaceAll("");
    speech = BRACKETS.matcher(speech).replaceAll(" ");
    return SPACES.matcher(speech).replaceAll(" ").strip();
  }
}
