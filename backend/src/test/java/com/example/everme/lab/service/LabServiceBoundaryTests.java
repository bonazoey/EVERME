package com.example.everme.lab.service;

import com.example.everme.lab.support.LabPipeline;
import com.example.everme.lab.support.LabMessageWriter;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.stereotype.Service;

class LabServiceBoundaryTests {
  private static final Set<Class<?>> COMPONENTS = Set.of(
      LabMemberService.class, LabOwnerConversationService.class, LabCloneConversationService.class,
      LabAnalysisService.class, LabProfileService.class, LabContextService.class,
      LabMemoryService.class, LabRunService.class, LabExperimentService.class,
      LabPipeline.class, LabMessageWriter.class,
      com.example.everme.lab.ai.LabCloneTools.class);

  // 서비스 필드를 외부에 노출하지 않고 의존 관계가 한 방향을 유지하는지 확인한다.
  @Test
  void dependenciesArePrivateAndAcyclic() {
    for (Class<?> component : COMPONENTS) {
      for (Field field : component.getDeclaredFields()) {
        if (!Modifier.isStatic(field.getModifiers())) {
          assertTrue(Modifier.isPrivate(field.getModifiers()), component.getSimpleName() + "." + field.getName());
        }
      }
      visit(component, new HashSet<>());
    }
  }

  // 내부 작업자와 공통 원문 작성기를 별도 업무 서비스로 늘리지 않는다.
  @Test
  void hasNineBusinessServicesAndInternalCollaborators() {
    assertTrue(COMPONENTS.stream().filter(c -> c.isAnnotationPresent(Service.class)).count() == 9);
    assertFalse(LabPipeline.class.isAnnotationPresent(Service.class));
    assertFalse(LabMessageWriter.class.isAnnotationPresent(Service.class));
  }

  private void visit(Class<?> component, Set<Class<?>> path) {
    assertTrue(path.add(component), "순환 의존: " + component.getSimpleName());
    for (Field field : component.getDeclaredFields()) {
      if (COMPONENTS.contains(field.getType())) {
        visit(field.getType(), new HashSet<>(path));
      }
    }
  }
}
