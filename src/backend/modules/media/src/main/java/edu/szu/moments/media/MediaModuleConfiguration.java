package edu.szu.moments.media;

import java.time.Clock;
import java.util.List;

import edu.szu.moments.media.search.CampusEntityCatalogPort;
import edu.szu.moments.media.search.SearchProperties;
import edu.szu.moments.media.search.SearchSensitiveWordPort;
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
@EnableConfigurationProperties({MediaProperties.class, SearchProperties.class})
public class MediaModuleConfiguration {
    @Bean
    @ConditionalOnMissingBean(name = "mediaClock")
    Clock mediaClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean(CampusEntityCatalogPort.class)
    CampusEntityCatalogPort defaultCampusEntityCatalogPort() {
        return List::of;
    }

    @Bean
    @ConditionalOnMissingBean(SearchSensitiveWordPort.class)
    SearchSensitiveWordPort defaultSearchSensitiveWordPort() {
        List<String> baselineBlocked = List.of("代写服务", "外挂推广", "刷单兼职");
        return text -> {
            if (text == null || text.isBlank()) {
                return false;
            }
            for (String word : baselineBlocked) {
                if (text.contains(word)) {
                    return true;
                }
            }
            return false;
        };
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(name = "moments.media.cleanup-enabled", havingValue = "true", matchIfMissing = true)
    static class MediaSchedulingConfiguration {}
}
