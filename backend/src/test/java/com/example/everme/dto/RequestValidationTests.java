package com.example.everme.dto;

import com.example.everme.dto.member.LoginConfirmRequest;
import com.example.everme.dto.member.TwoFactorSettingsRequest;
import com.example.everme.dto.owner.ConversationListRequest;
import com.example.everme.dto.owner.MessageAudioRequest;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RequestValidationTests {
    @Test
    void validatesLoginCodeAndRequiredSettings() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            Validator validator = factory.getValidator();
            LoginConfirmRequest login = new LoginConfirmRequest();
            assertFalse(validator.validate(login).isEmpty());
            login.setChallenge("challenge");
            login.setCode("012345");
            assertTrue(validator.validate(login).isEmpty());
            login.setCode("12345a");
            assertFalse(validator.validate(login).isEmpty());

            TwoFactorSettingsRequest settings = new TwoFactorSettingsRequest();
            assertFalse(validator.validate(settings).isEmpty());
            settings.setEnabled(false);
            assertTrue(validator.validate(settings).isEmpty());
        }
    }

    @Test
    void preservesOptionalValuesAndChecksPaginationAndAudioBoundaries() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            Validator validator = factory.getValidator();
            ConversationListRequest list = new ConversationListRequest();
            assertTrue(validator.validate(list).isEmpty());
            list.setPage(null);
            list.setSize(null);
            assertTrue(validator.validate(list).isEmpty());
            assertEquals(0, list.getPage());
            assertEquals(20, list.getSize());
            list.setPage(-1);
            assertFalse(validator.validate(list).isEmpty());
            list.setPage(0);
            for (int size : new int[] {0, 101}) {
                list.setSize(size);
                assertFalse(validator.validate(list).isEmpty());
            }
            for (int size : new int[] {1, 100}) {
                list.setSize(size);
                assertTrue(validator.validate(list).isEmpty());
            }

            MessageAudioRequest audio = new MessageAudioRequest();
            assertTrue(validator.validate(audio).isEmpty());
            audio.setSegment(0);
            assertTrue(validator.validate(audio).isEmpty());
            audio.setSegment(-1);
            assertFalse(validator.validate(audio).isEmpty());
        }
    }
}
