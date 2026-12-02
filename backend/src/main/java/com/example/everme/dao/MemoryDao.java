package com.example.everme.dao;

import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.springframework.context.annotation.Profile;

@Mapper
@Profile("!clone-lab")
public interface MemoryDao {

  // ------------------------------------------------------------------------------------------------------------------
  // insert
  // ------------------------------------------------------------------------------------------------------------------

  // 저장·임베딩이 완료된 소유자 원문을 중복 없이 장기기억으로 복사한다.
  int insertArchivedMemory(@Param("id") Long id);

  // ------------------------------------------------------------------------------------------------------------------
  // select
  // ------------------------------------------------------------------------------------------------------------------

  // 원문이 프로필 반영 완료 상태이고 임베딩이 존재하는지 확인한다.
  boolean selectArchiveReady(@Param("id") Long id);

  // ------------------------------------------------------------------------------------------------------------------
  // selectAll
  // ------------------------------------------------------------------------------------------------------------------

  // 소유자 대화 중 최신 100쌍을 벗어난 원문 ID를 조회한다.
  List<Map<String, Object>> selectAllOverflowMessages(@Param("ownerEmail") String ownerEmail);

  // 소유자의 장기기억 전체를 생성 시각과 ID 순으로 조회한다.
  List<Map<String, Object>> selectAllMemories(@Param("ownerEmail") String ownerEmail);

  List<Map<String, Object>> selectExportMemories(@Param("ownerEmail") String ownerEmail);

  List<String> selectActiveArchivedMessageIds(@Param("ownerEmail") String ownerEmail);
}
