package com.deploylens;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@Import(TestDatabase.class)
@SpringBootTest
class DeploylensApplicationTests {

	@Test
	void contextLoads() {
	}

}
