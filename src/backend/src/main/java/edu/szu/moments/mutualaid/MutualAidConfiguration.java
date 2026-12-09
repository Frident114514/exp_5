package edu.szu.moments.mutualaid;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@Configuration(proxyBeanMethods = false)
@EnableJpaRepositories(basePackageClasses = HelpRequestRepository.class)
class MutualAidConfiguration {
    @Bean
    Clock mutualAidClock() { return Clock.systemUTC(); }
}
