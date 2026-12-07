package com.example.everme.member.service;


import java.util.Iterator;

import java.io.ByteArrayInputStream;
import java.util.Locale;

import java.security.NoSuchAlgorithmException;
import java.io.IOException;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.dao.DuplicateKeyException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.lang.Nullable;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.multipart.MultipartFile;

import com.example.everme.member.dao.MemberDao;
import com.example.everme.member.dao.AuthSessionDao;
import com.example.everme.conversation.dao.MemoryDao;
import com.example.everme.conversation.dao.MessageDao;
import com.example.everme.conversation.dao.SessionDao;
import com.example.everme.member.entity.Member;

import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
public class MemberService {

    private final MemberDao memberDao;
    private final EvermeSettingsService evermeSettingsService;
    private final SessionDao sessionDao;
    private final MessageDao messageDao;
    private final MemoryDao memoryDao;
    private final AuthSessionDao authSessionDao;
    private final TransactionTemplate tx;
    private record Reset(String email, Instant expiresAt, Instant sentAt) {}
    private final Map<String, Reset> resetTokens = new HashMap<>();
    private final Map<String, Reset> recoveryTokens = new HashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private final JavaMailSender mail;
    private final String sender;
    private final String baseUrl;

    public MemberService(MemberDao memberDao, EvermeSettingsService evermeSettingsService, @Nullable SessionDao sessionDao, @Nullable MessageDao messageDao,
            @Nullable MemoryDao memoryDao, AuthSessionDao authSessionDao, TransactionTemplate tx, JavaMailSender mail,
            @Value("${spring.mail.username:}") String sender,
            @Value("${app.frontend-url:http://localhost:3000}") String baseUrl) {
        this.memberDao = memberDao;
        this.evermeSettingsService = evermeSettingsService;
        this.sessionDao = sessionDao;
        this.messageDao = messageDao;
        this.memoryDao = memoryDao;
        this.authSessionDao = authSessionDao;
        this.tx = tx;
        this.mail = mail;
        this.sender = sender;
        this.baseUrl = baseUrl.replaceAll("/+$", "");
    }

    @Transactional(readOnly = true)
    public Map<String, Object> exportData(String email) {
        if (sessionDao == null || messageDao == null || memoryDao == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "내보내기 서비스를 사용할 수 없습니다.");
        }
        List<Map<String, Object>> conversations = sessionDao.selectAllOwnerSessions(email).stream()
                .map(session -> {
                    Long id = ((Number) session.get("id")).longValue();
                    List<Map<String, Object>> turns = messageDao.selectAllSessionMessages(id).stream()
                            .map(message -> {
                                Map<String, Object> turn = new LinkedHashMap<>();
                                turn.put("id", message.get("id"));
                                turn.put("createdAt", message.get("created_at"));
                                turn.put("user", message.get("user_text"));
                                turn.put("assistant", message.get("assistant_text"));
                                return turn;
                            }).toList();
                    Map<String, Object> conversation = new LinkedHashMap<>();
                    conversation.put("id", id);
                    conversation.put("title", session.get("topic"));
                    conversation.put("createdAt", session.get("created_at"));
                    conversation.put("messages", turns);
                    return conversation;
                }).toList();
        return Map.of("formatVersion", 1, "exportedAt", Instant.now(), "conversations", conversations,
                "memories", memoryDao.selectAllExportMemories(email));
    }

    public Member getMember(String email){
        return memberDao.selectActiveMemberByEmail(email);
    }
    public synchronized boolean withdraw(String email) {
        // 로그인·토큰 갱신과 같은 회원 잠금을 사용해 세션 폐기와의 경합을 막는다.
        boolean withdrawn = Boolean.TRUE.equals(tx.execute(status -> {
            if (authSessionDao.selectMemberEmailForUpdate(email) == null) return false;
            if (memberDao.deleteMember(email) != 1) return false;
            authSessionDao.deleteAllSessions(email);
            return true;
        }));
        if (!withdrawn) return false;
        resetTokens.entrySet().removeIf(entry -> entry.getValue().email().equals(email));
        recoveryTokens.entrySet().removeIf(entry -> entry.getValue().email().equals(email));
        return true;
    }
    public boolean updateProfile(Member member) {
        member.setName(member.getName().trim());
        member.setNationality(member.getNationality().trim());
        member.setPhone(member.getPhone().trim());
        return memberDao.updateProfile(member) == 1;
    }

    public boolean hasProfileImage(String email) {
        return memberDao.hasProfileImage(email);
    }

    public boolean isTwoFactorEnabled(String email) {
        return memberDao.isTwoFactorEnabled(email);
    }

    public boolean updateTwoFactor(String email, boolean enabled) {
        if (enabled && sender.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "이메일 발송 설정이 필요합니다.");
        }
        return memberDao.updateTwoFactorEnabled(email, enabled) == 1;
    }

    public Map<String, Object> getProfileImage(String email) {
        Map<String, Object> image = memberDao.selectProfileImage(email);
        if (image == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "프로필 이미지가 없습니다.");
        return image;
    }

    public void saveProfileImage(String email, MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > 2 * 1024 * 1024) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "2MB 이하의 이미지를 선택해 주세요.");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "이미지를 읽을 수 없습니다.", exception);
        }
        String format = null;
        if (bytes.length >= 8 && (bytes[0] & 0xff) == 0x89 && bytes[1] == 'P'
                && bytes[2] == 'N' && bytes[3] == 'G') format = "png";
        else if (bytes.length >= 3 && (bytes[0] & 0xff) == 0xff
                && (bytes[1] & 0xff) == 0xd8 && (bytes[2] & 0xff) == 0xff) format = "jpeg";
        if (format == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "PNG 또는 JPEG 이미지만 업로드할 수 있습니다.");
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (input == null) throw new IOException("Invalid image");
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IOException("Invalid image");
            ImageReader reader = readers.next();
            try {
                reader.setInput(input);
                if (!format.equals(reader.getFormatName().toLowerCase(Locale.ROOT))
                        || reader.getWidth(0) > 4096 || reader.getHeight(0) > 4096
                        || reader.getWidth(0) < 1 || reader.getHeight(0) < 1) {
                    throw new IOException("Unsupported image dimensions or format");
                }
                reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "올바른 이미지 파일을 선택해 주세요.", exception);
        }
        if (memberDao.updateProfileImage(email, format.equals("png") ? "image/png" : "image/jpeg", bytes) != 1) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다.");
        }
    }
    @Transactional
    public int signup(Member member) {
        if (memberDao.selectActiveMemberByEmail(member.getEmail()) != null) {
            throw new DuplicateKeyException("이미 가입된 이메일입니다.");
        }
        member.setPassword(passwordEncoder.encode(member.getPassword()));
        int inserted = memberDao.insertMember(member);
        if (inserted != 1) throw new IllegalStateException("Failed to create member");
        evermeSettingsService.createDefaultSettings(member.getEmail());
        return inserted;
    }

    private String digestResetToken(String token) {
        try { return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    // 계정 링크 메일의 공통 형식을 구성한다. 발송과 실패 처리는 호출부에서 유지한다.
    private SimpleMailMessage accountLinkMail(String email, String action, String introduction, String path, String token) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(sender);
        message.setTo(email);
        message.setSubject("[EVERME] " + action);
        message.setText(introduction + " 아래 링크를 열어 주세요. 링크는 15분 동안 유효합니다.\n\n"
                + baseUrl + path + "#" + token + "\n\n요청하지 않았다면 이 메일을 무시해 주세요.");
        return message;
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
        SimpleMailMessage message = accountLinkMail(email, "계정 복구", "계정 복구를 요청하셨다면", "/recover-account/confirm", token);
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
        if (memberDao.updateMemberActive(entry.email()) != 1) {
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
        SimpleMailMessage message = accountLinkMail(email, "비밀번호 재설정", "비밀번호 재설정을 요청하셨다면", "/reset-password/new", token);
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
        tx.executeWithoutResult(status -> {
            if (authSessionDao.selectMemberEmailForUpdate(entry.email()) == null
                    || memberDao.updatePassword(entry.email(), passwordEncoder.encode(password)) != 1) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "유효하지 않은 링크입니다.");
            }
            authSessionDao.deleteAllSessions(entry.email());
        });
        // DB 커밋 성공 후에만 일회용 링크를 소모한다.
        resetTokens.remove(key);
    }

    public String validateLoginCredentials(Member member) {
        if (member.getEmail() == null || member.getEmail().isBlank()
                || member.getPassword() == null || member.getPassword().isEmpty()) {
            return "wrongPassword";
        }
        Member db = memberDao.selectForLogin(member.getEmail());
        if (db == null || db.getPassword() == null) {
            return "wrongPassword";
        }
        boolean result = passwordEncoder.matches(member.getPassword(), db.getPassword());
        if(!result){
            return "wrongPassword";
        }
        if (!db.getIsActive()) return "withdrawn";
        return "success";
    }

    public boolean updateTwoFactor(Member member) {
        return updateTwoFactor(member.getEmail(), Boolean.TRUE.equals(member.getTwoFactorEnabled()));
    }

    public synchronized void resetPassword(String token, Member member) {
        resetPassword(token, member.getPassword());
    }
}
