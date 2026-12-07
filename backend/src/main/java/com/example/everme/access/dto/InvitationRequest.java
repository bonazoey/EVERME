package com.example.everme.access.dto;

import java.util.UUID;

import lombok.Data;

@Data
public class InvitationRequest {
    @jakarta.validation.constraints.NotBlank
    @jakarta.validation.constraints.Email
    @jakarta.validation.constraints.Size(max = 254)
    private String email;

    // 최대 접근 등급 L1~L4
    @jakarta.validation.constraints.NotNull
    @jakarta.validation.constraints.Min(1)
    @jakarta.validation.constraints.Max(4)
    private Integer maxAccessLevel;


    // 수락 후 배치할 그룹(선택). DB가 bigint라 Long을 사용한다.
    private Long groupId;

}
