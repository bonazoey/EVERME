package com.example.everme.lab.service;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import com.example.everme.lab.common.LabException;
import com.example.everme.lab.common.LabSqlIdentifiers;
import com.example.everme.lab.dao.LabDao;

// 사용자·대화 존재 확인과 실행 상태 조립을 담당하며 상위 서비스에 의존하지 않는다.
@Service
@Profile("clone-lab")
public class LabUserService {
  private final LabDao labDao;

  public LabUserService(LabDao labDao) {
    this.labDao = labDao;
  }

  public Map<String, Object> requireUser(Long id) {
    Map<String, Object> row = withRun(labDao.selectUser(id), id);
    if (row == null) {
      throw new LabException(404, "테스트 사용자를 찾을 수 없습니다.");
    }
    return row;
  }

  // 잠금과 후속 갱신은 호출자가 시작한 동일 트랜잭션에서 실행한다.
  public Map<String, Object> lockUser(Long id) {
    return withRun(labDao.selectUserForUpdate(id), id);
  }

  private Map<String, Object> withRun(Map<String, Object> row, Long id) {
    if (row == null) {
      return null;
    }
    Map<String, Object> result = new LinkedHashMap<>(row);
    String state = labDao.selectLatestRun(id);
    result.put("run_state", state == null ? "{}" : state);
    return result;
  }

  public Map<String, Object> requireBatch(Long user, Long batch) {
    Map<String, Object> row = labDao.selectOwnerSession(user, batch);
    if (row == null) {
      throw new LabException(404, "대화 배치를 찾을 수 없습니다.");
    }
    return row;
  }

  public Long nextId(String table, String column) {
    LabSqlIdentifiers.sequence(table, column);
    return labDao.selectNextSerialValue(table, column);
  }
}
