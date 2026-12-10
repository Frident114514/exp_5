package edu.szu.moments.interaction;

import java.time.Clock;

import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ComponentScan(basePackageClasses = InteractionModuleConfiguration.class)
@EntityScan(basePackageClasses = RatingEntity.class)
@EnableJpaRepositories(basePackageClasses = RatingRepository.class)
public class InteractionModuleConfiguration {
    @Bean
    Clock interactionClock() {
        return Clock.systemUTC();
    }
}
