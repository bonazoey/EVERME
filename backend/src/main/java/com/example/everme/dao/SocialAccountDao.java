package com.example.everme.dao;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface SocialAccountDao {
    String findMemberEmail(@Param("provider") String provider, @Param("subject") String subject);
    String findSubject(@Param("provider") String provider, @Param("email") String email);
    int delete(@Param("provider") String provider, @Param("email") String email);
    int insert(@Param("provider") String provider, @Param("subject") String subject, @Param("email") String email);
}
