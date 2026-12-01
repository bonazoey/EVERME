package com.example.everme.support;

import java.math.BigDecimal;
import java.util.Map;
import org.springframework.beans.BeanWrapper;
import org.springframework.beans.BeanWrapperImpl;
import org.springframework.jdbc.support.JdbcUtils;

// 서로 다른 프로필 Entity의 점수·메타데이터를 카탈로그 기준으로 읽는다.
public final class ProfileRowReader {
  private final BeanWrapper row;

  public ProfileRowReader(Object entity) {
    this.row = new BeanWrapperImpl(entity);
  }

  public BigDecimal score(String column) {
    return (BigDecimal) row.getPropertyValue(JdbcUtils.convertUnderscoreNameToPropertyName(column));
  }

  @SuppressWarnings("unchecked")
  public Map<String, Object> metadata() {
    return (Map<String, Object>) row.getPropertyValue("metadata");
  }
}
