package com.example.everme.service;

import com.example.everme.dao.MemoryDao;

import com.example.everme.dao.MessageDao;

import com.example.everme.dao.SessionDao;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.time.LocalDate;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;
import org.springframework.mock.web.MockMultipartFile;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.javamail.JavaMailSender;
import com.example.everme.controller.MemberController;
import com.example.everme.common.ApiMemberContext;
import com.example.everme.dao.MemberDao;
import com.example.everme.dto.member.ProfileRequest;
import com.example.everme.entity.Member;
import org.springframework.web.server.ResponseStatusException;

class ProfileUpdateTest {
    @Test
    void uploadsValidatedImageForAuthenticatedMember() throws Exception {
        MemberDao dao = mock(MemberDao.class);
        MemberService service = new MemberService(dao, mock(SessionDao.class), mock(MessageDao.class), mock(MemoryDao.class), mock(JavaMailSender.class), "", "http://localhost:3000");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", output);
        MockMultipartFile image = new MockMultipartFile("file", "photo.png", "image/png", output.toByteArray());
        when(dao.updateProfileImage(eq("owner@example.com"), eq("image/png"), any(byte[].class))).thenReturn(1);

        service.saveProfileImage("owner@example.com", image);
        verify(dao).updateProfileImage("owner@example.com", "image/png", output.toByteArray());
        assertEquals(400, assertThrows(ResponseStatusException.class, () -> service.saveProfileImage(
                "owner@example.com", new MockMultipartFile("file", "fake.png", "image/png", "not an image".getBytes())))
                .getStatusCode().value());
        verifyNoMoreInteractions(dao);
    }

    @Test
    void updateUsesAuthenticatedEmailAndSavesProfile() {
        MemberDao dao = mock(MemberDao.class);
        MemberService service = new MemberService(dao, mock(SessionDao.class), mock(MessageDao.class), mock(MemoryDao.class), mock(JavaMailSender.class), "", "http://localhost:3000");
        Member request = new Member();
        request.setEmail("owner@example.com");
        request.setName(" 이름 "); request.setBirthDate(LocalDate.of(1990, 1, 1));
        request.setNationality("대한민국"); request.setPhone("01012345678"); request.setGender("male");
        when(dao.updateProfile(any())).thenReturn(1);
        assertTrue(service.updateProfile(request));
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
        MemberController controller = new MemberController(members, jwt, mock(com.example.everme.service.EmailVerificationService.class), mock(com.example.everme.service.TwoFactorService.class), mock(com.example.everme.service.GoogleOAuthService.class), new ApiMemberContext(jwt, members), "http://localhost:3000");
        ProfileRequest request = new ProfileRequest();
        assertEquals(401, assertThrows(ResponseStatusException.class, () -> controller.updateProfile(null, request)).getStatusCode().value());
        verifyNoInteractions(members);
        when(jwt.getEmail("Bearer token")).thenReturn("owner@example.com");
        Member active = new Member();
        active.setIsActive(true);
        when(members.getMember("owner@example.com")).thenReturn(active);
        assertEquals(401, controller.updateProfile("Bearer token", request).getStatusCode().value());
        verify(members).updateProfile(argThat(member -> "owner@example.com".equals(member.getEmail())
                && java.util.Objects.equals(request.getName(), member.getName())
                && java.util.Objects.equals(request.getBirthDate(), member.getBirthDate())));
    }
}
