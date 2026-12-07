package com.example.everme.exception;

import com.example.everme.controller.AccessController;
import com.example.everme.controller.MemberController;
import com.example.everme.dto.member.ProfileRequest;
import com.example.everme.dto.member.SettingsRequest;
import com.example.everme.controller.OwnerConversationController;
import com.example.everme.controller.InvitationController;
import com.example.everme.controller.CloneController;
import com.example.everme.controller.AnalysisController;
import com.example.everme.controller.ViewerConversationController;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.server.ResponseStatusException;

// 지정된 회원·대화·프로필·초대 API의 오류를 처리한다.
@RestControllerAdvice(assignableTypes = {MemberController.class, OwnerConversationController.class,
    ViewerConversationController.class, AnalysisController.class,
    InvitationController.class, AccessController.class, CloneController.class})
public class ApiErrorHandler {
  // 일반 백엔드로 이관한 AI·공통 코드의 오류 상태를 그대로 응답한다.
  @ExceptionHandler(ApiException.class)
  public ResponseEntity<Map<String, String>> api(ApiException exception) {
    return ResponseEntity.status(exception.status()).body(Map.of("message", exception.getMessage()));
  }

  @ExceptionHandler(ResponseStatusException.class)
  public ResponseEntity<Map<String, String>> status(ResponseStatusException exception) {
    String message = exception.getReason() == null ? "요청을 처리할 수 없습니다." : exception.getReason();
    return ResponseEntity.status(exception.getStatusCode()).body(Map.of("message", message));
  }

  // 회원 API의 요청 본문 검증 오류는 422로 응답해 인증 만료 등 다른 400 오류와 구분한다.
  // 프로필·설정 요청은 기존 계약대로 Spring 기본 처리(400)에 맡기기 위해 예외를 다시 던진다.
  @ExceptionHandler(MethodArgumentNotValidException.class)
  public ResponseEntity<Map<String, String>> invalidBody(MethodArgumentNotValidException exception)
      throws MethodArgumentNotValidException {
    if (exception.getParameter().getContainingClass() != MemberController.class) {
      return input(exception);
    }
    Class<?> requestType = exception.getParameter().getParameterType();
    if (requestType == ProfileRequest.class || requestType == SettingsRequest.class) {
      throw exception;
    }
    return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(Map.of("message", "입력한 정보를 확인해 주세요."));
  }

  @ExceptionHandler({MethodArgumentTypeMismatchException.class,
      HttpMessageNotReadableException.class, IllegalArgumentException.class})
  public ResponseEntity<Map<String, String>> input(Exception exception) {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("message", "입력값을 확인해 주세요."));
  }
}
