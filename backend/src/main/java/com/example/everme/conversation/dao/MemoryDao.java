package com.example.everme.conversation.dao;

import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;


@Mapper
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


  List<Map<String, Object>> selectAllExportMemories(@Param("ownerEmail") String ownerEmail);

  List<String> selectAllActiveArchivedMessageIds(@Param("ownerEmail") String ownerEmail);
}
