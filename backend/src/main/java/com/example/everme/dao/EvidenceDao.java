package com.example.everme.dao;

import java.util.List;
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

  // ------------------------------------------------------------------------------------------------------------------
  // selectAll
  // ------------------------------------------------------------------------------------------------------------------

  // 지정한 소유자 원문 ID(최근 100쌍) 중 키워드가 하나라도(대소문자 무시) 들어 있고 허용 등급 이하인 원문을 맞은 키워드 수·질문 유사도 순으로 조회한다.
  // keywords는 LIKE 특수문자(\ % _)를 이스케이프한 값이어야 한다. queryVector가 NULL이면 유사도도 NULL이다.
  List<Map<String, Object>> selectAllKeywordOwnerRecords(@Param("ownerEmail") String ownerEmail, @Param("ids") List<Long> ids, @Param("keywords") List<String> keywords, @Param("maxAccessLevel") int maxAccessLevel, @Param("queryVector") String queryVector, @Param("limit") int limit);

  // 기준 소유자 원문(ids)마다 같은 대화방의 바로 앞·뒤 원문을 조회한다. 허용 등급을 넘거나 빈 원문은 제외한다(position: before/after).
  List<Map<String, Object>> selectAllNeighborOwnerRecords(@Param("ownerEmail") String ownerEmail, @Param("ids") List<Long> ids, @Param("maxAccessLevel") int maxAccessLevel);
}
