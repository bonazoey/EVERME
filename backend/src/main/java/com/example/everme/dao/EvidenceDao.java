package com.example.everme.dao;

import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.springframework.context.annotation.Profile;

// 대변인 답변의 출처 원문을 읽기 전용으로 조회한다. 소유자 기록 테이블(session_messages·vector_store)은 수정하지 않는다.
@Mapper
@Profile("!clone-lab")
public interface EvidenceDao {

  // ------------------------------------------------------------------------------------------------------------------
  // select
  // ------------------------------------------------------------------------------------------------------------------

  // 소유자 대화 원문 한 건과 접근 등급(metadata.access_level)을 조회한다. 다른 소유자·정보이용자 대화의 ID면 결과가 없다.
  Map<String, Object> selectOwnerRecord(@Param("id") Long id, @Param("ownerEmail") String ownerEmail);

  // 소유자 장기기억 한 건과 접근 등급(metadata.access_level)을 조회한다. 다른 소유자의 ID면 결과가 없다.
  Map<String, Object> selectOwnerMemory(@Param("id") Long id, @Param("ownerEmail") String ownerEmail);
}
