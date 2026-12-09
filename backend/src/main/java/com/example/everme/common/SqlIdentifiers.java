package com.example.everme.common;

import java.util.Set;

// SQL에 직접 넣는 이름을 검사한다. 시퀀스는 허용 목록, 프로필 컬럼은 이름 형식을 확인한다.
public final class SqlIdentifiers {
    private static final Set<String> SEQUENCES = Set.of("sessions.session_id", "session_messages.id");

    // 객체를 만들지 않고 정적 메소드로만 사용하도록 생성자를 막는다.
    private SqlIdentifiers() {
    }

    // 시퀀스를 조회할 테이블과 컬럼이 서버의 허용 목록에 있는지 확인한다.
    public static void sequence(String table, String column) {
        if (!SEQUENCES.contains(table + "." + column)) {
            throw new IllegalArgumentException("허용되지 않은 시퀀스");
        }
    }

    // 컬럼명이 영문 소문자로 시작하고 소문자·밑줄로만 구성됐는지 확인한다.
    public static void profileColumns(Set<String> columns) {
        for (String column : columns) {
            if (!column.matches("[a-z][a-z_]*")) {
                throw new IllegalArgumentException("Invalid column");
            }
        }
    }
}
