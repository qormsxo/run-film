package dev.runfilm;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class RunFilmApplication {

	public static void main(String[] args) {
		SpringApplication.run(RunFilmApplication.class, args);
	}

}
