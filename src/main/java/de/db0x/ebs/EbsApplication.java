package de.db0x.ebs;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class EbsApplication {

	public static void main(String[] args) {
		SpringApplication.run(EbsApplication.class, args);
	}

}
