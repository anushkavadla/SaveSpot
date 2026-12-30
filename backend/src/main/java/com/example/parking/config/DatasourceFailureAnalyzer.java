package com.example.parking.config;

import org.hibernate.HibernateException;
import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;

/**
 * Surfaces actionable database connectivity guidance when Hibernate fails
 * because it cannot obtain JDBC metadata at startup.
 */
public class DatasourceFailureAnalyzer
        extends AbstractFailureAnalyzer<HibernateException>
        implements EnvironmentAware {

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    protected FailureAnalysis analyze(
            Throwable rootFailure,
            HibernateException cause) {

        String message = cause.getMessage();
        if (message == null
                || !message.contains("Unable to determine Dialect without JDBC metadata")) {
            return null;
        }

        String rawUrl = environment != null
                ? environment.getProperty("spring.datasource.url")
                : null;

        String description = "Hibernate could not connect to the database to read JDBC metadata"
                + (rawUrl != null ? " (configured target: " + sanitizeUrl(rawUrl) + ")" : "")
                + ". Check earlier HHH100046 / HikariPool log lines for the underlying SQL/network error.";

        String action = "Verify SPRING_DATASOURCE_URL (e.g. jdbc:mysql://<host>:4000/<db>?sslMode=VERIFY_IDENTITY for TiDB Cloud), "
                + "SPRING_DATASOURCE_USERNAME (including any TiDB prefix), and SPRING_DATASOURCE_PASSWORD are set correctly, "
                + "that your database server is reachable from Render (IP allowlist / public access), "
                + "and that required TLS/SSL parameters are present.";

        return new FailureAnalysis(description, action, cause);
    }

    static String sanitizeUrl(String url) {
        int queryIdx = url.indexOf('?');
        String base = queryIdx >= 0 ? url.substring(0, queryIdx) : url;
        // Strip embedded userinfo if any remained.
        return base.replaceAll("://[^/@]+@", "://***@");
    }
}
