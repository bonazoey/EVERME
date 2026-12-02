package com.example.everme.conf;

import java.net.Inet4Address;
import java.net.NetworkInterface;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.context.support.TestPropertySourceUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class MobileCorsConfigTests {
    @Test
    void localDevelopmentAllowsCurrentPcAndRejectsOtherOrigins() throws Exception {
        String localOrigin = null;
        var interfaces = NetworkInterface.getNetworkInterfaces();
        while (interfaces.hasMoreElements()) {
            var network = interfaces.nextElement();
            if (!network.isUp() || network.isLoopback()) continue;
            var addresses = network.getInetAddresses();
            while (addresses.hasMoreElements()) {
                var address = addresses.nextElement();
                if (address instanceof Inet4Address && address.isSiteLocalAddress()) {
                    localOrigin = "http://" + address.getHostAddress() + ":3000";
                }
            }
        }
        assumeTrue(localOrigin != null, "로컬 네트워크 주소가 필요합니다.");
        try (var context = context("http://localhost:3000", "")) {
            var mvc = MockMvcBuilders.webAppContextSetup(context).build();
            mvc.perform(post("/api/test").header("Origin", localOrigin)).andExpect(status().isOk());
            mvc.perform(post("/api/test").header("Origin", "http://localhost:3000")).andExpect(status().isOk());
            mvc.perform(post("/api/test").header("Origin", "https://untrusted.example")).andExpect(status().isForbidden());
            mvc.perform(post("/api/test").header("Origin", localOrigin.replace(":3000", ":3001"))).andExpect(status().isForbidden());
        }
    }

    @Test
    void deployedFrontendOnlyAllowsConfiguredOrigins() throws Exception {
        try (var context = context("https://everme.example", "https://preview.example")) {
            var mvc = MockMvcBuilders.webAppContextSetup(context).build();
            mvc.perform(post("/api/test").header("Origin", "https://everme.example")).andExpect(status().isOk());
            mvc.perform(post("/api/test").header("Origin", "https://preview.example")).andExpect(status().isOk());
            mvc.perform(post("/api/test").header("Origin", "http://localhost:3000")).andExpect(status().isForbidden());
        }
    }

    private AnnotationConfigWebApplicationContext context(String frontend, String additional) {
        var context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        TestPropertySourceUtils.addInlinedPropertiesToEnvironment(context,
                "app.frontend-url=" + frontend, "app.cors.additional-origins=" + additional);
        context.register(WebConfig.class, CorsConfig.class, TestController.class);
        context.refresh();
        return context;
    }

    @Configuration
    @EnableWebMvc
    static class WebConfig {}

    @RestController
    static class TestController {
        @PostMapping("/api/test")
        String test() { return "ok"; }
    }
}
