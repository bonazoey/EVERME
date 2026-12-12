// AI가 읽을 필요가 없습니다. 사용하지 않는 보관용 코드입니다(README.md 참고).
package com.example.everme.conversation.support;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.everme.conversation.prompt.OwnerPrompts;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

// Realtime WebSocket 이벤트를 받아 PCM을 모으고, 전사가 원문과 일치할 때만 WAV로 완료한다.
// 연결 하나를 여러 작업이 순서대로 재사용하므로 작업별 상태는 start·clearJob에서 초기화한다.
public class AudioListener implements WebSocket.Listener {
    // 필드
    private final ObjectMapper json;
    private final String voice;
    // 지금 처리 중인 작업과 읽을 원문
    private AudioJob job;
    private String answer;
    // 조각난 이벤트 텍스트·누적 PCM·음성 전사
    private final StringBuilder incoming = new StringBuilder();
    private final ByteArrayOutputStream pcm = new ByteArrayOutputStream();
    private String transcript = "";
    // 음성에서 소리대로 읽혀 전사 표기가 달라질 수 있는 숫자·영문 덩어리
    private static final Pattern SPELLED_OUT = Pattern.compile("[0-9a-z]+");
    private volatile WebSocket socket;
    private volatile boolean closed;
    // 유휴 목록에 돌려놓을 때마다 증가한다. 그사이 재사용된 연결을 유휴 만료 타이머가 닫지 않게 한다.
    private long idleVersion;
    private final long openedAt = System.nanoTime();
    // session.updated를 받으면 완료된다.
    private final CompletableFuture<Void> ready = new CompletableFuture<>();

    // 생성자
    public AudioListener(ObjectMapper json, String voice) {
        this.json = json;
        this.voice = voice;
    }

    // 연결된 소켓. 아직 열리기 전이면 null이다.
    public WebSocket getSocket() {
        return socket;
    }

    // 목소리·PCM 형식 설정이 끝났음을 알리는 결과
    public CompletableFuture<Void> getReady() {
        return ready;
    }

    // 유휴 목록에 돌려놓으며 버전을 올리고 새 버전을 반환한다. OwnerAudioService 잠금 안에서 호출한다.
    public long markIdle() {
        return ++idleVersion;
    }

    // 마지막으로 유휴 목록에 돌려놓은 버전. OwnerAudioService 잠금 안에서 호출한다.
    public long getIdleVersion() {
        return idleVersion;
    }

    // 열린 지 10분 이내이고 입출력이 모두 열려 있는 연결만 재사용한다.
    public synchronized boolean usable() {
        return !closed && System.nanoTime() - openedAt < Duration.ofMinutes(10).toNanos()
                && socket != null && !socket.isInputClosed() && !socket.isOutputClosed();
    }

    // 유휴 목록에 돌려놓기 전에 이전 작업의 상태를 비운다.
    public synchronized void clearJob() {
        job = null;
        answer = null;
        pcm.reset();
        transcript = "";
    }

    // 연결을 사용할 수 없게 표시하고 대기 중인 준비·작업을 실패로 끝낸다.
    public synchronized void fail(Throwable failure) {
        closed = true;
        ready.completeExceptionally(failure);
        if (job != null) {
            job.getCompleted().completeExceptionally(failure);
        }
    }

    // 연결을 닫는다. 소켓이 아직 열리기 전이면 onOpen에서 닫는다.
    public synchronized void close() {
        closed = true;
        if (socket != null) {
            socket.abort();
        }
    }

    // 새 작업을 연결하고 대화 기록 없이 원문을 그대로 읽도록 음성 응답을 요청한다.
    public synchronized void start(AudioJob next, String text) {
        job = next;
        answer = text;
        pcm.reset();
        transcript = "";
        if (!usable() || job.getCancelled().get()) {
            job.getCompleted().cancel(false);
            return;
        }
        try {
            socket.sendText(json.writeValueAsString(Map.of("type", "response.create", "response",
                    Map.of("conversation", "none", "output_modalities", List.of("audio"),
                            "instructions", OwnerPrompts.VOICE_OUTPUT_PROMPT,
                            "input", List.of(Map.of("type", "message", "role", "user", "content",
                                    List.of(Map.of("type", "input_text", "text", answer))))))), true)
                    .whenComplete((ignored, failure) -> {
                        if (failure != null) {
                            fail(failure);
                        }
                    });
        } catch (IOException failure) {
            fail(failure);
        }
    }

    // 연결되면 목소리·PCM 형식을 설정한다. session.updated를 받으면 준비 완료다.
    @Override
    public void onOpen(WebSocket socket) {
        this.socket = socket;
        if (closed) {
            socket.abort();
            return;
        }
        socket.request(1);
        try {
            socket.sendText(json.writeValueAsString(Map.of("type", "session.update", "session",
                    Map.of("type", "realtime", "audio", Map.of("output", Map.of("voice", voice,
                            "format", Map.of("type", "audio/pcm", "rate", 24000)))))), true)
                    .whenComplete((ignored, failure) -> {
                        if (failure != null) {
                            fail(failure);
                        }
                    });
        } catch (IOException failure) {
            fail(failure);
        }
    }

    // 조각난 이벤트를 모아 처리한다. 오디오 조각은 누적하고 response.done에서 전사를 원문과 비교한다.
    @Override
    public synchronized CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
        if (closed) {
            return CompletableFuture.completedFuture(null);
        }
        incoming.append(data);
        if (last) {
            try {
                handleEvent(socket, json.readTree(incoming.toString()));
            } catch (Exception failure) {
                fail(failure);
            } finally {
                incoming.setLength(0);
            }
        }
        socket.request(1);
        return CompletableFuture.completedFuture(null);
    }

    // 서버가 연결을 닫거나 오류가 나면 진행 중인 작업을 실패로 끝낸다.
    @Override
    public CompletionStage<?> onClose(WebSocket socket, int status, String reason) {
        fail(new IllegalStateException("음성 연결이 종료됐습니다."));
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public void onError(WebSocket socket, Throwable failure) {
        fail(failure);
    }

    // 완성된 이벤트 하나를 처리한다. onText의 잠금 안에서 호출한다.
    private void handleEvent(WebSocket socket, JsonNode event) {
        String type = event.path("type").asText();
        if ("session.updated".equals(type)) {
            ready.complete(null);
        } else if ("error".equals(type)) {
            fail(new IllegalStateException("음성 API 오류"));
        } else if (job == null || job.getCancelled().get()) {
            // 유휴 세션 이벤트는 다음 구간에 포함하지 않는다.
        } else if ("response.output_audio.delta".equals(type)) {
            pcm.writeBytes(Base64.getDecoder().decode(event.path("delta").asText()));
            if (pcm.size() > 20_000_000) {
                job.getCompleted().completeExceptionally(new IllegalStateException("음성 응답이 너무 깁니다."));
                socket.abort();
            }
        } else if ("response.output_audio_transcript.done".equals(type)) {
            transcript = event.path("transcript").asText();
        } else if ("response.done".equals(type)) {
            StringBuilder finalTranscript = new StringBuilder();
            for (JsonNode item : event.path("response").path("output")) {
                for (JsonNode content : item.path("content")) {
                    if (content.hasNonNull("transcript")) {
                        finalTranscript.append(content.path("transcript").asText());
                    }
                }
            }
            if (!finalTranscript.isEmpty()) {
                transcript = finalTranscript.toString();
            }
            if (!"completed".equals(event.path("response").path("status").asText()) || pcm.size() == 0) {
                job.getCompleted().completeExceptionally(new IllegalStateException("음성 응답이 완료되지 않았습니다."));
            } else if (transcript.isBlank() || !matchesAnswer(answer, transcript)) {
                // 표기 차이를 넘어 음성 모델이 문장을 바꾸거나 덧붙인 경우 해당 PCM을 전달하지 않는다.
                job.getCompleted().completeExceptionally(new TranscriptMismatchException());
            } else {
                job.getCompleted().complete(wav(pcm.toByteArray()));
            }
        }
    }

    // 전사가 원문과 같은 내용인지 판단한다. 기본으로 10%(최소 1자)까지 다른 글자를 허용하고,
    // 숫자·영문은 소리대로 적히면 길이가 바뀌므로 덩어리마다 (길이 + 2)자를 더 허용한다.
    // 이보다 많이 다르면 문장을 바꾸거나 덧붙인 것으로 본다.
    public static boolean matchesAnswer(String answer, String transcript) {
        String expected = normalizeTranscript(answer);
        String actual = normalizeTranscript(transcript);
        int allowed = Math.max(1, Math.max(expected.length(), actual.length()) / 10);
        Matcher spelled = SPELLED_OUT.matcher(expected);
        while (spelled.find()) {
            allowed += spelled.group().length() + 2;
        }
        if (Math.abs(expected.length() - actual.length()) > allowed) {
            return false;
        }
        return editDistance(expected, actual) <= allowed;
    }

    // 대소문자·문장부호·기호(이모지·~ 등)·공백을 지워 표기 차이를 비교에서 뺀다. %는 읽는 소리인 퍼센트로 맞춘다.
    private static String normalizeTranscript(String text) {
        return Normalizer
                .normalize(text, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT)
                .replace("%", "퍼센트")
                .replaceAll("[\\p{P}\\p{S}\\p{Z}\\s]", "");
    }

    // 두 문자열의 글자 편집거리(삽입·삭제·교체 횟수)를 두 줄 배열로 계산한다.
    private static int editDistance(String left, String right) {
        int[] previous = new int[right.length() + 1];
        int[] current = new int[right.length() + 1];
        for (int j = 0; j <= right.length(); j++) {
            previous[j] = j;
        }
        for (int i = 1; i <= left.length(); i++) {
            current[0] = i;
            for (int j = 1; j <= right.length(); j++) {
                int replace = previous[j - 1] + (left.charAt(i - 1) == right.charAt(j - 1) ? 0 : 1);
                current[j] = Math.min(replace, Math.min(previous[j], current[j - 1]) + 1);
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[right.length()];
    }

    // 24kHz·16bit·모노 PCM에 44바이트 WAV 헤더를 붙인다.
    private byte[] wav(byte[] pcm) {
        ByteBuffer header = ByteBuffer.allocate(44 + pcm.length).order(ByteOrder.LITTLE_ENDIAN);
        header.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        header.putInt(36 + pcm.length);
        header.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII));
        header.putInt(16).putShort((short) 1).putShort((short) 1);
        header.putInt(24000).putInt(48000).putShort((short) 2).putShort((short) 16);
        header.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(pcm.length).put(pcm);
        return header.array();
    }
}
