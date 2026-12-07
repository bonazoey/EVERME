package com.example.everme.member.dao;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface SocialAccountDao {
    String selectMemberEmail(@Param("provider") String provider, @Param("subject") String subject);
    String selectProviderSubject(@Param("provider") String provider, @Param("email") String email);
    int deleteSocialAccount(@Param("provider") String provider, @Param("email") String email);
    int insertSocialAccount(@Param("provider") String provider, @Param("subject") String subject, @Param("email") String email);
}
