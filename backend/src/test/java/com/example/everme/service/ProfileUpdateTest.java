package com.example.everme.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.javamail.JavaMailSender;
import com.example.everme.controller.AccountController;
import com.example.everme.common.ApiMemberContext;
import com.example.everme.dao.MemberDao;
import com.example.everme.dto.ProfileRequest;
import com.example.everme.entity.Member;
import org.springframework.web.server.ResponseStatusException;

class ProfileUpdateTest {
    @Test
    void updateUsesAuthenticatedEmailAndSavesProfile() {
        MemberDao dao = mock(MemberDao.class);
        MemberService service = new MemberService(dao, mock(JavaMailSender.class), "", "http://localhost:3000");
        ProfileRequest request = new ProfileRequest();
        request.setName(" 이름 "); request.setBirthDate(LocalDate.of(1990, 1, 1));
        request.setNationality("대한민국"); request.setPhone("01012345678"); request.setGender("male");
        when(dao.updateProfile(any())).thenReturn(1);
        assertTrue(service.updateProfile("owner@example.com", request));
        ArgumentCaptor<Member> saved = ArgumentCaptor.forClass(Member.class);
        verify(dao).updateProfile(saved.capture());
        assertEquals("owner@example.com", saved.getValue().getEmail());
        assertEquals("이름", saved.getValue().getName());
        assertEquals(request.getBirthDate(), saved.getValue().getBirthDate());
    }

    @Test
    void updateRequiresAuthenticationAndDoesNotUpdateMissingAccount() {
        JwtService jwt = mock(JwtService.class);
        MemberService members = mock(MemberService.class);
        AccountController controller = new AccountController(new ApiMemberContext(jwt, members), members);
        ProfileRequest request = new ProfileRequest();
        assertEquals(401, assertThrows(ResponseStatusException.class, () -> controller.updateProfile(null, request)).getStatusCode().value());
        verifyNoInteractions(members);
        when(jwt.getEmail("Bearer token")).thenReturn("owner@example.com");
        Member active = new Member();
        active.setIsActive(true);
        when(members.getMember("owner@example.com")).thenReturn(active);
        assertEquals(401, controller.updateProfile("Bearer token", request).getStatusCode().value());
        verify(members).updateProfile("owner@example.com", request);
    }
}
