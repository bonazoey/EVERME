package com.example.everme.service;

import org.springframework.dao.DuplicateKeyException;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

import com.example.everme.support.Catalog;
import com.example.everme.support.Validation;

import com.example.everme.ai.Ai;
import com.example.everme.ai.Ai.Result;
import com.example.everme.ai.AiSchemas;
import com.example.everme.common.ApiException;
import com.example.everme.common.JsonUtils;
import com.example.everme.common.SqlIdentifiers;
import com.example.everme.common.AiUsage;
import com.example.everme.dao.MemberDao;
import com.example.everme.dao.SessionDao;
import com.example.everme.dto.QueryResponse;
import com.example.everme.entity.Member;
import com.example.everme.prompt.Prompts;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

// 대화 처리용 회원 조회·존재 확인·잠금을 담당한다. 인증은 기존 MemberService가 담당한다.
@Service
@Profile("!clone-lab")
public class MemberDataService {
  private final MemberDao memberDao;
  private final SessionDao sessionDao;
  private final ObjectMapper json;
  private final TransactionTemplate tx;
  private final Catalog catalog;
  private final AiSchemas schemas;
  private final Ai ai;
  private final ProfileService profiles;

  public MemberDataService(MemberDao memberDao, SessionDao sessionDao, ObjectMapper json, TransactionTemplate tx, Catalog catalog, AiSchemas schemas, Ai ai, ProfileService profiles) {
    this.memberDao = memberDao;
    this.sessionDao = sessionDao;
    this.json = json;
    this.tx = tx;
    this.catalog = catalog;
    this.schemas = schemas;
    this.ai = ai;
    this.profiles = profiles;
  }

  // 사용자 존재를 확인하고 없으면 조회 오류를 발생시킨다.
  public Map<String, Object> requireMember(String email) {
    Map<String, Object> row = memberDao.selectMember(email);
    if (row == null) {
      throw new ApiException(404, "회원을 찾을 수 없습니다.");
    }
    return row;
  }

  // 계정 설정에서 선택한 AI 응답 스타일을 조회한다.
  public String personalityPrompt(String email) {
    Map<String, Object> settings = memberDao.selectSettings(email);
    return settings == null ? null : (String) settings.get("personalityPrompt");
  }

  // 음성 응답에 사용할 회원의 음성 코드를 조회한다.
  public String voiceCode(String email) {
    Map<String, Object> settings = memberDao.selectSettings(email);
    return settings == null ? "marin" : (String) settings.getOrDefault("voice", "marin");
  }

  // 후속 저장이 사용할 사용자 행 잠금을 획득한다.
  public Map<String, Object> lockMember(String email) {
    return memberDao.selectMemberForUpdate(email);
  }

  // 선택한 소유자의 사용자 대화 세션인지 확인한다.
  public Map<String, Object> requireBatch(String user, Long batch) {
    Map<String, Object> row = sessionDao.selectOwnerSession(user, batch);
    if (row == null) {
      throw new ApiException(404, "대화 배치를 찾을 수 없습니다.");
    }
    return row;
  }

  // 허용된 테이블·컬럼인지 확인하고 다음 시퀀스 값을 조회한다.
  public Long nextId(String table, String column) {
    SqlIdentifiers.sequence(table, column);
    return memberDao.selectNextSerialValue("public", table, column);
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class MemberCreation {
    private Member member;
    private Map<String, Object> metrics;

    public Map<String, Object> metrics() {
      return metrics;
    }
}

  // 테스트 사용자 선택 목록을 조회한다.
  public List<QueryResponse.Member> members() {
    return memberDao.selectAllMembers().stream().map(QueryResponse.Member::from).toList();
  }

  // 테스트 코드: 합성 인물을 생성한다. 실제 회원가입은 MemberService.signup을 사용한다.
  public MemberCreation createMember(Member user, String seed) {
    Map<String, Object> result = createMember(user.getEmail(), user.getName(), seed);
    Member created = new Member();
    created.setEmail((String) result.get("email"));
    created.setName((String) result.get("name"));
    return new MemberCreation(created, JsonUtils.map(result.get("metrics")));
  }

  // 테스트 코드: 인물 설정과 초기 프로필을 생성하며 일반 회원가입에서는 호출하지 않는다.
  public Map<String, Object> createMember(String email, String name, String seed) {
    if (email == null || email.length() > 254
        || !email.matches("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9.-]+")) {
      throw ApiException.invalid("올바른 회원 이메일을 입력해 주세요.");
    }
    Validation.text(name, 80, "이름");
    Validation.text(seed, 3000, "인물 설명");
    if (memberDao.selectMember(email) != null) {
      throw ApiException.conflict("이미 등록된 회원 이메일입니다.");
    }
    Map<String, Object> input = new LinkedHashMap<>();
    input.put("seed", seed);
    input.put("catalog", catalog.analysisDocument());
    Result result = ai.structured("generation", Prompts.PERSONA, input, schemas.persona(catalog));
    Map<String, Object> persona = result.data();
    Map<String, Object> scores = JsonUtils.map(persona.get("scores"));
    if (scores.size() != 140 || JsonUtils.text(persona.get("biography")).isBlank()) {
      throw ApiException.invalid("가상 인물 설정 오류입니다.");
    }
    for (String code : catalog.codes()) {
      Validation.score(scores.get(code));
    }
    try {
      tx.executeWithoutResult(
        s -> {
          memberDao.insertLabMember(email, name, JsonUtils.write(json, persona));
          for (String domain : catalog.domains().keySet()) {
            profiles.initialize(domain, email);
          }
        });
    } catch (DuplicateKeyException duplicate) {
      throw ApiException.conflict("이미 등록된 회원 이메일입니다.");
    }
    Map<String, Object> r = new LinkedHashMap<>();
    r.put("email", email);
    r.put("name", name);
    r.put("metrics", AiUsage.metrics(result));
    return r;
  }
}
