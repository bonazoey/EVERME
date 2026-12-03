package com.example.everme.dto.member;

import lombok.Data;

@Data
public class LoginConfirmRequest {
    private String challenge;
    private String code;
}
