package com.example.everme.lab.common;

import java.util.Set;

// SQL에 직접 삽입되는 식별자는 서버의 허용 목록으로 제한한다.
public final class LabSqlIdentifiers {
  private static final Set<String> SEQUENCES =
      Set.of("users.id", "sessions.session_id", "session_messages.id", "runs.run_id");
  private static final Set<String> DOMAINS =
      Set.of("emotion", "values", "interests", "decision", "habits", "relations", "expression");

  private LabSqlIdentifiers() {}

  public static void sequence(String table, String column) {
    if (!SEQUENCES.contains(table + "." + column)) {
      throw new IllegalArgumentException("허용되지 않은 시퀀스");
    }
  }

  public static String profileTable(String domain) {
    if (!DOMAINS.contains(domain)) {
      throw new IllegalArgumentException("Unknown profile table");
    }
    return "clone_lab.profile_" + domain;
  }

  public static void profileColumns(Set<String> columns) {
    for (String column : columns) {
      if (!column.matches("[a-z][a-z_]*")) {
        throw new IllegalArgumentException("Invalid column");
      }
    }
  }
}
