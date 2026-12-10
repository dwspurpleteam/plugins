package ru.itmo.plugins.quiz;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import ru.itmo.plugins.quiz.configuration.QuizProperties;

@SpringBootApplication
@EnableConfigurationProperties(QuizProperties.class)
public class PluginQuizApplication {
    public static void main(String[] args) {
        SpringApplication.run(PluginQuizApplication.class, args);
    }
}
