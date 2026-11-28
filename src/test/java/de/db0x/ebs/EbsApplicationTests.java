package de.db0x.ebs;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

// Keeps the context test from leaving a database next to the sources - the
// default path is relative to the working directory.
@SpringBootTest(properties = "spring.datasource.url=jdbc:sqlite:target/ebs-test.db")
class EbsApplicationTests {

	@Test
	void contextLoads() {
	}

}
