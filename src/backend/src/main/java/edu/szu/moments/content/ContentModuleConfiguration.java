package edu.szu.moments.content;

import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.context.annotation.Bean;
import java.time.Clock;

@Configuration(proxyBeanMethods = false)
@ComponentScan(basePackageClasses = ContentModuleConfiguration.class)
@EntityScan(basePackageClasses = SensitiveWordEntity.class)
@EnableJpaRepositories(basePackageClasses = SensitiveWordRepository.class)
public class ContentModuleConfiguration {
    @Bean
    Clock contentClock() { return Clock.systemUTC(); }
}
