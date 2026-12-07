package com.example.everme.service;

import java.util.Map;
import org.springframework.stereotype.Service;

// 수동 refresh는 영속 작업을 등록하고 대화 처리는 OwnerConversationService가 담당한다.
@Service
public class OwnerDialogueService {
    private final AnalysisJobService jobs;

    public OwnerDialogueService(AnalysisJobService jobs) {
        this.jobs = jobs;
    }

    // 모델 실행 완료를 기다리지 않고 등록된 작업 상태를 반환한다.
    public Map<String, Object> refreshPending(String email) {
        return jobs.register(email, false);
    }
}