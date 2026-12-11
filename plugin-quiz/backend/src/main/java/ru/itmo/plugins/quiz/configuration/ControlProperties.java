package ru.itmo.plugins.quiz.configuration;

import java.net.InetAddress;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("quiz.control")
public record ControlProperties(boolean enabled, String bindAddress, int port, Set<String> allowedSources) {
    public ControlProperties {
        bindAddress = bindAddress == null ? "127.0.0.1" : bindAddress;
        port = port == 0 ? 8082 : port;
        allowedSources = allowedSources == null ? Set.of() : Set.copyOf(allowedSources);
        if (port < 1024 || port > 65535 || (enabled && allowedSources.isEmpty())) throw new IllegalArgumentException("Invalid private control listener configuration");
        privateAddress(bindAddress);
        for (String source : allowedSources) privateAddress(source);
    }
    public static InetAddress privateAddress(String literal) {
        try {
            if (!literal.matches("[0-9a-fA-F:.]+")) throw new IllegalArgumentException();
            var address = InetAddress.getByName(literal);
            if (!(address.isLoopbackAddress() || address.isSiteLocalAddress())) throw new IllegalArgumentException();
            return address;
        } catch (Exception invalid) { throw new IllegalArgumentException("Private literal IP required for control listener"); }
    }
}
