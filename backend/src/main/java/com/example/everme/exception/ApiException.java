package com.example.everme.exception;

public class ApiException extends RuntimeException {
  // 필드
  private final int status;

  // 생성자
  public ApiException(int status, String message) {
    super(message);
    this.status = status;
  }

  public int status() {
    return status;
  }

  public static ApiException bad(String message) {
    return new ApiException(400, message);
  }

  public static ApiException conflict(String message) {
    return new ApiException(409, message);
  }

  public static ApiException invalid(String message) {
    return new ApiException(502, message);
  }
}
