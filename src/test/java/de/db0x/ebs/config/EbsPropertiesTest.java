package de.db0x.ebs.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EbsPropertiesTest {

    @Test
    void url() {
        assertEquals("http://192.168.0.48/deviceMessages",
                new EbsProperties("http://192.168.0.48").url("/deviceMessages"));
        assertEquals("http://192.168.0.48/wallbox",
                new EbsProperties("http://192.168.0.48").url("/wallbox"));
        assertEquals("http://192.168.0.48/wallbox",
                new EbsProperties("http://192.168.0.48/").url("/wallbox"));
        assertEquals("http://192.168.0.48:8080/wallbox",
                new EbsProperties("http://192.168.0.48:8080").url("/wallbox"));
    }
}
