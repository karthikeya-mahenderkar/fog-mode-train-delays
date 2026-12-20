package app.railbridge.data.railradar;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import java.io.IOException;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A connection that stalls now and then must not become an error for the passenger. */
class RailRadarRetryTest {

    /** Fails to connect {@code failures} times, then answers 404 (a train that doesn't run): enough to see the retries. */
    static final class FlakyHttp extends HttpClient {
        int calls;
        final int failures;

        FlakyHttp(int failures) { this.failures = failures; }

        @Override
        @SuppressWarnings("unchecked")
        public <T> HttpResponse<T> send(HttpRequest req, HttpResponse.BodyHandler<T> h) throws IOException {
            calls++;
            if (calls <= failures) {
                throw new HttpConnectTimeoutException("HTTP connect timed out");
            }
            return (HttpResponse<T>) response(req, 404, "{\"success\":false}");
        }

        static HttpResponse<String> response(HttpRequest req, int status, String body) {
            return new HttpResponse<>() {
                public int statusCode() { return status; }
                public HttpRequest request() { return req; }
                public Optional<HttpResponse<String>> previousResponse() { return Optional.empty(); }
                public HttpHeaders headers() { return HttpHeaders.of(Map.of("X-RateLimit-Remaining-Month", List.of("400")), (a, b) -> true); }
                public String body() { return body; }
                public Optional<SSLSession> sslSession() { return Optional.empty(); }
                public URI uri() { return req.uri(); }
                public Version version() { return Version.HTTP_1_1; }
            };
        }

        public Optional<CookieHandler> cookieHandler() { return Optional.empty(); }
        public Optional<Duration> connectTimeout() { return Optional.empty(); }
        public Redirect followRedirects() { return Redirect.NEVER; }
        public Optional<ProxySelector> proxy() { return Optional.empty(); }
        public SSLContext sslContext() { return null; }
        public SSLParameters sslParameters() { return null; }
        public Optional<Authenticator> authenticator() { return Optional.empty(); }
        public Version version() { return Version.HTTP_1_1; }
        public Optional<Executor> executor() { return Optional.empty(); }
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest r, HttpResponse.BodyHandler<T> h) { throw new UnsupportedOperationException(); }
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest r, HttpResponse.BodyHandler<T> h,
                                                                HttpResponse.PushPromiseHandler<T> p) { throw new UnsupportedOperationException(); }
    }

    private static RailRadarClient client(FlakyHttp http) {
        return new RailRadarClient(http, RailRadarClient.DEFAULT_BASE, "rg_test", Clock.systemUTC(), 30);
    }

    @Test
    @DisplayName("Two stalled connections, then it answers: the passenger never sees an error")
    void retriesThenSucceeds() {
        FlakyHttp http = new FlakyHttp(2);
        assertTrue(client(http).train(12723, LocalDate.of(2026, 12, 20)).isEmpty(), "404 → no such run, not an error");
        assertEquals(3, http.calls);
    }

    @Test
    @DisplayName("Still stalling after 3 tries: a plain-language message, no exception names")
    void givesUpPolitely() {
        FlakyHttp http = new FlakyHttp(5);
        RailRadarException e = assertThrows(RailRadarException.class,
                () -> client(http).train(12723, LocalDate.of(2026, 12, 20)));
        assertEquals(RailRadarClient.ATTEMPTS, http.calls);
        assertEquals(RailRadarClient.NOT_RESPONDING, e.getMessage());
    }
}
