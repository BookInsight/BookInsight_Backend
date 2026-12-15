package com.bookinsight;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class BookInsightApplication {
    public static void main(String[] args) {
        try (var context = SpringApplication.run(BookInsightApplication.class, args)) {
            // The catalog commands finish during startup and then release their resources.
        }
    }
}
