package com.example.everme.dto;

import lombok.Data;

@Data
public class ViewerConversationRequest {
    @jakarta.validation.constraints.NotBlank
    @jakarta.validation.constraints.Email
    @jakarta.validation.constraints.Size(max = 254)
    private String ownerEmail;

    // 클론 식별자를 소유자 이메일로 해석하는 기능은 후속 이관 대상이다.
    private java.util.UUID cloneId;
}
