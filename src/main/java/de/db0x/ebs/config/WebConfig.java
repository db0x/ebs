package de.db0x.ebs.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final LanOnlyInterceptor lanOnlyInterceptor;

    public WebConfig(LanOnlyInterceptor lanOnlyInterceptor) {
        this.lanOnlyInterceptor = lanOnlyInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(lanOnlyInterceptor);
    }
}
