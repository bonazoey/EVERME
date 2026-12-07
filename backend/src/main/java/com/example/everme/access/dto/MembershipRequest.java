package com.example.everme.access.dto;

import lombok.Data;

@Data
public class MembershipRequest {
    // 옮길 그룹 ID(viewer_groups.id). null이면 그룹에서 뺀다.
    private Long groupId;
}
