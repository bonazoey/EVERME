package com.example.everme.member.dao;

import java.util.Map;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.example.everme.member.entity.EvermeSettings;

@Mapper
public interface EvermeSettingsDao {

    // ------------------------------------------------------------------------------------------------------------------
    // insert
    // ------------------------------------------------------------------------------------------------------------------

    // 회원 가입 시 기본 설정 행을 등록한다. 이미 있으면 오류가 발생한다.
    int insertDefaultEvermeSettings(@Param("memberEmail") String memberEmail);

    // 설정 행이 없을 때만 기본 설정 행을 등록한다. 이미 있으면 유지한다.
    int insertEvermeSettings(@Param("memberEmail") String memberEmail);

    // ------------------------------------------------------------------------------------------------------------------
    // update
    // ------------------------------------------------------------------------------------------------------------------

    // 회원의 음성 코드를 변경한다.
    int updateEvermeSettings(@Param("settings") EvermeSettings settings);

    // ------------------------------------------------------------------------------------------------------------------
    // select
    // ------------------------------------------------------------------------------------------------------------------

    // 회원의 설정을 조회한다. 음성 코드는 voice 키로 반환한다.
    Map<String, Object> selectEvermeSettings(@Param("memberEmail") String memberEmail);
}
