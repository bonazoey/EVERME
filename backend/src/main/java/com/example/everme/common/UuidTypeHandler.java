package com.example.everme.common;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

// PostgreSQL uuid 컬럼을 UUID로 변환한다.
public class UuidTypeHandler extends BaseTypeHandler<UUID> {
    // UUID 값을 DB 요청의 지정된 자리에 넣는다.
    @Override
    public void setNonNullParameter(PreparedStatement statement, int index, UUID value, JdbcType jdbcType)
            throws SQLException {
        statement.setObject(index, value);
    }

    // 조회 결과나 프로시저 출력에서 UUID를 읽는다. SQL NULL은 그대로 둔다.
    @Override
    public UUID getNullableResult(ResultSet result, String column) throws SQLException {
        return result.getObject(column, UUID.class);
    }

    // 조회 결과나 프로시저 출력에서 UUID를 읽는다. SQL NULL은 그대로 둔다.
    @Override
    public UUID getNullableResult(ResultSet result, int column) throws SQLException {
        return result.getObject(column, UUID.class);
    }

    // 조회 결과나 프로시저 출력에서 UUID를 읽는다. SQL NULL은 그대로 둔다.
    @Override
    public UUID getNullableResult(CallableStatement statement, int column) throws SQLException {
        return statement.getObject(column, UUID.class);
    }
}
