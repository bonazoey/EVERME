package com.example.everme.conversation.support;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class SpeechTextTest {
    @Test
    void removesMarkdownEmojiAndUrlsButKeepsWordsAndNumbers() {
        assertEquals("오늘 정말 좋았어요! 산책 30분 은 어땠나요?", SpeechText.forTts("**오늘** 정말 좋았어요! 😊 산책(30분)은 어땠나요?"));
        assertEquals("자세한 내용은 여기 있어요.", SpeechText.forTts("자세한 내용은 https://example.com/a?b=1 여기 있어요."));
        assertEquals("목록\n첫째\n둘째", SpeechText.forTts("## 목록\n- 첫째\n- 둘째"));
        assertEquals("AI는 2026년에 3개를 만들었어요.", SpeechText.forTts("AI는 2026년에 3개를 만들었어요."));
        assertEquals("", SpeechText.forTts("👍🏻✨"));
    }
}
