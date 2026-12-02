package dev.runfilm;

import org.springframework.boot.SpringApplication;

public class TestRunFilmApplication {

	public static void main(String[] args) {
		SpringApplication.from(RunFilmApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
