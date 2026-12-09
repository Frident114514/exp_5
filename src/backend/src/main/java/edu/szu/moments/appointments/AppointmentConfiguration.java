package edu.szu.moments.appointments;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@Configuration(proxyBeanMethods = false)
@EnableJpaRepositories(basePackageClasses = AppointmentRepository.class)
class AppointmentConfiguration {
    @Bean
    Clock appointmentClock() { return Clock.systemUTC(); }
}
