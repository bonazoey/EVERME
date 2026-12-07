package com.example.everme.exception;

// 요청 처리 중 발생한 업무 오류의 HTTP 상태와 공개용 메시지를 담는다.
public class ApiException extends RuntimeException {
    private final int status;

    public ApiException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() {
        return status;
    }

    public static ApiException badRequest(String message) {
        return new ApiException(400, message);
    }

    public static ApiException unauthorized(String message) {
        return new ApiException(401, message);
    }

    public static ApiException forbidden(String message) {
        return new ApiException(403, message);
    }

    public static ApiException notFound(String message) {
        return new ApiException(404, message);
    }

    public static ApiException conflict(String message) {
        return new ApiException(409, message);
    }

    public static ApiException badGateway(String message) {
        return new ApiException(502, message);
    }

    public static ApiException serviceUnavailable(String message) {
        return new ApiException(503, message);
    }
}
