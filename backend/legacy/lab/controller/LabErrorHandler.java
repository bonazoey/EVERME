package com.example.everme.lab.controller;

import java.util.Map;

import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.example.everme.lab.common.LabException;

import lombok.extern.slf4j.Slf4j;

@RestControllerAdvice(basePackageClasses = LabMemberController.class)
@Profile("clone-lab")
@Slf4j
public class LabErrorHandler {

  @ExceptionHandler(LabException.class)
  ResponseEntity<Map<String, String>> error(LabException e) {
    return ResponseEntity.status(e.status()).body(Map.of("message", e.getMessage()));
  }

  @ExceptionHandler({MethodArgumentNotValidException.class, IllegalArgumentException.class})
  ResponseEntity<Map<String, String>> input(Exception e) {
    return ResponseEntity.badRequest().body(Map.of("message", "입력값을 확인해 주세요."));
  }

  @ExceptionHandler(Exception.class)
  ResponseEntity<Map<String, String>> unexpected(Exception e) {
    log.warn("Clone lab request failed: {}", e.getClass().getSimpleName());
    return ResponseEntity.internalServerError()
        .body(Map.of("message", "실험 처리에 실패했습니다. DB 연결과 실행 설정을 확인해 주세요."));
  }
}
