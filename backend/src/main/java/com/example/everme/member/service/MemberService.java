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
import java.util.ArrayList;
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
import com.example.everme.member.dao.AuthSessionsDao;
import com.example.everme.conversation.dao.MemoryDao;
import com.example.everme.conversation.dao.SessionMessagesDao;
import com.example.everme.conversation.dao.SessionsDao;
import com.example.everme.member.support.MailLinkToken;
import com.example.everme.member.entity.Member;

import lombok.extern.slf4j.Slf4j;

// 회원 정보·프로필 이미지·탈퇴·로그인 확인과 비밀번호 재설정·계정 복구 링크 발송을 담당한다.
@Service
@Slf4j
public class MemberService {
    // 필드
    private final MemberDao memberDao;
    private final AuthSessionsDao authSessionsDao;
    // 데이터 내보내기용 DAO. 빈이 없는 환경에서는 null이며 내보내기만 막는다.
    private final SessionsDao sessionsDao;
    private final SessionMessagesDao sessionMessagesDao;
    private final MemoryDao memoryDao;
    private final EvermeSettingsService evermeSettingsService;
    private final TransactionTemplate tx;
    private final JavaMailSender mail;
    // 발신 메일 주소. 비어 있으면 재설정·복구 메일을 보내지 않는다.
    private final String sender;
    // 메일 링크에 넣는 프론트엔드 주소
    private final String baseUrl;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private final SecureRandom random = new SecureRandom();
    // 토큰 해시 → 비밀번호 재설정 링크 정보
    private final Map<String, MailLinkToken> resetTokens = new HashMap<>();
    // 토큰 해시 → 계정 복구 링크 정보
    private final Map<String, MailLinkToken> recoveryTokens = new HashMap<>();

    // 생성자
    public MemberService(MemberDao memberDao, EvermeSettingsService evermeSettingsService, @Nullable SessionsDao sessionsDao, @Nullable SessionMessagesDao sessionMessagesDao,
            @Nullable MemoryDao memoryDao, AuthSessionsDao authSessionsDao, TransactionTemplate tx, JavaMailSender mail,
            @Value("${spring.mail.username:}") String sender,
            @Value("${app.frontend-url:http://localhost:3000}") String baseUrl) {
        this.memberDao = memberDao;
        this.evermeSettingsService = evermeSettingsService;
        this.sessionsDao = sessionsDao;
        this.sessionMessagesDao = sessionMessagesDao;
        this.memoryDao = memoryDao;
        this.authSessionsDao = authSessionsDao;
        this.tx = tx;
        this.mail = mail;
        this.sender = sender;
        this.baseUrl = baseUrl.replaceAll("/+$", "");
    }

    // 회원의 대화방·메시지·기억을 내려받을 JSON 구조로 모은다.
    @Transactional(readOnly = true)
    public Map<String, Object> exportData(String email) {
        if (sessionsDao == null || sessionMessagesDao == null || memoryDao == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "내보내기 서비스를 사용할 수 없습니다.");
        }
        List<Map<String, Object>> conversations = new ArrayList<>();
        for (Map<String, Object> session : sessionsDao.selectAllOwnerSessions(email)) {
            Long id = ((Number) session.get("id")).longValue();
            List<Map<String, Object>> turns = new ArrayList<>();
            for (Map<String, Object> message : sessionMessagesDao.selectAllSessionMessages(id)) {
                Map<String, Object> turn = new LinkedHashMap<>();
                turn.put("id", message.get("id"));
                turn.put("createdAt", message.get("created_at"));
                turn.put("user", message.get("user_text"));
                turn.put("assistant", message.get("assistant_text"));
                turns.add(turn);
            }
            Map<String, Object> conversation = new LinkedHashMap<>();
            conversation.put("id", id);
            conversation.put("title", session.get("topic"));
            conversation.put("createdAt", session.get("created_at"));
            conversation.put("messages", turns);
            conversations.add(conversation);
        }
        return Map.of("formatVersion", 1, "exportedAt", Instant.now(), "conversations", conversations,
                "memories", memoryDao.selectAllExportMemories(email));
    }

    // 이메일로 회원을 조회한다. 없으면 null이다.
    public Member getMember(String email){
        return memberDao.selectActiveMemberByEmail(email);
    }

    // 회원을 비활성화하고 모든 로그인 세션과 발급된 메일 링크를 폐기한다.
    // 로그인·토큰 갱신과 같은 회원 잠금을 사용해 세션 폐기와의 경합을 막는다.
    public synchronized boolean withdraw(String email) {
        boolean withdrawn = Boolean.TRUE.equals(tx.execute(status -> {
            if (authSessionsDao.selectMemberEmailForUpdate(email) == null) return false;
            if (memberDao.deleteMember(email) != 1) return false;
            authSessionsDao.deleteAllSessions(email);
            return true;
        }));
        if (!withdrawn) return false;
        resetTokens.entrySet().removeIf(entry -> entry.getValue().getEmail().equals(email));
        recoveryTokens.entrySet().removeIf(entry -> entry.getValue().getEmail().equals(email));
        return true;
    }

    // 앞뒤 공백을 정리해 프로필을 수정한다. 대상 회원이 없으면 false다.
    public boolean updateProfile(Member member) {
        member.setName(member.getName().trim());
        member.setNationality(member.getNationality().trim());
        member.setPhone(member.getPhone().trim());
        return memberDao.updateProfile(member) == 1;
    }

    // 프로필 이미지를 등록했는지 확인한다.
    public boolean hasProfileImage(String email) {
        return memberDao.hasProfileImage(email);
    }

    // 2단계 인증을 켰는지 확인한다.
    public boolean isTwoFactorEnabled(String email) {
        return memberDao.isTwoFactorEnabled(email);
    }

    // 2단계 인증 사용 여부를 저장한다. 메일 발송 설정이 없으면 켤 수 없다.
    public boolean updateTwoFactor(String email, boolean enabled) {
        if (enabled && sender.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "이메일 발송 설정이 필요합니다.");
        }
        return memberDao.updateTwoFactorEnabled(email, enabled) == 1;
    }

    // 저장된 프로필 이미지 바이트와 Content-Type을 조회한다.
    public Map<String, Object> getProfileImage(String email) {
        Map<String, Object> image = memberDao.selectProfileImage(email);
        if (image == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "프로필 이미지가 없습니다.");
        return image;
    }

    // 2MB·4096px 이하 PNG/JPEG만 저장한다. 파일 시그니처와 실제 디코딩 결과를 함께 확인한다.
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

    // 비밀번호를 BCrypt로 바꿔 회원과 기본 설정을 함께 등록한다. 이미 가입된 이메일이면 거절한다.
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

    // 메일 링크 토큰은 원문 대신 SHA-256 해시로 보관한다.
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

    // 같은 이메일로 1분 안에 보낸 링크가 있으면 재발송하지 않는다.
    private boolean sentWithinMinute(Map<String, MailLinkToken> tokens, String email, Instant now) {
        for (MailLinkToken entry : tokens.values()) {
            if (entry.getEmail().equals(email) && entry.getSentAt().plusSeconds(60).isAfter(now)) return true;
        }
        return false;
    }

    // 탈퇴한 회원에게 15분간 유효한 계정 복구 링크를 보낸다. 탈퇴 회원이 아니면 false다.
    // 1분 안의 재요청·발송 실패·용량 초과는 메일 없이 성공으로 응답한다.
    public synchronized boolean requestAccountRecovery(String email) {
        email = email.trim();
        Instant now = Instant.now();
        recoveryTokens.entrySet().removeIf(entry -> !entry.getValue().getExpiresAt().isAfter(now));
        Member member = memberDao.selectForLogin(email);
        if (member == null || member.getIsActive()) return false;
        final String target = email;
        if (sentWithinMinute(recoveryTokens, email, now)) return true;
        if (recoveryTokens.size() >= 10000 || sender.isBlank()) {
            log.warn("Account recovery mail unavailable or capacity reached");
            return true;
        }
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        SimpleMailMessage message = accountLinkMail(email, "계정 복구", "계정 복구를 요청하셨다면", "/recover-account/confirm", token);
        try { mail.send(message); } catch (MailException e) { log.warn("Account recovery mail delivery failed", e); return true; }
        recoveryTokens.entrySet().removeIf(entry -> entry.getValue().getEmail().equals(target));
        recoveryTokens.put(digestResetToken(token), new MailLinkToken(email, now.plusSeconds(900), now));
        return true;
    }

    // 유효한 복구 링크로 회원을 다시 활성화하고 링크를 소모한다.
    public synchronized void recoverAccount(String token) {
        String key = digestResetToken(token);
        MailLinkToken entry = recoveryTokens.get(key);
        if (entry == null || !entry.getExpiresAt().isAfter(Instant.now())) {
            recoveryTokens.remove(key);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "복구 링크가 만료되었거나 유효하지 않습니다.");
        }
        if (memberDao.updateMemberActive(entry.getEmail()) != 1) {
            recoveryTokens.remove(key);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "복구 링크가 만료되었거나 유효하지 않습니다.");
        }
        recoveryTokens.remove(key);
    }

    // 가입된 회원에게 15분간 유효한 비밀번호 재설정 링크를 보낸다.
    // 가입 여부가 드러나지 않도록 어떤 경우에도 예외 없이 끝낸다.
    public synchronized void requestPasswordReset(String email) {
        email = email.trim();
        Instant now = Instant.now();
        resetTokens.entrySet().removeIf(e -> !e.getValue().getExpiresAt().isAfter(now));
        if (getMember(email) == null) return;
        final String target = email;
        if (sentWithinMinute(resetTokens, email, now)) return;
        if (resetTokens.size() >= 10000 || sender.isBlank()) { log.warn("Password reset mail unavailable or capacity reached"); return; }
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        SimpleMailMessage message = accountLinkMail(email, "비밀번호 재설정", "비밀번호 재설정을 요청하셨다면", "/reset-password/new", token);
        try { mail.send(message); } catch (MailException e) { log.warn("Password reset mail delivery failed", e); return; }
        resetTokens.entrySet().removeIf(e -> e.getValue().getEmail().equals(target));
        resetTokens.put(digestResetToken(token), new MailLinkToken(email, now.plusSeconds(900), now));
    }

    // 유효한 재설정 링크로 비밀번호를 바꾸고 기존 로그인 세션을 모두 종료한다.
    public synchronized void resetPassword(String token, String password) {
        String key = digestResetToken(token);
        MailLinkToken entry = resetTokens.get(key);
        if (entry == null || !entry.getExpiresAt().isAfter(Instant.now())) {
            resetTokens.remove(key);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "재설정 링크가 만료되었거나 유효하지 않습니다.");
        }
        tx.executeWithoutResult(status -> {
            if (authSessionsDao.selectMemberEmailForUpdate(entry.getEmail()) == null
                    || memberDao.updatePassword(entry.getEmail(), passwordEncoder.encode(password)) != 1) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "유효하지 않은 링크입니다.");
            }
            authSessionsDao.deleteAllSessions(entry.getEmail());
        });
        // DB 커밋 성공 후에만 일회용 링크를 소모한다.
        resetTokens.remove(key);
    }

    // 이메일·비밀번호의 빈 값은 LoginRequest·GoogleConnectionDeleteRequest(@NotBlank)와 인증 토큰에서 검증한다.
    public String validateLoginCredentials(Member member) {
        Member db = memberDao.selectForLogin(member.getEmail());
        // Google 전용 가입 회원은 비밀번호가 없다.
        if (db == null || db.getPassword() == null
                || !passwordEncoder.matches(member.getPassword(), db.getPassword())) {
            return "wrongPassword";
        }
        if (!db.getIsActive()) return "withdrawn";
        return "success";
    }

    // 컨트롤러가 만든 Member 엔티티로 2단계 인증 사용 여부를 저장한다.
    public boolean updateTwoFactor(Member member) {
        return updateTwoFactor(member.getEmail(), Boolean.TRUE.equals(member.getTwoFactorEnabled()));
    }

    // 컨트롤러가 만든 Member 엔티티의 새 비밀번호로 재설정한다.
    public synchronized void resetPassword(String token, Member member) {
        resetPassword(token, member.getPassword());
    }
}
