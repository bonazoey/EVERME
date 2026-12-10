package com.example.everme.common;

import java.util.Arrays;

// 임베딩 배열을 PostgreSQL vector 입력 문자열로 변환한다.
public final class Vectors {
    // 객체를 만들지 않고 정적 메소드로만 사용하도록 생성자를 막는다.
    private Vectors() {
    }

    // 숫자 벡터를 PostgreSQL vector 컬럼에 넣을 문자열로 바꾼다.
    public static String format(float[] vector) {
        return Arrays.toString(vector);
    }
}
