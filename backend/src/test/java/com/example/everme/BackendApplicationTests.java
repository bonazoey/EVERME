package com.example.everme;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = "knowledge.index.enabled=false")
class BackendApplicationTests {

	@Test
	void contextLoads() {
	}

}
