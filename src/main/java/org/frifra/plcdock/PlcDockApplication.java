package org.frifra.plcdock;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class PlcDockApplication {
    public static void main(String[] args) {
        SpringApplication.run(PlcDockApplication.class, args);
    }
}
