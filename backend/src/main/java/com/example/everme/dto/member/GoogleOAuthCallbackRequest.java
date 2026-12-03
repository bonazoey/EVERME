package com.example.everme.dto.member;

import lombok.Data;

// Google이 콜백 쿼리로 전달하는 인증 결과다.
@Data
public class GoogleOAuthCallbackRequest {
    private String code;
    private String state;
    private String error;
}
