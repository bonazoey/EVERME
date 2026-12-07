package com.example.everme.access.dto;

import java.util.ArrayList;
import java.util.List;

import lombok.Data;

// 정보이용자 관리 화면에서 모아 둔 변경사항(그룹 삭제·추가·수정, 이용자 그룹·등급)을 한 번에 저장하는 요청
@Data
public class AccessChangesRequest {
    // 삭제할 그룹 ID
    private List<Long> deletedGroupIds = new ArrayList<>();
    // 새로 만들 그룹(tempId) 또는 이름·접근 범위를 바꿀 기존 그룹(id)
    private List<GroupChange> groups = new ArrayList<>();
    // 그룹이나 등급이 바뀐 정보이용자의 최종 상태
    private List<MemberChange> members = new ArrayList<>();

    @Data
    public static class GroupChange {
        // 기존 그룹 ID. 새 그룹이면 null
        private Long id;
        // 새 그룹의 화면 임시 ID. 이용자가 새 그룹으로 옮길 때 이 값으로 가리킨다.
        private String tempId;
        // 그룹 이름. 기존 그룹에서 null이면 이름을 바꾸지 않는다.
        private String name;
        // 그룹 접근 범위(1~4). 기존 그룹에서 null이면 바꾸지 않고, 새 그룹에서 null이면 L1이다.
        private Integer maxAccessLevel;
    }

    @Data
    public static class MemberChange {
        // 목록 행 ID(access_grants.id 또는 invitations.id)
        private Long id;
        // grant(이용 중 권한) 또는 invitation(수락 전 초대)
        private String kind;
        // 최종 그룹 ID. 새 그룹이면 groupTempId를 쓰고, 둘 다 null이면 그룹 없음
        private Long groupId;
        private String groupTempId;
        // 최종 최대 접근 등급(1~4)
        private Integer maxAccessLevel;
    }
}
