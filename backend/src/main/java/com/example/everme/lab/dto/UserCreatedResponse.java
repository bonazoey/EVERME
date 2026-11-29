package com.example.everme.lab.dto;

import java.util.Map;

// 기존 생성 응답의 문자열 ID와 모델 사용량을 유지한다.
public record UserCreatedResponse(String id, String name, Map<String, Object> metrics) {}
