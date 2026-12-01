package com.opspilot.intelligence;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration
class IntelligenceConfiguration {
    @Bean
    ThreadPoolTaskScheduler intelligenceScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("opspilot-intelligence-");
        return scheduler;
    }
}
