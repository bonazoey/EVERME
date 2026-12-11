package com.example.everme.member.dao;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface SocialIdentitiesDao {
    // ------------------------------------------------------------------------------------------------------------------
    // insert
    // ------------------------------------------------------------------------------------------------------------------

    // 회원과 소셜 계정의 연결을 등록한다.
    int insertSocialAccount(@Param("provider") String provider, @Param("providerUserId") String providerUserId, @Param("memberEmail") String memberEmail);

    // ------------------------------------------------------------------------------------------------------------------
    // delete (논리 삭제 / 물리 삭제)
    // ------------------------------------------------------------------------------------------------------------------

    // 물리 삭제: 회원의 해당 제공자 계정 연결을 삭제한다.
    int deleteSocialAccount(@Param("provider") String provider, @Param("memberEmail") String memberEmail);

    // ------------------------------------------------------------------------------------------------------------------
    // select
    // ------------------------------------------------------------------------------------------------------------------

    // 제공자 계정에 연결된 회원 이메일을 조회한다.
    String selectMemberEmail(@Param("provider") String provider, @Param("providerUserId") String providerUserId);

    // 회원에 연결된 해당 제공자의 사용자 식별자를 조회한다.
    String selectProviderUserId(@Param("provider") String provider, @Param("memberEmail") String memberEmail);
}
