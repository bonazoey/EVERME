package com.example.everme.controller;

import org.slf4j.LoggerFactory;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import com.example.everme.common.ApiMemberContext;
import com.example.everme.dto.GoogleSignupRequest;
import com.example.everme.entity.Member;
import com.example.everme.service.GoogleOAuthService;
import com.example.everme.service.GoogleOAuthService.Identity;
import com.example.everme.service.JwtService;
import com.example.everme.service.MemberService;
import com.example.everme.service.TwoFactorService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.UriComponentsBuilder;

@RestController
@RequestMapping("/api/member/oauth/google")
public class GoogleOAuthController {
    private record Attempt(String state, String verifier, Instant expiresAt, String linkEmail) {
    }

    private record Pending(Identity identity, Instant expiresAt) {
    }

    private final SecureRandom random = new SecureRandom();
    private final GoogleOAuthService googleOAuthService;
    private final JwtService jwtService;
    private final MemberService memberService;
    private final ApiMemberContext apiMemberContext;
    private final TwoFactorService twoFactorService;
    private final String frontendUrl;
    private static final String ATTEMPT = "googleAttempt";
    private static final String PENDING = "googlePending";
    private static final String RESULT = "googleResult";

    public GoogleOAuthController(GoogleOAuthService googleOAuthService, JwtService jwtService,
            MemberService memberService, ApiMemberContext apiMemberContext, TwoFactorService twoFactorService,
            @Value("${app.frontend-url:http://localhost:3000}") String frontendUrl) {
        this.googleOAuthService = googleOAuthService;
        this.jwtService = jwtService;
        this.memberService = memberService;
        this.apiMemberContext = apiMemberContext;
        this.twoFactorService = twoFactorService;
        this.frontendUrl = frontendUrl.replaceAll("/+$", "");
    }

    private String randomValue() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String challenge(String verifier) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private ResponseEntity<Void> redirect(String destination) {
        URI uri = URI.create(frontendUrl + destination);
        return ResponseEntity.status(HttpStatus.FOUND).cacheControl(CacheControl.noStore()).location(uri).build();
    }

    @GetMapping
    public ResponseEntity<Void> start(HttpServletRequest request) {
        HttpSession session = request.getSession(true);
        request.changeSessionId();
        String state = randomValue();
        String verifier = randomValue();
        session.removeAttribute(PENDING);
        session.removeAttribute(RESULT);
        session.setAttribute(ATTEMPT, new Attempt(state, verifier, Instant.now().plusSeconds(600), null));
        URI uri = googleOAuthService.authorizationUri(state, challenge(verifier));
        return ResponseEntity.status(HttpStatus.FOUND).cacheControl(CacheControl.noStore()).location(uri).build();
    }

    @GetMapping("/connection")
    public ResponseEntity<Map<String, Boolean>> connection(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String email = apiMemberContext.email(authorization);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("connected", googleOAuthService.isConnected(email)));
    }

    @PostMapping("/connection/start")
    public ResponseEntity<Map<String, String>> startConnection(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            HttpServletRequest request) {
        String email = apiMemberContext.email(authorization);
        if (googleOAuthService.isConnected(email))
            return ResponseEntity.status(409).build();
        HttpSession session = request.getSession(true);
        request.changeSessionId();
        String state = randomValue(), verifier = randomValue();
        URI uri = googleOAuthService.authorizationUri(state, challenge(verifier));
        session.setAttribute(ATTEMPT, new Attempt(state, verifier, Instant.now().plusSeconds(600), email));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("url", uri.toString()));
    }

    @PostMapping("/connection/delete")
    public ResponseEntity<Void> disconnect(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestBody Map<String, String> body) {
        String email = apiMemberContext.email(authorization);
        Member login = new Member();
        login.setEmail(email);
        login.setPassword(body.get("password"));
        if (!"success".equals(memberService.login(login)))
            return ResponseEntity.status(403).build();
        googleOAuthService.unlink(email);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/callback")
    public ResponseEntity<Void> callback(@RequestParam(required = false) String code,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String error, HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null)
            return redirect("/oauth/google/callback");
        Attempt attempt;
        synchronized (session) {
            attempt = (Attempt) session.getAttribute(ATTEMPT);
            session.removeAttribute(ATTEMPT);
            session.removeAttribute(PENDING);
            session.removeAttribute(RESULT);
        }
        if (attempt == null || !attempt.expiresAt().isAfter(Instant.now()) || state == null || code == null
                || error != null
                || !MessageDigest.isEqual(attempt.state().getBytes(StandardCharsets.UTF_8),
                        state.getBytes(StandardCharsets.UTF_8))) {
            return redirect(attempt != null && attempt.linkEmail() != null ? "/settings?google=error"
                    : "/oauth/google/callback");
        }
        try {
            Identity identity = googleOAuthService.authenticate(code, attempt.verifier());
            if (attempt.linkEmail() != null) {
                Member member = memberService.getMember(attempt.linkEmail());
                if (member == null || !member.getIsActive())
                    return redirect("/settings?google=error");
                googleOAuthService.link(attempt.linkEmail(), identity);
                return redirect("/settings?google=connected");
            }
            Member linked = googleOAuthService.linkedMember(identity);
            if (linked != null && !linked.getIsActive())
                session.setAttribute(RESULT, "withdrawn");
            else if (linked != null) {
                session.setAttribute(PENDING, new Pending(identity, Instant.now().plusSeconds(600)));
                session.setAttribute(RESULT, "login");
            } else if (googleOAuthService.emailExists(identity))
                session.setAttribute(RESULT, "existing");
            else {
                session.setAttribute(PENDING, new Pending(identity, Instant.now().plusSeconds(600)));
                session.setAttribute(RESULT, "signup");
            }
        } catch (RuntimeException ex) {
            if (attempt.linkEmail() != null)
                return redirect(
                        ex instanceof DuplicateKeyException ? "/settings?google=conflict" : "/settings?google=error");
            org.slf4j.LoggerFactory.getLogger(GoogleOAuthController.class).warn("Google sign-in failed: {}",
                    ex.getClass().getSimpleName());
        }
        return redirect("/oauth/google/callback");
    }

    private Pending pending(HttpSession session) {
        if (session == null)
            return null;
        Pending value = (Pending) session.getAttribute(PENDING);
        if (value == null || !value.expiresAt().isAfter(Instant.now())) {
            session.removeAttribute(PENDING);
            return null;
        }
        return value;
    }

    @PostMapping("/result")
    public ResponseEntity<Map<String, String>> result(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null)
            return ResponseEntity.status(401).build();
        synchronized (session) {
            String result = (String) session.getAttribute(RESULT);
            session.removeAttribute(RESULT);
            if ("existing".equals(result) || "withdrawn".equals(result))
                return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("status", result));
            Pending pending = pending(session);
            if (pending == null)
                return ResponseEntity.status(401).build();
            if ("signup".equals(result))
                return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("status", "signup"));
            if (!"login".equals(result))
                return ResponseEntity.status(401).build();
            session.removeAttribute(PENDING);
            Member member = googleOAuthService.linkedMember(pending.identity());
            if (member == null || !member.getIsActive())
                return ResponseEntity.status(401).build();
            if (memberService.twoFactorEnabled(member.getEmail())) {
                return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("status", "twoFactor", "challenge", twoFactorService.start(member.getEmail())));
            }
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(Map.of("status", "login", "token", jwtService.createToken(member)));
        }
    }

    @GetMapping("/signup")
    public ResponseEntity<Map<String, String>> signupInfo(HttpServletRequest request) {
        Pending pending = pending(request.getSession(false));
        if (pending == null)
            return ResponseEntity.status(401).build();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("email", pending.identity().email(), "name", pending.identity().name()));
    }

    @PostMapping("/signup")
    public ResponseEntity<Map<String, String>> signup(@Valid @RequestBody GoogleSignupRequest body,
            HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null)
            return ResponseEntity.status(401).build();
        synchronized (session) {
            Pending pending = pending(session);
            if (pending == null)
                return ResponseEntity.status(401).build();
            try {
                Member member = googleOAuthService.signup(pending.identity(), body);
                session.removeAttribute(PENDING);
                return ResponseEntity.status(201).cacheControl(CacheControl.noStore())
                        .body(Map.of("token", jwtService.createToken(member)));
            } catch (DuplicateKeyException exception) {
                session.removeAttribute(PENDING);
                return ResponseEntity.status(409).body(Map.of("code", "ACCOUNT_EXISTS"));
            }
        }
    }
}
