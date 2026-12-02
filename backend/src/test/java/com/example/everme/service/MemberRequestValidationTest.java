package com.example.everme.service;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.example.everme.controller.MemberController;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class MemberRequestValidationTest {
    @Test
    void invalidRequestsAreRejectedBeforeServiceIsCalled() throws Exception {
        MemberService members = mock(MemberService.class);
        EmailVerificationService verification = mock(EmailVerificationService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new MemberController(members, mock(JwtService.class), verification, mock(TwoFactorService.class), mock(GoogleOAuthService.class), mock(com.example.everme.common.ApiMemberContext.class), "http://localhost:3000")).build();
        mvc.perform(post("/api/member/signup").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"bad\",\"password\":\"short\",\"name\":\"\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mvc.perform(post("/api/member/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"bad\",\"password\":\"\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        verifyNoInteractions(members, verification);
    }

    @Test
    void validLoginReachesService() throws Exception {
        MemberService members = mock(MemberService.class);
        when(members.login(any())).thenReturn("wrongPassword");
        var mvc = MockMvcBuilders.standaloneSetup(new MemberController(members, mock(JwtService.class), mock(EmailVerificationService.class), mock(TwoFactorService.class), mock(GoogleOAuthService.class), mock(com.example.everme.common.ApiMemberContext.class), "http://localhost:3000")).build();
        mvc.perform(post("/api/member/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"member@example.com\",\"password\":\"password123\"}"))
                .andExpect(status().isUnauthorized());
        verify(members).login(any());
    }
}
