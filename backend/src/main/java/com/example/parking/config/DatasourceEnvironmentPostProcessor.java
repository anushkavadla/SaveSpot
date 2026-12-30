package com.example.parking.config;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Normalizes datasource environment configuration before JPA/Hibernate
 * initializes, preventing silent fallback to localhost in cloud environments,
 * converting mysql:// URIs into MySQL Connector/J JDBC URLs, and ensuring
 * TiDB Cloud Starter connections enforce compatible TLS parameters.
 */
public class DatasourceEnvironmentPostProcessor
        implements EnvironmentPostProcessor, Ordered {

    private static final String LOCAL_DEFAULT_URL =
            "jdbc:mysql://localhost:3306/smart_parking";
    private static final String PROPERTY_SOURCE_NAME =
            "datasourceNormalization";
    private static final Pattern SSL_MODE_PARAM =
            Pattern.compile("(?i)(^|&)ssl-mode=");
    private static final Pattern HAS_SSL_PARAM =
            Pattern.compile("(?i)(^|&)(sslMode|useSSL)=");
    private static final Pattern HAS_TLS_PARAM =
            Pattern.compile("(?i)(^|&)(tlsVersions|enabledTLSProtocols)=");
    private static final Pattern HAS_INFO_SCHEMA_PARAM =
            Pattern.compile("(?i)(^|&)useInformationSchema=");

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }

    @Override
    public void postProcessEnvironment(
            ConfigurableEnvironment environment,
            SpringApplication application) {

        String configuredUrl = trimToNull(
                environment.getProperty("spring.datasource.url"));

        // Preserve explicit in-memory test datasources (e.g. H2).
        if (configuredUrl != null
                && configuredUrl.toLowerCase(Locale.ROOT)
                        .startsWith("jdbc:h2:")) {
            return;
        }

        String rawEnvUrl = firstNonBlank(
                environment.getProperty("SPRING_DATASOURCE_URL"),
                environment.getProperty("MYSQL_URL"),
                environment.getProperty("DATABASE_URL"));

        boolean onRender = isTruthy(environment.getProperty("RENDER"))
                || hasText(environment.getProperty("RENDER_SERVICE_ID"))
                || hasText(environment.getProperty("RENDER_EXTERNAL_HOSTNAME"));

        if (rawEnvUrl == null) {
            if (onRender) {
                throw new IllegalStateException(
                        "SPRING_DATASOURCE_URL is not configured in Render. "
                                + "Render does not provide managed MySQL; set "
                                + "SPRING_DATASOURCE_URL (jdbc:mysql://<host>:<port>/<db>), "
                                + "SPRING_DATASOURCE_USERNAME, and "
                                + "SPRING_DATASOURCE_PASSWORD to an external MySQL/TiDB database.");
            }

            if (configuredUrl == null) {
                Map<String, Object> localFallback = new HashMap<>();
                localFallback.put("spring.datasource.url", LOCAL_DEFAULT_URL);
                if (!hasText(environment.getProperty("spring.datasource.username"))) {
                    localFallback.put("spring.datasource.username", "root");
                }
                environment.getPropertySources().addFirst(
                        new MapPropertySource(PROPERTY_SOURCE_NAME, localFallback));
            }
            return;
        }

        String lower = rawEnvUrl.toLowerCase(Locale.ROOT);
        if (lower.startsWith("postgres://")
                || lower.startsWith("postgresql://")
                || lower.startsWith("jdbc:postgresql://")) {
            throw new IllegalStateException(
                    "PostgreSQL datasource URL detected, but SmartParking requires MySQL "
                            + "(mysql-connector-j). Configure SPRING_DATASOURCE_URL with a "
                            + "MySQL/TiDB URL (jdbc:mysql://<host>:<port>/<db>).");
        }

        if (lower.startsWith("mysql://") || lower.startsWith("mysql2://")) {
            Map<String, Object> normalized = normalizeMysqlUri(rawEnvUrl, environment);
            environment.getPropertySources().addFirst(
                    new MapPropertySource(PROPERTY_SOURCE_NAME, normalized));
            return;
        }

        if (!lower.startsWith("jdbc:")) {
            throw new IllegalStateException(
                    "Invalid SPRING_DATASOURCE_URL format. Expected a JDBC URL starting "
                            + "with jdbc:mysql:// (or a mysql:// connection URI).");
        }

        String normalizedJdbcUrl = lower.startsWith("jdbc:mysql:")
                ? normalizeJdbcMysqlUrl(rawEnvUrl)
                : rawEnvUrl;

        if (!normalizedJdbcUrl.equals(configuredUrl)) {
            Map<String, Object> override = new HashMap<>();
            override.put("spring.datasource.url", normalizedJdbcUrl);
            environment.getPropertySources().addFirst(
                    new MapPropertySource(PROPERTY_SOURCE_NAME, override));
        }
    }

    private static Map<String, Object> normalizeMysqlUri(
            String rawUri,
            ConfigurableEnvironment environment) {

        String normalizedInput = rawUri.replaceFirst("(?i)^mysql2?://", "mysql://");
        URI uri;
        try {
            uri = URI.create(normalizedInput);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException(
                    "Invalid MySQL connection URI in SPRING_DATASOURCE_URL.", ex);
        }

        String host = trimToNull(uri.getHost());
        if (host == null) {
            throw new IllegalStateException(
                    "Invalid MySQL connection URI: missing database host.");
        }

        String path = uri.getRawPath();
        if (path == null || path.isBlank() || "/".equals(path)) {
            throw new IllegalStateException(
                    "Invalid MySQL connection URI: missing database name.");
        }

        StringBuilder jdbcUrl = new StringBuilder("jdbc:mysql://").append(host);
        if (uri.getPort() > 0) {
            jdbcUrl.append(':').append(uri.getPort());
        }
        jdbcUrl.append(path);

        String normalizedQuery = normalizeMysqlQuery(host, uri.getRawQuery());
        if (hasText(normalizedQuery)) {
            jdbcUrl.append('?').append(normalizedQuery);
        }

        Map<String, Object> props = new HashMap<>();
        props.put("spring.datasource.url", jdbcUrl.toString());

        String userInfo = uri.getRawUserInfo();
        if (hasText(userInfo)) {
            int colon = userInfo.indexOf(':');
            String rawUser = colon >= 0 ? userInfo.substring(0, colon) : userInfo;
            String rawPass = colon >= 0 ? userInfo.substring(colon + 1) : null;

            if (!hasText(environment.getProperty("SPRING_DATASOURCE_USERNAME"))
                    && hasText(rawUser)) {
                props.put("spring.datasource.username", percentDecode(rawUser));
            }
            if (!hasText(environment.getProperty("SPRING_DATASOURCE_PASSWORD"))
                    && rawPass != null) {
                props.put("spring.datasource.password", percentDecode(rawPass));
            }
        }

        return props;
    }

    private static String normalizeJdbcMysqlUrl(String jdbcUrl) {
        int qIdx = jdbcUrl.indexOf('?');
        String base = qIdx >= 0 ? jdbcUrl.substring(0, qIdx) : jdbcUrl;
        String query = qIdx >= 0 ? jdbcUrl.substring(qIdx + 1) : null;

        String host = extractJdbcHost(base);
        String normalizedQuery = normalizeMysqlQuery(host, query);
        return hasText(normalizedQuery)
                ? base + "?" + normalizedQuery
                : base;
    }

    private static String extractJdbcHost(String jdbcBase) {
        try {
            URI uri = URI.create(jdbcBase.substring("jdbc:".length()));
            return uri.getHost();
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static String normalizeMysqlQuery(String host, String query) {
        String normalized = hasText(query)
                ? SSL_MODE_PARAM.matcher(query.trim()).replaceAll("$1sslMode=")
                : "";

        if (isTiDbCloudHost(host)) {
            if (!HAS_SSL_PARAM.matcher(normalized).find()) {
                normalized = appendQueryParam(normalized, "sslMode=VERIFY_IDENTITY");
            }
            if (!HAS_TLS_PARAM.matcher(normalized).find()) {
                normalized = appendQueryParam(normalized, "tlsVersions=TLSv1.2,TLSv1.3");
            }
            if (!HAS_INFO_SCHEMA_PARAM.matcher(normalized).find()) {
                normalized = appendQueryParam(normalized, "useInformationSchema=true");
            }
        }
        return normalized;
    }

    private static boolean isTiDbCloudHost(String host) {
        if (host == null) {
            return false;
        }
        String lower = host.toLowerCase(Locale.ROOT);
        return lower.endsWith(".tidbcloud.com") || "tidbcloud.com".equals(lower);
    }

    private static String appendQueryParam(String query, String param) {
        return hasText(query) ? query + "&" + param : param;
    }

    private static String percentDecode(String value) {
        // Preserve literal '+' characters in userinfo while still decoding %XX escapes.
        return URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8);
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            String trimmed = trimToNull(v);
            if (trimmed != null) {
                return trimmed;
            }
        }
        return null;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean hasText(String value) {
        return trimToNull(value) != null;
    }

    private static boolean isTruthy(String value) {
        String trimmed = trimToNull(value);
        return trimmed != null && "true".equalsIgnoreCase(trimmed);
    }
}
