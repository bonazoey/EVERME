package com.example.everme.service;

import com.example.everme.dto.ProfileRequest;
import java.security.NoSuchAlgorithmException;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.dao.DuplicateKeyException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.web.server.ResponseStatusException;

import com.example.everme.dao.MemberDao;
import com.example.everme.entity.Member;

import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
public class MemberService {

    private final MemberDao memberDao;
    private record Reset(String email, Instant expiresAt, Instant sentAt) {}
    private final Map<String, Reset> resetTokens = new HashMap<>();
    private final Map<String, Reset> recoveryTokens = new HashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final JavaMailSender mail;
    private final String sender;
    private final String baseUrl;

    public MemberService(MemberDao memberDao, JavaMailSender mail,
            @Value("${spring.mail.username:}") String sender,
            @Value("${app.frontend-url:http://localhost:3000}") String baseUrl) {
        this.memberDao = memberDao;
        this.mail = mail;
        this.sender = sender;
        this.baseUrl = baseUrl.replaceAll("/+$", "");
    }

    @Transactional
    public Map<String, Object> getSettings(String email) {
        memberDao.ensureSettings(email);
        return memberDao.selectSettings(email);
    }

    @Transactional
    public void saveSettings(String email, String voice, String personalityPrompt) {
        memberDao.ensureSettings(email);
        memberDao.saveSettings(email, voice, personalityPrompt);
    }

    public Member getMember(String email){
        return memberDao.selectById(email);
    }
    public synchronized boolean withdraw(String email) {
        if (memberDao.deactivate(email) != 1) return false;
        resetTokens.entrySet().removeIf(entry -> entry.getValue().email().equals(email));
        recoveryTokens.entrySet().removeIf(entry -> entry.getValue().email().equals(email));
        return true;
    }
    public boolean updateProfile(String email, ProfileRequest request) {
        Member member = new Member();
        member.setEmail(email);
        member.setName(request.getName().trim());
        member.setBirthDate(request.getBirthDate());
        member.setNationality(request.getNationality().trim());
        member.setPhone(request.getPhone().trim());
        member.setGender(request.getGender());
        return memberDao.updateProfile(member) == 1;
    }
    @Transactional
    public int signup(Member member) {
        if (memberDao.selectById(member.getEmail()) != null) {
            throw new DuplicateKeyException("이미 가입된 이메일입니다.");
        }
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        member.setPassword(encoder.encode(member.getPassword()));
        int inserted = memberDao.insert(member);
        if (inserted != 1) throw new IllegalStateException("Failed to create member");
        memberDao.insertDefaultSettings(member.getEmail());
        return inserted;
    }

    private String digestResetToken(String token) {
        try { return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    public synchronized boolean requestAccountRecovery(String email) {
        email = email.trim();
        Instant now = Instant.now();
        recoveryTokens.entrySet().removeIf(entry -> !entry.getValue().expiresAt().isAfter(now));
        Member member = memberDao.selectForLogin(email);
        if (member == null || member.getIsActive()) return false;
        final String target = email;
        if (recoveryTokens.values().stream().anyMatch(entry -> entry.email().equals(target) && entry.sentAt().plusSeconds(60).isAfter(now))) return true;
        if (recoveryTokens.size() >= 10000 || sender.isBlank()) {
            log.warn("Account recovery mail unavailable or capacity reached");
            return true;
        }
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(sender);
        message.setTo(email);
        message.setSubject("[EVERME] 계정 복구");
        message.setText("계정 복구를 요청하셨다면 아래 링크를 열어 주세요. 링크는 15분 동안 유효합니다.\n\n" + baseUrl + "/recover-account/confirm#" + token + "\n\n요청하지 않았다면 이 메일을 무시해 주세요.");
        try { mail.send(message); } catch (MailException e) { log.warn("Account recovery mail delivery failed", e); return true; }
        recoveryTokens.entrySet().removeIf(entry -> entry.getValue().email().equals(target));
        recoveryTokens.put(digestResetToken(token), new Reset(email, now.plusSeconds(900), now));
        return true;
    }

    public synchronized void recoverAccount(String token) {
        String key = digestResetToken(token);
        Reset entry = recoveryTokens.get(key);
        if (entry == null || !entry.expiresAt().isAfter(Instant.now())) {
            recoveryTokens.remove(key);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "복구 링크가 만료되었거나 유효하지 않습니다.");
        }
        if (memberDao.reactivate(entry.email()) != 1) {
            recoveryTokens.remove(key);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "복구 링크가 만료되었거나 유효하지 않습니다.");
        }
        recoveryTokens.remove(key);
    }

    public synchronized void requestPasswordReset(String email) {
        email = email.trim();
        Instant now = Instant.now();
        resetTokens.entrySet().removeIf(e -> !e.getValue().expiresAt().isAfter(now));
        if (getMember(email) == null) return;
        final String target = email;
        if (resetTokens.values().stream().anyMatch(e -> e.email().equals(target) && e.sentAt().plusSeconds(60).isAfter(now))) return;
        if (resetTokens.size() >= 10000 || sender.isBlank()) { log.warn("Password reset mail unavailable or capacity reached"); return; }
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(sender);
        message.setTo(email);
        message.setSubject("[EVERME] 비밀번호 재설정");
        message.setText("비밀번호 재설정을 요청하셨다면 아래 링크를 열어 주세요. 링크는 15분 동안 유효합니다.\n\n" + baseUrl + "/reset-password/new#" + token + "\n\n요청하지 않았다면 이 메일을 무시해 주세요.");
        try { mail.send(message); } catch (MailException e) { log.warn("Password reset mail delivery failed", e); return; }
        resetTokens.entrySet().removeIf(e -> e.getValue().email().equals(target));
        resetTokens.put(digestResetToken(token), new Reset(email, now.plusSeconds(900), now));
    }

    public synchronized void resetPassword(String token, String password) {
        String key = digestResetToken(token);
        Reset entry = resetTokens.get(key);
        if (entry == null || !entry.expiresAt().isAfter(Instant.now())) {
            resetTokens.remove(key);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "재설정 링크가 만료되었거나 유효하지 않습니다.");
        }
        if (memberDao.updatePassword(entry.email(), new BCryptPasswordEncoder().encode(password)) != 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "유효하지 않은 링크입니다.");
        }
        resetTokens.remove(key);
    }

    public String login(Member member) {
        if (member.getEmail() == null || member.getEmail().isBlank()
                || member.getPassword() == null || member.getPassword().isEmpty()) {
            return "wrongPassword";
        }
        Member db = memberDao.selectForLogin(member.getEmail());
        if (db == null || db.getPassword() == null) {
            return "wrongPassword";
        }
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        boolean result = encoder.matches(member.getPassword(), db.getPassword());
        if(!result){
            return "wrongPassword";
        }
        if (!db.getIsActive()) return "withdrawn";
        return "success";
    }

}
