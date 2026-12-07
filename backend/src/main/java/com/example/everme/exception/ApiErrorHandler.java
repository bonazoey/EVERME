package com.example.everme.exception;

import com.example.everme.access.controller.AccessController;
import com.example.everme.conversation.controller.OwnerConversationController;
import com.example.everme.access.controller.InvitationController;
import com.example.everme.clone.controller.CloneController;
import com.example.everme.clone.controller.AnalysisController;
import com.example.everme.conversation.controller.ViewerConversationController;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.server.ResponseStatusException;

// 지정된 대화·프로필·초대 API의 오류를 처리한다. 회원 인증 API는 기존 예외 처리를 사용한다.
@RestControllerAdvice(assignableTypes = {OwnerConversationController.class,
    ViewerConversationController.class, AnalysisController.class,
    InvitationController.class, AccessController.class, CloneController.class})
public class ApiErrorHandler {
  // 일반 백엔드로 이관한 AI·공통 코드의 오류 상태를 그대로 응답한다.
  @ExceptionHandler(ApiException.class)
  public ResponseEntity<Map<String, String>> handleApiException(ApiException exception) {
    return ResponseEntity.status(exception.status()).body(Map.of("message", exception.getMessage()));
  }

  @ExceptionHandler(ResponseStatusException.class)
  public ResponseEntity<Map<String, String>> handleStatusException(ResponseStatusException exception) {
    String message = exception.getReason() == null ? "요청을 처리할 수 없습니다." : exception.getReason();
    return ResponseEntity.status(exception.getStatusCode()).body(Map.of("message", message));
  }

  @ExceptionHandler({MethodArgumentNotValidException.class, MethodArgumentTypeMismatchException.class,
      HttpMessageNotReadableException.class, IllegalArgumentException.class})
  public ResponseEntity<Map<String, String>> handleInvalidInput(Exception exception) {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("message", "입력값을 확인해 주세요."));
  }
}
