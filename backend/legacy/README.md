# 미사용 백엔드 골격 보관

회원 인증 구현과 Clone Lab 구현에서 참조하지 않는 빈 Service·Dao 및 미사용 DTO를 보관한다. 기존 패키지 선언과 상대 경로를 유지하며, 이 디렉토리는 Gradle 기본 소스 경로인 `backend/src/main/java` 밖에 있어 컴파일·Spring 컴포넌트 등록 대상이 아니다.

- `service/`: Access, Account, Analysis, Clone, Invitation, OwnerConversation, ViewerConversation의 빈 Service 7개.
- `dao/`: 같은 기능의 빈 Dao 7개.
- `dto/ConsentSelection.java`: 참조되지 않는 동의 선택 DTO.

회원가입·로그인·JWT·내 프로필 조회의 Controller·Service·Dao·Entity·요청 DTO·MemberMapper.xml은 활성 소스에 유지한다. 기존 미구현 Controller와 그 요청 DTO도 엔드포인트 계약을 유지하기 위해 이동하지 않는다. 복원 시에는 필요한 파일만 활성 소스 경로로 옮기고 현재 API·DB 설계에 맞춰 구현한다.
