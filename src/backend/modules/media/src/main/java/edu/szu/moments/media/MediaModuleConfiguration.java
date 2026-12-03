package edu.szu.moments.media;

import java.time.Clock;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@ComponentScan(basePackageClasses = MediaModuleConfiguration.class)
@EntityScan(basePackageClasses = MediaEntity.class)
@EnableJpaRepositories(basePackageClasses = MediaRepository.class)
@EnableConfigurationProperties(MediaProperties.class)
public class MediaModuleConfiguration {
    @Bean
    @ConditionalOnMissingBean(name = "mediaClock")
    Clock mediaClock() {
        return Clock.systemUTC();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(name = "moments.media.cleanup-enabled", havingValue = "true", matchIfMissing = true)
    static class MediaSchedulingConfiguration {}
}
