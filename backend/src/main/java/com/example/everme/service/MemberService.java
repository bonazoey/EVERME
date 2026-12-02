package com.example.everme.service;

import java.io.ByteArrayInputStream;
import java.util.Locale;

import com.example.everme.dto.member.ProfileRequest;
import java.security.NoSuchAlgorithmException;
import java.io.IOException;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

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

import com.example.everme.dao.MemberDao;
import com.example.everme.dao.MemoryDao;
import com.example.everme.dao.MessageDao;
import com.example.everme.dao.SessionDao;
import com.example.everme.entity.Member;

import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
public class MemberService {

    private final MemberDao memberDao;
    private final SessionDao sessionDao;
    private final MessageDao messageDao;
    private final MemoryDao memoryDao;
    private record Reset(String email, Instant expiresAt, Instant sentAt) {}
    private final Map<String, Reset> resetTokens = new HashMap<>();
    private final Map<String, Reset> recoveryTokens = new HashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final JavaMailSender mail;
    private final String sender;
    private final String baseUrl;

    public MemberService(MemberDao memberDao, @Nullable SessionDao sessionDao, @Nullable MessageDao messageDao,
            @Nullable MemoryDao memoryDao, JavaMailSender mail,
            @Value("${spring.mail.username:}") String sender,
            @Value("${app.frontend-url:http://localhost:3000}") String baseUrl) {
        this.memberDao = memberDao;
        this.sessionDao = sessionDao;
        this.messageDao = messageDao;
        this.memoryDao = memoryDao;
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
                "memories", memoryDao.selectExportMemories(email));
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

    public boolean hasProfileImage(String email) {
        return memberDao.hasProfileImage(email);
    }

    public boolean twoFactorEnabled(String email) {
        return memberDao.isTwoFactorEnabled(email);
    }

    public boolean updateTwoFactor(String email, boolean enabled) {
        if (enabled && sender.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "이메일 발송 설정이 필요합니다.");
        }
        return memberDao.updateTwoFactorEnabled(email, enabled) == 1;
    }

    public Map<String, Object> profileImage(String email) {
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
            var readers = ImageIO.getImageReaders(input);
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
