package com.example.everme.lab.common;

import java.util.Arrays;

// 임베딩 배열을 PostgreSQL vector 입력 문자열로 변환한다.
public final class LabVectors {
  private LabVectors() {}

  public static String format(float[] vector) {
    return Arrays.toString(vector);
  }
}
