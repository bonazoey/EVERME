package com.example.everme.lab.service;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.example.everme.lab.ai.LabCloneTools;
import com.example.everme.lab.config.LabAiConfiguration;
import com.example.everme.lab.config.LabConfiguration;
import com.example.everme.lab.controller.LabController;
import com.example.everme.lab.controller.LabPageController;

class LabIsolationTests {
  @Test
  void pagesAreNotBeansOutsideLabProfile() {
    new ApplicationContextRunner()
        .withUserConfiguration(
            LabPageController.class,
            LabController.class,
            LabConfiguration.class,
            LabRunService.class,
            LabAiConfiguration.class,
            LabCloneTools.class)
        .run(
            context -> {
              assertFalse(context.containsBean("labPageController"));
              assertFalse(context.containsBean("labController"));
              assertFalse(context.containsBean("labConfiguration"));
              assertFalse(context.containsBean("labRunService"));
              assertFalse(context.containsBean("labAiConfiguration"));
              assertFalse(context.containsBean("labCloneTools"));
            });
  }
}
