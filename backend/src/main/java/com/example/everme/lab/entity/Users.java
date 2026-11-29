package com.example.everme.lab.entity;

import java.time.OffsetDateTime;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// clone_lab.users
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Users {
  // DB 시퀀스로 발급하는 사용자 ID. 같은 사람도 대화에 따라 owner 또는 viewer가 될 수 있음
  private Long id;

  // 표시 이름
  private String name;

  // 가상 인물 평가용 배경·정답. viewer에게는 없어도 되며 모델 입력에 전달하지 않음
  private String persona;

  // 소유자 프로필 반영 시 증가. 낙관적 충돌 검사와 사용자 행 잠금을 함께 사용
  private Long profileVersion;

  private OffsetDateTime createdAt;
}
