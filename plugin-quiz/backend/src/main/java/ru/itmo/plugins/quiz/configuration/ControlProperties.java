package ru.itmo.plugins.quiz.configuration;

import java.net.InetAddress;
import java.net.UnknownHostException;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("quiz.control")
public record ControlProperties(
    boolean enabled, String bindAddress, int port, String ingress, String manager) {
  public ControlProperties {
    port = port == 0 ? 8082 : port;
    if (enabled && (port < 1024 || port > 65535 || missing(ingress) || missing(manager))) {
      throw new IllegalArgumentException("Invalid control listener configuration");
    }
    if (enabled) privateAddress(bindAddress);
  }

  private static boolean missing(String value) {
    return value == null || value.isBlank();
  }

  public static InetAddress privateAddress(String name) {
    if (missing(name)) throw new IllegalArgumentException("Missing control address");
    try {
      var address = InetAddress.getByName(name);
      if (address.isLoopbackAddress() || address.isSiteLocalAddress()) return address;
    } catch (UnknownHostException failure) {
      throw new IllegalArgumentException("Unknown control address", failure);
    }
    throw new IllegalArgumentException("Private control address required");
  }
}
