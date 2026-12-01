package com.example.everme.controller;

import com.example.everme.service.JwtService;
import com.example.everme.service.ProfileService;
import com.example.everme.entity.ProfileEmotion;
import com.example.everme.support.Catalog;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ProfileDomainApiTests {
  @Test
  void returnsTwentyRealTraitScoresIncludingUnknownWithoutInventingMidpoint() throws Exception {
    JwtService jwt = mock(JwtService.class);
    ProfileService profiles = mock(ProfileService.class);
    when(jwt.getEmail("Bearer test")).thenReturn("owner");
    ProfileEmotion row = new ProfileEmotion();
    row.setUncertaintyAnxiety(BigDecimal.ZERO);
    row.setThreatFear(BigDecimal.valueOf(25));
    row.setBlockedFrustration(BigDecimal.valueOf(50));
    row.setInjusticeAnger(BigDecimal.valueOf(75));
    row.setLossSadness(BigDecimal.valueOf(100));
    when(profiles.domainProfile("owner", "emotion")).thenReturn(row);
    var mvc = MockMvcBuilders.standaloneSetup(new ProfileController(jwt, profiles, Catalog.load(new ObjectMapper())))
        .setControllerAdvice(new ApiErrorHandler()).build();
    mvc.perform(get("/api/profile/domains/emotion").header("Authorization", "Bearer test").param("email", "other"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.domain").value("emotion"))
        .andExpect(jsonPath("$.elements.length()").value(20))
        .andExpect(jsonPath("$.elements[0].score").value(0))
        .andExpect(jsonPath("$.elements[1].score").value(25))
        .andExpect(jsonPath("$.elements[2].score").value(50))
        .andExpect(jsonPath("$.elements[3].score").value(75))
        .andExpect(jsonPath("$.elements[4].score").value(100))
        .andExpect(jsonPath("$.elements[5].score").isEmpty());
    verify(profiles).domainProfile("owner", "emotion");
    mvc.perform(get("/api/profile/domains/unknown").header("Authorization", "Bearer test"))
        .andExpect(status().isBadRequest());
    mvc.perform(get("/api/profile/domains/emotion")).andExpect(status().isUnauthorized());
    when(profiles.domainProfile("owner", "emotion")).thenReturn(null);
    mvc.perform(get("/api/profile/domains/emotion").header("Authorization", "Bearer test"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.elements.length()").value(20))
        .andExpect(jsonPath("$.elements[0].score").isEmpty());
  }
}
