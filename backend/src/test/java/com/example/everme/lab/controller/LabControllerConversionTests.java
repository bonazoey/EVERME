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
import com.example.everme.lab.dto.UserRequest;
import com.example.everme.lab.entity.Users;
import com.example.everme.lab.entity.Sessions;
import com.example.everme.lab.entity.SessionMessages;
import com.example.everme.lab.service.LabUserService;
import com.example.everme.lab.service.LabOwnerConversationService;
import com.example.everme.lab.service.LabUserService.UserCreation;
import com.fasterxml.jackson.databind.ObjectMapper;

class LabControllerConversionTests {
  private final LabUserService service = mock(LabUserService.class);
  private final LabOwnerConversationService conversations = mock(LabOwnerConversationService.class);
  private final LabUserController userController = new LabUserController(service);
  private final LabOwnerConversationController conversationController = new LabOwnerConversationController(conversations);

  @Test
  void controllerConvertsUserRequestAndEntityResponse() {
    AtomicReference<Users> input = new AtomicReference<>();
    when(service.createUser(any(Users.class), eq("설정"))).thenAnswer(call -> {
      Users user = call.getArgument(0);
      input.set(user);
      Users created = new Users();
      created.setId(1L);
      created.setName(user.getName());
      return new UserCreation(created, Map.of("inputTokens", 10));
    });
    var response = userController.create(new UserRequest("민서", "설정"));
    assertEquals("민서", input.get().getName());
    assertNull(input.get().getPersona());
    assertNull(input.get().getId());
    assertEquals("1", response.getId());
    assertEquals("민서", response.getName());
  }

  @Test
  void controllerConvertsMessageAndPreservesResponseJson() throws Exception {
    Map<String, Object> output = Map.of("id", 2L, "metrics", Map.of("inputTokens", 10));
    when(conversations.message(eq(1L), any(Sessions.class), any(SessionMessages.class)))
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
    var response = conversationController.message(1L, new OwnerMessageRequest(2L, "일상", "안녕"));
    assertEquals(json.readTree(json.writeValueAsString(output)),
        json.readTree(json.writeValueAsString(response)));
  }
}
