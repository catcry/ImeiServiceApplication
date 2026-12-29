package com.catcry.imei.config;

import org.apache.catalina.connector.Connector;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.stereotype.Component;

/**
 * Opens a second HTTP port for the login endpoint (/api/v1/auth/**).
 * server.port serves /api/v1/imei/**, imei.auth.port serves /api/v1/auth/**.
 * If both are the same, no extra port is opened and both endpoints share it.
 * Which path is allowed on which port is enforced by PortRoutingFilter.
 */
@Component
public class PortConfig implements WebServerFactoryCustomizer<TomcatServletWebServerFactory> {

    private final int appPort;
    private final int authPort;

    public PortConfig(@Value("${server.port}") int appPort,
                      @Value("${imei.auth.port}") int authPort) {
        this.appPort = appPort;
        this.authPort = authPort;
    }

    @Override
    public void customize(TomcatServletWebServerFactory factory) {
        if (separatePorts()) {
            Connector auth = new Connector(TomcatServletWebServerFactory.DEFAULT_PROTOCOL);
            auth.setPort(authPort);
            if (factory.getAddress() != null) {   // same bind address as server.address
                auth.setProperty("address", factory.getAddress().getHostAddress());
            }
            factory.addAdditionalTomcatConnectors(auth);
        }
    }

    public boolean separatePorts() {
        return appPort != authPort;
    }

    public int appPort() {
        return appPort;
    }

    public int authPort() {
        return authPort;
    }
}
