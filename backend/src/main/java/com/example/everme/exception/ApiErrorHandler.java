package com.example.everme.exception;

import io.jsonwebtoken.JwtException;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.ConstraintViolationException;
import java.io.IOException;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.bind.MethodArgumentNotValidException;
import com.example.everme.member.controller.GoogleOAuthController;
import com.example.everme.member.controller.MemberController;
import com.example.everme.member.dto.ProfileRequest;

// 컨트롤러 요청 처리 중 전파된 예외를 공통 JSON 응답으로 변환한다.
@RestControllerAdvice
public class ApiErrorHandler extends ResponseEntityExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiErrorHandler.class);

    // 회원 인증 화면은 입력 검증 실패를 422로 구분한다. 프로필은 기존 400 계약을 유지한다.
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException exception,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        Class<?> requestType = exception.getParameter().getParameterType();
        Class<?> controller = exception.getParameter().getContainingClass();
        if ((controller == MemberController.class || controller == GoogleOAuthController.class)
                && requestType != ProfileRequest.class) {
            return error(422, "입력한 정보를 확인해 주세요.", headers);
        }
        return handleExceptionInternal(exception, null, headers, status, request);
    }

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Object> handleApiException(ApiException exception) {
        if (exception.status() >= 500) log.error("API 처리 실패", exception);
        return error(exception.status(), exception.getMessage(), new HttpHeaders());
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Object> handleStatusException(ResponseStatusException exception) {
        if (exception.getStatusCode().is5xxServerError()) log.error("API 처리 실패", exception);
        return error(exception.getStatusCode().value(), exception.getReason(), exception.getHeaders());
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<Object> handleConstraintViolation(ConstraintViolationException exception) {
        return error(400, "입력값을 확인해 주세요.", new HttpHeaders());
    }

    @ExceptionHandler(JwtException.class)
    public ResponseEntity<Object> handleJwtException(JwtException exception) {
        return error(401, "다시 로그인해 주세요.", new HttpHeaders());
    }

    // Spring MVC가 결정한 상태와 Allow 등 응답 헤더를 유지하고 본문 형식만 통일한다.
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception exception, Object body,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (request instanceof org.springframework.web.context.request.ServletWebRequest servletRequest
                && servletRequest.getResponse() != null && servletRequest.getResponse().isCommitted()) {
            return null;
        }
        if (status.is5xxServerError()) log.error("HTTP 요청 처리 실패", exception);
        return error(status.value(), defaultMessage(status.value()), headers);
    }

    // 내부 오류의 SQL·인증 정보·스택 추적은 응답에 담지 않는다.
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> handleUnexpectedException(Exception exception, HttpServletResponse response)
            throws Exception {
        // 스트리밍 중 브라우저가 연결을 끊은 것(대화방 이동·음성 대화 종료·새로고침)은 서버 오류가 아니다.
        // 답변 생성·저장은 연결과 별개로 계속되므로 기록만 남기고 응답은 보내지 않는다.
        if (response.isCommitted()
                && (exception instanceof IOException || exception instanceof AsyncRequestNotUsableException)) {
            log.debug("client_disconnected reason={}", exception.getMessage());
            return null;
        }
        log.error("처리하지 못한 요청 오류", exception);
        // 이미 전송 중인 SSE 응답에는 JSON 오류 본문을 덧붙이지 않는다.
        if (response.isCommitted()) throw exception;
        return error(500, "서버 오류가 발생했습니다. 잠시 후 다시 시도해 주세요.", new HttpHeaders());
    }

    private ResponseEntity<Object> error(int status, String message, HttpHeaders originalHeaders) {
        HttpHeaders headers = new HttpHeaders();
        headers.putAll(originalHeaders);
        headers.setContentType(MediaType.APPLICATION_JSON);
        String text = message == null || message.isBlank() ? defaultMessage(status) : message;
        return new ResponseEntity<>(Map.of("message", text), headers, HttpStatusCode.valueOf(status));
    }

    private String defaultMessage(int status) {
        return switch (status) {
            case 400 -> "입력값을 확인해 주세요.";
            case 401 -> "로그인이 필요합니다.";
            case 403 -> "접근 권한이 없습니다.";
            case 404 -> "요청한 대상을 찾을 수 없습니다.";
            case 405 -> "지원하지 않는 요청 방식입니다.";
            case 409 -> "요청이 현재 상태와 충돌합니다.";
            case 413 -> "업로드 가능한 파일 크기를 초과했습니다.";
            case 415 -> "지원하지 않는 콘텐츠 형식입니다.";
            case 502 -> "외부 서비스 응답을 처리할 수 없습니다.";
            case 503 -> "현재 서비스를 이용할 수 없습니다. 잠시 후 다시 시도해 주세요.";
            default -> status >= 500 ? "서버 오류가 발생했습니다. 잠시 후 다시 시도해 주세요."
                    : "요청을 처리할 수 없습니다.";
        };
    }
}
