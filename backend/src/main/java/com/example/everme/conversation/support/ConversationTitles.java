package com.example.everme.conversation.support;

import com.example.everme.ai.Ai;
import com.example.everme.ai.AiSchemas;
import com.example.everme.common.JsonUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

// 첫 3쌍의 제목 입력과 모델 응답 해석을 공유한다. 검증·저장·실패 정책은 호출자가 결정한다.
@Component
public class ConversationTitles {
    private final Ai ai;
    private final AiSchemas schemas;

    public ConversationTitles(Ai ai, AiSchemas schemas) {
        this.ai = ai;
        this.schemas = schemas;
    }

    public String generateTitle(String prompt, List<Map<String, Object>> stored, List<Object> added) {
        List<Object> turns = new ArrayList<>();
        for (Map<String, Object> pair : stored) {
            if (turns.size() == 3) break;
            turns.add(Map.of("user", JsonUtils.text(pair.get("user_text")),
                    "assistant", JsonUtils.text(pair.get("assistant_text"))));
        }
        for (Object pair : added) {
            if (turns.size() == 3) break;
            turns.add(pair);
        }
        if (turns.size() < 3) throw new IllegalArgumentException("제목 생성에는 대화 3쌍이 필요합니다.");
        Ai.Result result = ai.structured("summary", prompt, Map.of("turns", turns),
                schemas.object(Map.of("topic", schemas.string())));
        return JsonUtils.text(result.data().get("topic")).strip();
    }
}
