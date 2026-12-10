package com.example.everme.conf;

import java.util.Enumeration;

import java.net.InetAddress;

import java.net.Inet4Address;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.URI;
import java.util.LinkedHashSet;
import java.util.Set;

import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

// 스프링이 이 클래스를 설정 클래스로 인식하도록 지정합니다.
@Configuration
// WebMvcConfigurer를 구현하여 Spring MVC의 CORS 설정을 추가합니다.
public class CorsConfig implements WebMvcConfigurer {
    @Value("${app.frontend-url:http://localhost:3000}")
    private String frontendUrl;

    @Value("${app.cors.additional-origins:}")
    private String additionalOrigins;

    // 허용한 프런트엔드 주소에서 쿠키·인증 정보를 포함해 API를 호출할 수 있게 한다.
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        // 모든 요청 경로에 CORS 규칙을 적용합니다.
        registry.addMapping("/**")
                // 로컬 프런트엔드 개발 서버의 출처를 허용합니다.
                .allowedOrigins(allowedOrigins())
                .allowCredentials(true)
                // 교차 출처 요청에서 사용할 수 있는 HTTP 메서드를 지정합니다.
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                // Content-Type, Authorization 등 모든 요청 헤더를 허용합니다.
                .allowedHeaders("*")
                // 브라우저가 사전 요청(OPTIONS)의 허용 결과를 캐시할 시간을 초 단위로 지정합니다.
                .maxAge(3600);
    }

    // 설정된 허용 주소를 모은다. localhost 개발 설정일 때만 현재 PC의 내부 IPv4 주소도 추가한다.
    private String[] allowedOrigins() {
        Set<String> origins = new LinkedHashSet<>();
        origins.add(frontendUrl);
        for (String origin : additionalOrigins.split(",")) {
            if (!origin.isBlank()) origins.add(origin.trim());
        }

        // localhost 개발 설정에서만 현재 PC의 IPv4 주소를 같은 포트로 허용한다.
        URI frontend = URI.create(frontendUrl);
        if ("localhost".equals(frontend.getHost()) || "127.0.0.1".equals(frontend.getHost())) {
            try {
                Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
                while (interfaces.hasMoreElements()) {
                    NetworkInterface network = interfaces.nextElement();
                    if (!network.isUp() || network.isLoopback()) continue;
                    Enumeration<InetAddress> addresses = network.getInetAddresses();
                    while (addresses.hasMoreElements()) {
                        InetAddress address = addresses.nextElement();
                        if (address instanceof Inet4Address && address.isSiteLocalAddress()) {
                            String port = frontend.getPort() == -1 ? "" : ":" + frontend.getPort();
                            origins.add(frontend.getScheme() + "://" + address.getHostAddress() + port);
                        }
                    }
                }
            } catch (SocketException exception) {
                throw new IllegalStateException("개발용 CORS 주소를 확인하지 못했습니다.", exception);
            }
        }
        return origins.toArray(String[]::new);
    }
}
