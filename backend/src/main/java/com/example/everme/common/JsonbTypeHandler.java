package com.example.everme.common;

import com.fasterxml.jackson.core.JsonProcessingException;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Map;
import java.util.List;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

// 명시적으로 지정된 JSONB 컬럼만 Java 객체와 변환한다.
public class JsonbTypeHandler extends BaseTypeHandler<Object> {
  private static final ObjectMapper JSON = new ObjectMapper();
  private final Class<?> type;

  public JsonbTypeHandler() {
    this(Object.class);
  }

  // MyBatis가 전달하는 대상 프로퍼티 타입으로 객체·배열을 구분한다.
  public JsonbTypeHandler(Class<?> type) {
    this.type = type;
  }

  @Override
  public void setNonNullParameter(PreparedStatement statement, int index, Object value, JdbcType jdbcType) throws SQLException {
    validate(value);
    try {
      statement.setObject(index, JSON.writeValueAsString(value), Types.OTHER);
    } catch (JsonProcessingException failure) {
      throw new SQLException("JSONB 값을 저장할 수 없습니다.", failure);
    }
  }

  private void validate(Object value) throws SQLException {
    if (!(value instanceof Map || value instanceof List) || !type.isInstance(value)) {
      throw new SQLException("대상 타입에 맞는 JSONB 객체 또는 배열이 필요합니다.");
    }
  }

  private Object read(String value) throws SQLException {
    if (value == null) return null;
    try {
      Object result = JSON.readValue(value, type);
      validate(result);
      return result;
    } catch (JsonProcessingException failure) {
      throw new SQLException("JSONB 형식이 올바르지 않습니다.", failure);
    }
  }

  @Override
  public Object getNullableResult(ResultSet results, String column) throws SQLException {
    return read(results.getString(column));
  }

  @Override
  public Object getNullableResult(ResultSet results, int column) throws SQLException {
    return read(results.getString(column));
  }

  @Override
  public Object getNullableResult(CallableStatement statement, int column) throws SQLException {
    return read(statement.getString(column));
  }
}
