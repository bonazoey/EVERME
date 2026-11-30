package com.example.everme.lab.service;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.example.everme.lab.ai.LabCloneTools;
import com.example.everme.lab.config.LabAiConfiguration;
import com.example.everme.lab.config.LabConfiguration;
import com.example.everme.lab.controller.LabMemberController;
import com.example.everme.lab.controller.LabOwnerConversationController;
import com.example.everme.lab.controller.LabCloneConversationController;
import com.example.everme.lab.controller.LabAnalysisController;
import com.example.everme.lab.controller.LabProfileController;
import com.example.everme.lab.controller.LabRunController;
import com.example.everme.lab.controller.LabExperimentController;
import com.example.everme.lab.controller.LabPageController;

class LabIsolationTests {
  @Test
  void pagesAreNotBeansOutsideLabProfile() {
    new ApplicationContextRunner()
        .withUserConfiguration(
            LabPageController.class,
            LabMemberController.class,
            LabOwnerConversationController.class,
            LabCloneConversationController.class,
            LabAnalysisController.class,
            LabProfileController.class,
            LabRunController.class,
            LabExperimentController.class,
            LabConfiguration.class,
            LabRunService.class,
            LabAiConfiguration.class,
            LabCloneTools.class)
        .run(
            context -> {
              assertFalse(context.containsBean("labPageController"));
              assertFalse(context.containsBean("labUserController"));
              assertFalse(context.containsBean("labOwnerConversationController"));
              assertFalse(context.containsBean("labCloneConversationController"));
              assertFalse(context.containsBean("labAnalysisController"));
              assertFalse(context.containsBean("labProfileController"));
              assertFalse(context.containsBean("labRunController"));
              assertFalse(context.containsBean("labExperimentController"));
              assertFalse(context.containsBean("labConfiguration"));
              assertFalse(context.containsBean("labRunService"));
              assertFalse(context.containsBean("labAiConfiguration"));
              assertFalse(context.containsBean("labCloneTools"));
            });
  }
}
