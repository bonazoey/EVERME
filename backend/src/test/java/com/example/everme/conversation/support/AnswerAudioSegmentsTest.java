package com.example.everme.conversation.support;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

class AnswerAudioSegmentsTest {
    @Test
    void splitsEverySentenceAndPreservesOriginalText() {
        String answer = "첫 문장입니다. 다음 문장입니다! 마지막 문장입니다.";
        List<String> segments = AnswerAudioSegments.split(answer);
        assertEquals(3, segments.size());
        assertEquals(answer, String.join("", segments));
        assertEquals(AnswerAudioSegments.findFirstSegmentEnd(answer, true), segments.getFirst().length());
    }

    @Test
    void boundsLongSegmentsWithoutBreakingSurrogatePairs() {
        String answer = "가".repeat(159) + "😀" + "나".repeat(400);
        List<String> segments = AnswerAudioSegments.split(answer);
        assertEquals(answer, String.join("", segments));
        for (String segment : segments) {
            assertTrue(segment.length() <= 160);
            assertFalse(Character.isHighSurrogate(segment.charAt(segment.length() - 1)));
            assertFalse(Character.isLowSurrogate(segment.charAt(0)));
        }
    }
}
