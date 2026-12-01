package com.example.everme.dao;

import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.springframework.context.annotation.Profile;

// 초대 수락으로 부여된 클론 이용 권한(access_grants)을 조회한다.
@Mapper
@Profile("!clone-lab")
public interface AccessGrantDao {

  // 소유자·이용자 쌍의 활성 권한 등급을 조회한다. 권한이 없거나 철회됐으면 null이다.
  Integer selectActiveLevel(@Param("ownerEmail") String ownerEmail, @Param("viewerEmail") String viewerEmail);

  // 이용자가 현재 이용할 수 있는 클론(활성 권한·활성 소유자)을 최근 부여순으로 조회한다.
  List<Map<String, Object>> selectAvailableClones(@Param("viewerEmail") String viewerEmail);
}
