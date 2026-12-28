package com.ca.attendance.access;

import org.springframework.context.annotation.Profile;
import org.apache.catalina.connector.Connector;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.tomcat.TomcatWebServerFactory;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Configuration;

@Profile("!web")
@Configuration
public class RemoteAccessConfiguration implements WebServerFactoryCustomizer<TomcatServletWebServerFactory> {
    private final int remotePort;
    private final int localPort;

    public RemoteAccessConfiguration(@Value("${app.remote.port:8081}") int remotePort,
                                     @Value("${server.port:8080}") int localPort) {
        if (remotePort > 0 && remotePort == localPort) {
            throw new IllegalArgumentException("远程管理端口不能与本机服务端口相同");
        }
        this.remotePort = remotePort;
        this.localPort = localPort;
    }

    @Override
    public void customize(TomcatServletWebServerFactory factory) {
        if (remotePort <= 0) {
            return;
        }
        Connector connector = new Connector(TomcatWebServerFactory.DEFAULT_PROTOCOL);
        connector.setPort(remotePort);
        connector.setProperty("address", "127.0.0.1");
        factory.addAdditionalConnectors(connector);
    }
}
