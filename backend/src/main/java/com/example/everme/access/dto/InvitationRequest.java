package com.example.everme.access.dto;

import java.util.UUID;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.Data;

@Data
public class InvitationRequest {
    @NotBlank
    @Email
    @Size(max = 254)
    private String email;

    // 최대 접근 등급 L1~L4
    @NotNull
    @Min(1)
    @Max(4)
    private Integer maxAccessLevel;


    // 수락 후 배치할 그룹(선택). DB가 bigint라 Long을 사용한다.
    private Long groupId;

}
