package com.example.everme.dto;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

/**
 * 엔드포인트 요청 계약 초안. 검증 규칙과 인증은 서비스 구현 단계에서 확정한다.
 * 자격 증명을 포함한 요청 객체는 로그로 출력하지 않는다.
 */
public final class EndpointRequests {
    private EndpointRequests() {}
    /** 프론트에 표시한 필수 약관 동의 여부. true 검증은 후속 구현하며 문서·동의 이력은 DB에 저장하지 않는다. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SignupRequest {
      private String name;
      private String email;
      private String password;
      private Boolean agreedToTerms;




}
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LoginRequest {
      private String email;
      private String password;


}
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PasswordResetRequest {
      private String email;

}
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PasswordChangeRequest {
      private String token;
      private String newPassword;


}
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ProfileRequest {
      private String name;
      private java.time.LocalDate birthDate;
      private String nationality;
      private String phone;
      private String gender;





}
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SettingsRequest {
      private String voice;

}
    /** 대변인 대화의 대상 클론. 대화 종류와 참여자는 서버에서 결정한다. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ViewerConversationRequest {
      private java.util.UUID cloneId;

}
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TitleRequest {
      private String title;

}
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MessageRequest {
      private String content;

}
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InvitationRequest {
      private String email;
      private Integer maxAccessLevel;
      private java.util.UUID groupId;



}
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class AccessRequest {
      private Integer maxAccessLevel;

}
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class GroupRequest {
      private String name;

}
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MembershipRequest {
      private java.util.UUID groupId;

}
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InvitationResponseRequest {
      private String decision;

}
}

