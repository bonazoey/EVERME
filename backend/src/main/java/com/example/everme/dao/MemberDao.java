package com.example.everme.dao;

import java.util.Map;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.example.everme.entity.Member;

@Mapper 
public interface MemberDao {


    public int insert(Member member);

    Map<String, Object> selectSettings(@Param("email") String email);

    int ensureSettings(@Param("email") String email);

    int saveSettings(@Param("email") String email, @Param("voice") String voice);

    int insertDefaultSettings(@Param("email") String email);

    public Member selectById(@Param ("email") String email);

    Member selectForLogin(@Param("email") String email);

    // 원본 메시지에 연결된 명시적 기억을 교체하거나 삭제한다.
    String selectRequestedMemoriesForUpdate(@Param("email") String email);
    String selectRequestedMemories(@Param("email") String email);
    String selectMemoryBasicFacts(@Param("email") String email);
    List<Map<String, Object>> selectRequestedMemorySources(@Param("email") String email, @Param("ids") List<String> ids);
    int updateRequestedMemories(@Param("email") String email, @Param("memories") String memories);
    int updateMemoryInformation(@Param("email") String email, @Param("memories") String memories,
        @Param("overview") String overview, @Param("overviewLevel") String overviewLevel);

    int updatePassword(@Param("email") String email, @Param("password") String password);

    int updateProfile(Member member);

    int updateProfileImage(@Param("email") String email, @Param("contentType") String contentType,
                           @Param("image") byte[] image);

    Map<String, Object> selectProfileImage(@Param("email") String email);

    boolean hasProfileImage(@Param("email") String email);

    boolean isTwoFactorEnabled(@Param("email") String email);

    int updateTwoFactorEnabled(@Param("email") String email, @Param("enabled") boolean enabled);

    int deactivate(@Param("email") String email);

    int reactivate(@Param("email") String email);

    int updateProfileVersion(@Param("email") String email, @Param("profileVersion") long profileVersion);
    Map<String, Object> selectMember(@Param("email") String email);
    Map<String, Object> selectMemberForUpdate(@Param("email") String email);
    Long selectNextSerialValue(@Param("tableName") String tableName, @Param("columnName") String columnName);
}
