package com.example.everme.conversation.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.function.Consumer;
import java.util.concurrent.CancellationException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// JSON 응답의 assistant 문자열만 해석해 사용자에게 순차 전송한다.
public class AssistantTextStream {
    private static final Pattern ASSISTANT = Pattern.compile("\\\"assistant\\\"\\s*:\\s*\\\"");
    private final ObjectMapper json;
    private final Consumer<String> output;
    private final StringBuilder raw = new StringBuilder();
    private int emitted;

    public AssistantTextStream(ObjectMapper json, Consumer<String> output) {
        this.json = json;
        this.output = output;
    }

    public void accept(String chunk) {
        raw.append(chunk);
        Matcher match = ASSISTANT.matcher(raw);
        if (!match.find())
            return;
        int start = match.end();
        int end = start;
        while (end < raw.length()) {
            char value = raw.charAt(end);
            if (value == '"')
                break;
            if (value == '\\') {
                if (end + 1 >= raw.length())
                    break;
                if (raw.charAt(end + 1) == 'u') {
                    if (end + 6 > raw.length())
                        break;
                    end += 6;
                } else {
                    end += 2;
                }
            } else {
                end++;
            }
        }
        try {
            String decoded = json.readValue("\"" + raw.substring(start, end) + "\"", String.class);
            if (decoded.length() > emitted) {
                output.accept(decoded.substring(emitted));
                emitted = decoded.length();
            }
        } catch (CancellationException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new IllegalArgumentException("스트리밍 응답을 해석할 수 없습니다.", failure);
        }
    }
}
