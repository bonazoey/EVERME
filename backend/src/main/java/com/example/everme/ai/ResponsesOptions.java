package com.example.everme.ai;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

import org.springframework.ai.chat.prompt.ChatOptions;

import com.example.everme.common.JsonUtils;

// 요청별 Responses 옵션을 보관하며 대화 정보를 싱글턴에 저장하지 않는다.
@Data
@NoArgsConstructor
public class ResponsesOptions
    implements ChatOptions  {
  private String model;
  private String effort;
  private List<Object> input;
  private Map<String, Object> schema;
  private List<Map<String, Object>> tools;

  public String model() {
    return model;
  }

  public String effort() {
    return effort;
  }

  public List<Object> input() {
    return input;
  }

  public Map<String, Object> schema() {
    return schema;
  }

  public List<Map<String, Object>> tools() {
    return tools;
  }

  // 생성자
  public ResponsesOptions(String model, String effort, List<Object> input, Map<String, Object> schema, List<Map<String, Object>> tools) {
    this.model = model;
    this.effort = effort;
    this.input = JsonUtils.copy(input);
    this.schema = JsonUtils.copy(schema);
    this.tools = tools.stream().<Map<String, Object>>map(JsonUtils::copy).toList();
  }

  public String getModel() {
    return model;
  }

  public Double getFrequencyPenalty() {
    return null;
  }

  public Integer getMaxTokens() {
    return null;
  }

  public Double getPresencePenalty() {
    return null;
  }

  public List<String> getStopSequences() {
    return null;
  }

  public Double getTemperature() {
    return null;
  }

  public Integer getTopK() {
    return null;
  }

  public Double getTopP() {
    return null;
  }

  @SuppressWarnings("unchecked")
  public <T extends ChatOptions> T copy() {
    return (T) new ResponsesOptions(model, effort, input, schema, tools);
  }
}
