package com.example.everme.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.net.URI;
import com.example.everme.controller.GoogleOAuthController;
import com.example.everme.common.ApiMemberContext;
import com.example.everme.entity.Member;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.web.util.UriComponentsBuilder;

class GoogleOAuthControllerTest {
    @Test
    void callbackRejectsInvalidStateAndNeverAuthenticates() {
        GoogleOAuthService google = mock(GoogleOAuthService.class);
        when(google.authorizationUri(anyString(), anyString())).thenReturn(URI.create("https://accounts.google.com/"));
        GoogleOAuthController controller = new GoogleOAuthController(google, mock(JwtService.class), mock(MemberService.class), mock(ApiMemberContext.class), mock(TwoFactorService.class), "http://localhost:3000");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setSession(new MockHttpSession());
        controller.start(request);
        controller.callback("code", "wrong-state", null, request);
        verify(google, never()).authenticate(anyString(), anyString());
        assertEquals(401, controller.result(request).getStatusCode().value());
    }

    @Test
    void callbackUsesStateOnceAndExchangesLoginResultOnce() {
        GoogleOAuthService google = mock(GoogleOAuthService.class);
        JwtService jwt = mock(JwtService.class);
        when(google.authorizationUri(anyString(), anyString())).thenAnswer(invocation ->
                URI.create("https://accounts.google.com/?state=" + invocation.getArgument(0)));
        var identity = new GoogleOAuthService.Identity("google-sub", "member@example.com", "Name");
        Member member = new Member(); member.setEmail("member@example.com");
        when(google.authenticate(eq("code"), anyString())).thenReturn(identity);
        when(google.linkedMember(identity)).thenReturn(member);
        when(jwt.createToken(member)).thenReturn("jwt-token");
        GoogleOAuthController controller = new GoogleOAuthController(google, jwt, mock(MemberService.class), mock(ApiMemberContext.class), mock(TwoFactorService.class), "http://localhost:3000");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setSession(new MockHttpSession());
        String state = UriComponentsBuilder.fromUri(controller.start(request).getHeaders().getLocation()).build().getQueryParams().getFirst("state");
        assertEquals("http://localhost:3000/oauth/google/callback", controller.callback("code", state, null, request).getHeaders().getLocation().toString());
        var response = controller.result(request);
        assertEquals("jwt-token", response.getBody().get("token"));
        assertEquals(401, controller.result(request).getStatusCode().value());
        controller.callback("code", state, null, request);
        verify(google, times(1)).authenticate(eq("code"), anyString());
    }

    @Test
    void existingEmailIsNotAutomaticallyLinkedOrLoggedIn() {
        GoogleOAuthService google = mock(GoogleOAuthService.class);
        JwtService jwt = mock(JwtService.class);
        when(google.authorizationUri(anyString(), anyString())).thenAnswer(invocation ->
                URI.create("https://accounts.google.com/?state=" + invocation.getArgument(0)));
        var identity = new GoogleOAuthService.Identity("new-sub", "existing@example.com", "Name");
        when(google.authenticate(eq("code"), anyString())).thenReturn(identity);
        when(google.emailExists(identity)).thenReturn(true);
        GoogleOAuthController controller = new GoogleOAuthController(google, jwt, mock(MemberService.class), mock(ApiMemberContext.class), mock(TwoFactorService.class), "http://localhost:3000");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setSession(new MockHttpSession());
        String state = UriComponentsBuilder.fromUri(controller.start(request).getHeaders().getLocation()).build().getQueryParams().getFirst("state");
        controller.callback("code", state, null, request);
        assertEquals("existing", controller.result(request).getBody().get("status"));
        assertEquals(401, controller.signupInfo(request).getStatusCode().value());
        verifyNoInteractions(jwt);
    }
}
