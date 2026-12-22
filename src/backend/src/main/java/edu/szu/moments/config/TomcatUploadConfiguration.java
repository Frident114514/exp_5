package edu.szu.moments.config;

import org.apache.coyote.http11.AbstractHttp11Protocol;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class TomcatUploadConfiguration {
    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> requestBodyReadTimeout() {
        return factory -> factory.addConnectorCustomizers(connector -> {
            if (connector.getProtocolHandler() instanceof AbstractHttp11Protocol<?> protocol) {
                // Keep the short timeout for request headers. Allow longer gaps while reading a body.
                protocol.setDisableUploadTimeout(false);
                protocol.setConnectionUploadTimeout(30_000);
            }
        });
    }
}
