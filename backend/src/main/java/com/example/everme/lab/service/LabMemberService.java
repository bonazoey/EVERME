package com.example.everme.lab.service;

import org.springframework.dao.DuplicateKeyException;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

import com.example.everme.lab.support.LabCatalog;
import com.example.everme.lab.support.LabValidation;

import com.example.everme.lab.ai.LabAi;
import com.example.everme.lab.ai.LabAi.Result;
import com.example.everme.lab.ai.LabSchemas;
import com.example.everme.lab.common.LabException;
import com.example.everme.lab.common.LabJson;
import com.example.everme.lab.common.LabSqlIdentifiers;
import com.example.everme.lab.common.LabUsage;
import com.example.everme.dao.MemberDao;
import com.example.everme.lab.dao.LabSessionDao;
import com.example.everme.lab.dto.LabQueryResponse;
import com.example.everme.entity.Member;
import com.example.everme.lab.prompt.LabPrompts;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

// 테스트 사용자 생성·조회와 존재 확인을 담당한다.
@Service
@Profile("clone-lab")
public class LabMemberService {
  private final MemberDao memberDao;
  private final LabSessionDao labSessionDao;
  private final ObjectMapper json;
  private final TransactionTemplate tx;
  private final LabCatalog catalog;
  private final LabSchemas schemas;
  private final LabAi ai;
  private final LabProfileService profiles;

  public LabMemberService(MemberDao memberDao, LabSessionDao labSessionDao, ObjectMapper json, TransactionTemplate tx, LabCatalog catalog, LabSchemas schemas, LabAi ai, LabProfileService profiles) {
    this.memberDao = memberDao;
    this.labSessionDao = labSessionDao;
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
      throw new LabException(404, "테스트 사용자를 찾을 수 없습니다.");
    }
    return row;
  }

  // 후속 저장이 사용할 사용자 행 잠금을 획득한다.
  public Map<String, Object> lockMember(String email) {
    return memberDao.selectMemberForUpdate(email);
  }

  // 선택한 소유자의 사용자 대화 세션인지 확인한다.
  public Map<String, Object> requireBatch(String user, Long batch) {
    Map<String, Object> row = labSessionDao.selectOwnerSession(user, batch);
    if (row == null) {
      throw new LabException(404, "대화 배치를 찾을 수 없습니다.");
    }
    return row;
  }

  // 허용된 테이블·컬럼인지 확인하고 다음 시퀀스 값을 조회한다.
  public Long nextId(String table, String column) {
    LabSqlIdentifiers.sequence(table, column);
    return memberDao.selectNextSerialValue("clone_lab", table, column);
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
  public List<LabQueryResponse.Member> members() {
    return memberDao.selectAllMembers().stream().map(LabQueryResponse.Member::from).toList();
  }

  // 인물 설정을 생성하고 사용자와 초기 프로필을 저장한다.
  public MemberCreation createMember(Member user, String seed) {
    Map<String, Object> result = createMember(user.getEmail(), user.getName(), seed);
    Member created = new Member();
    created.setEmail((String) result.get("email"));
    created.setName((String) result.get("name"));
    return new MemberCreation(created, LabJson.map(result.get("metrics")));
  }

  // 인물 설정을 생성하고 사용자와 초기 프로필을 저장한다.
  public Map<String, Object> createMember(String email, String name, String seed) {
    if (email == null || email.length() > 254
        || !email.matches("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9.-]+")) {
      throw LabException.invalid("올바른 회원 이메일을 입력해 주세요.");
    }
    LabValidation.text(name, 80, "이름");
    LabValidation.text(seed, 3000, "인물 설명");
    if (memberDao.selectMember(email) != null) {
      throw LabException.conflict("이미 등록된 회원 이메일입니다.");
    }
    Map<String, Object> input = new LinkedHashMap<>();
    input.put("seed", seed);
    input.put("catalog", catalog.analysisDocument());
    Result result = ai.structured("generation", LabPrompts.PERSONA, input, schemas.persona(catalog));
    Map<String, Object> persona = result.data();
    Map<String, Object> scores = LabJson.map(persona.get("scores"));
    if (scores.size() != 140 || LabJson.text(persona.get("biography")).isBlank()) {
      throw LabException.invalid("가상 인물 설정 오류입니다.");
    }
    for (String code : catalog.codes()) {
      LabValidation.score(scores.get(code));
    }
    try {
      tx.executeWithoutResult(
        s -> {
          memberDao.insertLabMember(email, name, LabJson.write(json, persona));
          for (String domain : catalog.domains().keySet()) {
            profiles.initialize(domain, email);
          }
        });
    } catch (DuplicateKeyException duplicate) {
      throw LabException.conflict("이미 등록된 회원 이메일입니다.");
    }
    Map<String, Object> r = new LinkedHashMap<>();
    r.put("email", email);
    r.put("name", name);
    r.put("metrics", LabUsage.metrics(result));
    return r;
  }
}
