package ru.itmo.plugins.quiz.web;

import java.io.IOException;
import java.util.*;
import java.util.function.LongSupplier;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import ru.itmo.plugins.quiz.platform.LaunchPrincipal;

/** Bounded trusted-subject buckets, never client-supplied identity or an authorization cache. */
public final class PrincipalRateLimitFilter extends OncePerRequestFilter implements AutoCloseable {
  private record Key(UUID activation, String subject, boolean write) {}

  private static final class Bucket {
    double tokens;
    long updated;

    Bucket(double tokens, long updated) {
      this.tokens = tokens;
      this.updated = updated;
    }
  }

  private final Map<Key, Bucket> buckets = new HashMap<>();
  private final LongSupplier clock;
  private final io.micrometer.core.instrument.MeterRegistry metrics;
  private long cleaned;

  public PrincipalRateLimitFilter(io.micrometer.core.instrument.MeterRegistry metrics) {
    this(metrics, System::nanoTime);
  }

  PrincipalRateLimitFilter(
      io.micrometer.core.instrument.MeterRegistry metrics, LongSupplier clock) {
    this.metrics = metrics;
    this.clock = clock;
    metrics.gauge("quiz.rate.buckets", this, filter -> filter.size());
  }

  private synchronized int size() {
    return buckets.size();
  }

  private synchronized boolean admit(LaunchPrincipal p, boolean write) {
    long now = clock.getAsLong();
    if (now - cleaned > java.util.concurrent.TimeUnit.MINUTES.toNanos(1)) {
      buckets
          .values()
          .removeIf(b -> now - b.updated > java.util.concurrent.TimeUnit.MINUTES.toNanos(5));
      cleaned = now;
    }
    boolean moderator = p.permissions().contains("quiz:manage");
    double rate = write ? 4 : moderator ? 20 : 4, capacity = write ? 8 : moderator ? 40 : 8;
    Key key = new Key(p.activationId(), p.subjectId(), write);
    Bucket bucket = buckets.get(key);
    if (bucket == null) {
      if (buckets.size() >= 4096) return false;
      bucket = new Bucket(capacity, now);
      buckets.put(key, bucket);
    }
    bucket.tokens =
        Math.min(capacity, bucket.tokens + (now - bucket.updated) / 1_000_000_000.0 * rate);
    bucket.updated = now;
    if (bucket.tokens < 1) return false;
    bucket.tokens--;
    return true;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws IOException, ServletException {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth != null
        && auth.getPrincipal() instanceof LaunchPrincipal principal
        && !admit(principal, !"GET".equals(request.getMethod()))) {
      metrics.counter("quiz.rate.rejected").increment();
      response.setHeader("Retry-After", "1");
      Problems.write(response, 429, "RATE_LIMIT", (String) request.getAttribute("correlationId"));
      return;
    }
    chain.doFilter(request, response);
  }

  @Override
  public synchronized void close() {
    buckets.clear();
  }
}
