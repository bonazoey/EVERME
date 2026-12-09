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

    // DB에서 읽고 쓸 JSONB의 대상 타입을 정한다. 기본값은 Object다.
    public JsonbTypeHandler() {
        this(Object.class);
    }

    // DB에서 읽고 쓸 JSONB의 대상 타입을 정한다. 기본값은 Object다.
    public JsonbTypeHandler(Class<?> type) {
        this.type = type;
    }

    // 객체·목록이 대상 타입에 맞는지 확인한 뒤 JSONB로 저장한다.
    @Override
    public void setNonNullParameter(PreparedStatement statement, int index, Object value, JdbcType jdbcType)
            throws SQLException {
        validate(value);
        try {
            statement.setObject(index, JSON.writeValueAsString(value), Types.OTHER);
        } catch (JsonProcessingException failure) {
            throw new SQLException("JSONB 값을 저장할 수 없습니다.", failure);
        }
    }

    // 값이 객체 또는 목록이며 지정한 Java 타입에도 맞는지 확인한다.
    private void validate(Object value) throws SQLException {
        if (!(value instanceof Map || value instanceof List) || !type.isInstance(value)) {
            throw new SQLException("대상 타입에 맞는 JSONB 객체 또는 배열이 필요합니다.");
        }
    }

    // DB의 JSON을 지정한 타입으로 읽고 확인한다. SQL NULL은 그대로 둔다.
    private Object read(String value) throws SQLException {
        if (value == null)
            return null;
        try {
            Object result = JSON.readValue(value, type);
            validate(result);
            return result;
        } catch (JsonProcessingException failure) {
            throw new SQLException("JSONB 형식이 올바르지 않습니다.", failure);
        }
    }

    // 조회 결과나 프로시저 출력의 JSONB 값을 읽는다. SQL NULL은 그대로 둔다.
    @Override
    public Object getNullableResult(ResultSet results, String column) throws SQLException {
        return read(results.getString(column));
    }

    // 조회 결과나 프로시저 출력의 JSONB 값을 읽는다. SQL NULL은 그대로 둔다.
    @Override
    public Object getNullableResult(ResultSet results, int column) throws SQLException {
        return read(results.getString(column));
    }

    // 조회 결과나 프로시저 출력의 JSONB 값을 읽는다. SQL NULL은 그대로 둔다.
    @Override
    public Object getNullableResult(CallableStatement statement, int column) throws SQLException {
        return read(statement.getString(column));
    }
}
