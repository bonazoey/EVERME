package com.example.everme.lab.support;

import com.example.everme.lab.common.LabException;
import com.example.everme.lab.common.LabJson;
import com.example.everme.lab.common.LabVectors;
import com.example.everme.lab.dao.LabSessionDao;
import com.example.everme.lab.dao.LabMessageDao;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

// 사용자·정보이용자 원문의 공통 저장 형식을 구성하는 내부 협력 객체다.
@Component
@Profile("clone-lab")
public class LabMessageWriter {
  private final LabSessionDao labSessionDao;
  private final LabMessageDao labMessageDao;
  private final ObjectMapper json;

  public LabMessageWriter(LabSessionDao labSessionDao, LabMessageDao labMessageDao, ObjectMapper json) {
    this.labSessionDao = labSessionDao;
    this.labMessageDao = labMessageDao;
    this.json = json;
  }

  public static String content(String user, String assistant) {
    return "USER: " + user + "\nASSISTANT: " + assistant;
  }

  public Map<String, Object> metadata(Long owner, Long actor, Long session, String type) {
    Map<String, Object> meta = LabJson.object();
    meta.put("owner_id", owner.toString());
    meta.put("viewer_id", actor.toString());
    meta.put("session_id", session.toString());
    meta.put("conversation_type", type);
    return meta;
  }

  // 세션 참여자와 종류를 확인하고 수신 시각·원문·임베딩을 기록한다.
  public void turn(
      Long id,
      Long owner,
      Long actor,
      Long session,
      String type,
      int ordinal,
      String user,
      String assistant,
      float[] vector,
      Instant received,
      Instant answered,
      boolean synthetic,
      Object response) {
    Map<String, Object> selected = labSessionDao.selectSessionForUpdate(session);
    if (selected == null
        || !owner.equals(((Number) selected.get("owner_id")).longValue())
        || !actor.equals(((Number) selected.get("viewer_id")).longValue())
        || !type.equals(selected.get("conversation_type").toString())) {
      throw LabException.conflict("대화방의 소유자·참여자·종류가 일치하지 않습니다.");
    }
    Map<String, Object> meta = metadata(owner, actor, session, type);
    meta.put("message_id", id.toString());
    meta.put("ordinal", ordinal);
    meta.put("user_text", user);
    meta.put("assistant_text", assistant);
    meta.put("user_received_at", received.toString());
    meta.put("assistant_received_at", answered.toString());
    meta.put("synthetic", synthetic);
    if (synthetic) {
      meta.put("time_semantics", "generation_request_response_shared_by_pairs");
    }
    if (response != null) {
      meta.put("response", response);
    }
    labMessageDao.insertSessionMessage(
            id,
            content(user, assistant),
            vector == null ? null : LabVectors.format(vector),
            LabJson.write(json, meta),
            "owner".equals(type) ? "pending" : "saved");
  }
}
