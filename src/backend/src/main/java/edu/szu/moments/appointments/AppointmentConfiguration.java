package edu.szu.moments.appointments;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableJpaRepositories(basePackageClasses = AppointmentRepository.class)
@EnableScheduling
class AppointmentConfiguration {
    @Bean
    Clock appointmentClock() { return Clock.systemUTC(); }
}
