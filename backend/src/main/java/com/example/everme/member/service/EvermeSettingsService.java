package com.example.everme.member.service;

import com.example.everme.member.dao.EvermeSettingsDao;
import com.example.everme.member.entity.EvermeSettings;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

// 회원별 EVERME 설정(음성 등)의 조회·저장을 담당한다.
@Service
public class EvermeSettingsService {
    // 필드
    private final EvermeSettingsDao evermeSettingsDao;

    // 생성자
    public EvermeSettingsService(EvermeSettingsDao evermeSettingsDao) {
        this.evermeSettingsDao = evermeSettingsDao;
    }

    // 회원 가입 트랜잭션에 참여해 기본 설정 행을 등록한다.
    @Transactional
    public void createDefaultSettings(String email) {
        evermeSettingsDao.insertDefaultEvermeSettings(email);
    }

    // 설정 행이 없으면 기본값으로 만든 뒤 설정을 조회한다.
    @Transactional
    public Map<String, Object> getSettings(String email) {
        evermeSettingsDao.insertEvermeSettings(email);
        return evermeSettingsDao.selectEvermeSettings(email);
    }

    // 설정 행이 없으면 만든 뒤 음성 코드를 저장한다.
    @Transactional
    public void saveSettings(EvermeSettings settings) {
        evermeSettingsDao.insertEvermeSettings(settings.getMemberEmail());
        evermeSettingsDao.updateEvermeSettings(settings.getMemberEmail(), settings.getVoiceCode());
    }

    // 음성 응답에 사용할 회원의 음성 코드를 조회한다. 설정 행이 없으면 기본 목소리(marin)다.
    public String getVoiceCode(String email) {
        Map<String, Object> settings = evermeSettingsDao.selectEvermeSettings(email);
        return settings == null ? "marin" : (String) settings.getOrDefault("voice", "marin");
    }
}
