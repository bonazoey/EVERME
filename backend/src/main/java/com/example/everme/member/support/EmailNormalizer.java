package com.example.everme.member.support;

import java.util.Locale;

// 회원 ID로 쓰는 이메일을 앞뒤 공백 없는 소문자로 맞춘다. 대소문자만 다른 주소가 서로 다른 계정이 되지 않게 한다.
// 소문자 변환은 기기 언어 설정(터키어 i 등)의 영향을 받지 않도록 Locale.ROOT를 쓴다.
public final class EmailNormalizer {

  private EmailNormalizer() {
  }

  // null은 그대로 두어 @NotBlank 검증이 거절하게 한다.
  public static String normalize(String email) {
    return email == null ? null : email.strip().toLowerCase(Locale.ROOT);
  }
}
