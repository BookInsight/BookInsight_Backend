package com.bookinsight;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.core.env.Profiles;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class BookInsightApplication {
    public static void main(String[] args) {
        var context = SpringApplication.run(BookInsightApplication.class, args);
        if (!(context instanceof WebServerApplicationContext)
                && !context.getEnvironment().acceptsProfiles(Profiles.of("recommendation-worker"))) {
            context.close();
        }
    }
}
