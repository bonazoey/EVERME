package com.example.everme.lab.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.example.everme.lab.dto.OwnerMessageRequest;
import com.example.everme.lab.dto.MemberRequest;
import com.example.everme.entity.Member;
import com.example.everme.lab.entity.Sessions;
import com.example.everme.lab.entity.SessionMessages;
import com.example.everme.lab.service.LabMemberService;
import com.example.everme.lab.service.LabOwnerConversationService;
import com.example.everme.lab.service.LabMemberService.MemberCreation;
import com.fasterxml.jackson.databind.ObjectMapper;

class LabControllerConversionTests {
  private final LabMemberService service = mock(LabMemberService.class);
  private final LabOwnerConversationService conversations = mock(LabOwnerConversationService.class);
  private final LabMemberController userController = new LabMemberController(service);
  private final LabOwnerConversationController conversationController = new LabOwnerConversationController(conversations);

  @Test
  void controllerConvertsUserRequestAndEntityResponse() {
    AtomicReference<Member> input = new AtomicReference<>();
    when(service.createMember(any(Member.class), eq("설정"))).thenAnswer(call -> {
      Member user = call.getArgument(0);
      input.set(user);
      Member created = new Member();
      created.setEmail("member@example.test");
      created.setName(user.getName());
      return new MemberCreation(created, Map.of("inputTokens", 10));
    });
    var response = userController.create(new MemberRequest("member@example.test", "민서", "설정"));
    assertEquals("민서", input.get().getName());
    assertNull(input.get().getPersona());
    assertEquals("member@example.test", input.get().getEmail());
    assertEquals("member@example.test", response.getEmail());
    assertEquals("민서", response.getName());
  }

  @Test
  void controllerConvertsMessageAndPreservesResponseJson() throws Exception {
    Map<String, Object> output = Map.of("id", 2L, "metrics", Map.of("inputTokens", 10));
    when(conversations.message(eq("member@example.test"), any(Sessions.class), any(SessionMessages.class)))
        .thenAnswer(call -> {
          Sessions session = call.getArgument(1);
          SessionMessages message = call.getArgument(2);
          assertEquals(2L, session.getSessionId());
          assertEquals("일상", session.getTopic());
          assertEquals("안녕", message.getUserText());
          assertNull(message.getStatus());
          return output;
        });
    ObjectMapper json = new ObjectMapper();
    var response = conversationController.message("member@example.test", new OwnerMessageRequest(2L, "일상", "안녕"));
    assertEquals(json.readTree(json.writeValueAsString(output)),
        json.readTree(json.writeValueAsString(response)));
  }
}
