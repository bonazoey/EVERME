package com.example.everme.lab.ai;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

import org.springframework.ai.chat.prompt.ChatOptions;

import com.example.everme.lab.common.LabJson;

/** Request-local Responses options; never stores a viewer's conversation on a singleton. */
@Data
@NoArgsConstructor
public class LabResponsesOptions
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

  // ##### 생성자 #####
  public LabResponsesOptions(String model, String effort, List<Object> input, Map<String, Object> schema, List<Map<String, Object>> tools) {
    this.model = model;
    this.effort = effort;
    this.input = LabJson.copy(input);
    this.schema = LabJson.copy(schema);
    this.tools = tools.stream().<Map<String, Object>>map(LabJson::copy).toList();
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
    return (T) new LabResponsesOptions(model, effort, input, schema, tools);
  }
}
