package com.example.everme.conversation.support;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

class SpeechTextTest {
    @Test
    void splitsEverySentenceAndPreservesOriginalText() {
        String answer = "첫 문장입니다. 다음 문장입니다! 마지막 문장입니다.";
        List<String> segments = SpeechText.split(answer);
        assertEquals(3, segments.size());
        assertEquals(answer, String.join("", segments));
        assertEquals(SpeechText.findFirstSegmentEnd(answer, true), segments.getFirst().length());
    }

    @Test
    void cutsFirstSegmentShortAtCommaOrLimit() {
        String answer = "오늘 이야기해 주신 내용을 들어 보니, 그때 많이 지치셨던 것 같아요. 다음 문장이에요.";
        List<String> segments = SpeechText.split(answer);
        assertEquals("오늘 이야기해 주신 내용을 들어 보니,", segments.get(0));
        assertEquals(" 그때 많이 지치셨던 것 같아요.", segments.get(1));
        assertEquals(answer, String.join("", segments));
        assertEquals(-1, SpeechText.findFirstSegmentEnd("네, 좋아요", false));
        assertTrue(SpeechText.split("가".repeat(200)).getFirst().length() <= 60);
    }

    @Test
    void boundsLongSegmentsWithoutBreakingSurrogatePairs() {
        String answer = "가".repeat(159) + "😀" + "나".repeat(400);
        List<String> segments = SpeechText.split(answer);
        assertEquals(answer, String.join("", segments));
        for (String segment : segments) {
            assertTrue(segment.length() <= 160);
            assertFalse(Character.isHighSurrogate(segment.charAt(segment.length() - 1)));
            assertFalse(Character.isLowSurrogate(segment.charAt(0)));
        }
    }

    @Test
    void removesMarkdownEmojiAndUrlsButKeepsWordsAndNumbers() {
        assertEquals("오늘 정말 좋았어요! 산책 30분 은 어땠나요?", SpeechText.forTts("**오늘** 정말 좋았어요! 😊 산책(30분)은 어땠나요?"));
        assertEquals("자세한 내용은 여기 있어요.", SpeechText.forTts("자세한 내용은 https://example.com/a?b=1 여기 있어요."));
        assertEquals("목록\n첫째\n둘째", SpeechText.forTts("## 목록\n- 첫째\n- 둘째"));
        assertEquals("AI는 2026년에 3개를 만들었어요.", SpeechText.forTts("AI는 2026년에 3개를 만들었어요."));
        assertEquals("", SpeechText.forTts("👍🏻✨"));
    }
}
