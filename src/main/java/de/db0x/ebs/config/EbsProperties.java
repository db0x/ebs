package de.db0x.ebs.config;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;

/**
 * Configuration shared by all domains: the base URL of the enpal monitoring
 * app. Only the host lives here - which page of the app a domain needs is
 * that domain's own business, so it appends its path via {@link #url(String)}.
 */
@Slf4j
@Component
public class EbsProperties {

    private final String sourceUrl;

    public EbsProperties(@Value("${ebs.source:http://localhost/}") String sourceUrl) {
        this.sourceUrl = sourceUrl;
    }

    /**
     * The absolute URL of a page of the monitoring app, e.g.
     * {@code url("/wallbox")}.
     */
    public String url(String path) {
        return URI.create(sourceUrl).resolve(path).toString();
    }

    @PostConstruct
    void logConfiguration() {
        log.info("🔧 source URL: {}", sourceUrl);
    }
}
