package com.example.everme.common;

import com.example.everme.exception.ApiException;

public final class TextValidation {
    // 객체를 만들지 않고 정적 메소드로만 사용하도록 생성자를 막는다.
    private TextValidation() {
    }

    // 글이 비어 있거나 허용한 길이를 넘으면 오류를 알린다.
    public static void text(String text, int max, String name) {
        if (invalid(text, max)) {
            throw ApiException.badRequest(name + "을 확인해 주세요.");
        }
    }

    // AI가 만든 글이 비어 있거나 너무 길면 외부 응답 오류로 알린다.
    public static void modelText(String text, int max, String name) {
        if (invalid(text, max)) {
            throw ApiException.badGateway(name + "을 확인해 주세요.");
        }
    }

    // 사용자 입력과 AI 출력에 같은 빈 값·길이 기준을 적용한다.
    private static boolean invalid(String text, int max) {
        return text == null || text.isBlank() || text.length() > max;
    }
}
