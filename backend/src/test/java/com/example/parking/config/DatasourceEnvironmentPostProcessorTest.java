package com.example.parking.config;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

class DatasourceEnvironmentPostProcessorTest {

    private final DatasourceEnvironmentPostProcessor processor =
            new DatasourceEnvironmentPostProcessor();

    @Test
    void failsFastOnRenderWhenDatasourceUrlIsMissing() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty("RENDER", "true");
        env.setProperty("spring.datasource.url",
                "jdbc:mysql://localhost:3306/smart_parking");

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> processor.postProcessEnvironment(env, new SpringApplication()));

        assertTrue(ex.getMessage().contains("SPRING_DATASOURCE_URL"));
        assertTrue(ex.getMessage().contains("Render"));
    }

    @Test
    void preservesLocalDefaultWhenNotOnRender() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty("spring.datasource.url", "");

        processor.postProcessEnvironment(env, new SpringApplication());

        assertEquals(
                "jdbc:mysql://localhost:3306/smart_parking",
                env.getProperty("spring.datasource.url"));
        assertEquals("root", env.getProperty("spring.datasource.username"));
    }

    @Test
    void normalizesMysqlUriAndExtractsCredentialsWhenMissing() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty("RENDER", "true");
        env.setProperty(
                "SPRING_DATASOURCE_URL",
                "mysql://avnadmin:s3cr%40t@mysql-demo.aivencloud.com:25060/smart_parking?ssl-mode=REQUIRED");

        processor.postProcessEnvironment(env, new SpringApplication());

        assertEquals(
                "jdbc:mysql://mysql-demo.aivencloud.com:25060/smart_parking?sslMode=REQUIRED",
                env.getProperty("spring.datasource.url"));
        assertEquals("avnadmin", env.getProperty("spring.datasource.username"));
        assertEquals("s3cr@t", env.getProperty("spring.datasource.password"));
    }

    @Test
    void keepsExplicitCredentialsWhenNormalizingMysqlUri() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty(
                "MYSQL_URL",
                "mysql://uriuser:uripass@db.example.com:3306/smart_parking");
        env.setProperty("SPRING_DATASOURCE_USERNAME", "explicit_user");
        env.setProperty("SPRING_DATASOURCE_PASSWORD", "explicit_pass");

        processor.postProcessEnvironment(env, new SpringApplication());

        assertEquals(
                "jdbc:mysql://db.example.com:3306/smart_parking",
                env.getProperty("spring.datasource.url"));
        assertNull(env.getPropertySources().get("datasourceNormalization")
                .getProperty("spring.datasource.username"));
        assertNull(env.getPropertySources().get("datasourceNormalization")
                .getProperty("spring.datasource.password"));
    }

    @Test
    void rejectsPostgresUrlClearly() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty("SPRING_DATASOURCE_URL",
                "postgresql://user:pass@dpg-123.oregon-postgres.render.com/db");

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> processor.postProcessEnvironment(env, new SpringApplication()));

        assertTrue(ex.getMessage().contains("PostgreSQL"));
        assertTrue(ex.getMessage().contains("MySQL"));
    }

    @Test
    void leavesH2TestDatasourceUntouched() {
        MockEnvironment env = new MockEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("test", Map.of(
                "spring.datasource.url",
                "jdbc:h2:mem:corstest;MODE=MySQL;DB_CLOSE_DELAY=-1")));
        env.setProperty("RENDER", "true");

        processor.postProcessEnvironment(env, new SpringApplication());

        assertEquals(
                "jdbc:h2:mem:corstest;MODE=MySQL;DB_CLOSE_DELAY=-1",
                env.getProperty("spring.datasource.url"));
    }

    @Test
    void addsTlsDefaultsForTiDbCloudJdbcUrlWhenMissing() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty("RENDER", "true");
        env.setProperty(
                "SPRING_DATASOURCE_URL",
                "jdbc:mysql://gateway01.us-west-2.prod.aws.tidbcloud.com:4000/smart_parking");
        env.setProperty("SPRING_DATASOURCE_USERNAME", "2abcXYZ123.root");
        env.setProperty("SPRING_DATASOURCE_PASSWORD", "secret");

        processor.postProcessEnvironment(env, new SpringApplication());

        assertEquals(
                "jdbc:mysql://gateway01.us-west-2.prod.aws.tidbcloud.com:4000/smart_parking"
                        + "?sslMode=VERIFY_IDENTITY&tlsVersions=TLSv1.2,TLSv1.3&useInformationSchema=true",
                env.getProperty("spring.datasource.url"));
        assertEquals("2abcXYZ123.root", env.getProperty("SPRING_DATASOURCE_USERNAME"));
    }

    @Test
    void normalizesTiDbJdbcUrlWithKebabSslModeAndPreservesExistingTls() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty("RENDER", "true");
        env.setProperty(
                "SPRING_DATASOURCE_URL",
                "jdbc:mysql://gateway01.us-west-2.prod.aws.tidbcloud.com:4000/smart_parking"
                        + "?ssl-mode=VERIFY_IDENTITY&enabledTLSProtocols=TLSv1.2,TLSv1.3");

        processor.postProcessEnvironment(env, new SpringApplication());

        assertEquals(
                "jdbc:mysql://gateway01.us-west-2.prod.aws.tidbcloud.com:4000/smart_parking"
                        + "?sslMode=VERIFY_IDENTITY&enabledTLSProtocols=TLSv1.2,TLSv1.3&useInformationSchema=true",
                env.getProperty("spring.datasource.url"));
    }

    @Test
    void normalizesTiDbMysqlUriAndPreservesPrefixAndPlusInPassword() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty("RENDER", "true");
        env.setProperty(
                "SPRING_DATASOURCE_URL",
                "mysql://2abcXYZ123.root:p%40ss+1@gateway01.ap-southeast-1.prod.aws.tidbcloud.com:4000/smart_parking");

        processor.postProcessEnvironment(env, new SpringApplication());

        assertEquals(
                "jdbc:mysql://gateway01.ap-southeast-1.prod.aws.tidbcloud.com:4000/smart_parking"
                        + "?sslMode=VERIFY_IDENTITY&tlsVersions=TLSv1.2,TLSv1.3&useInformationSchema=true",
                env.getProperty("spring.datasource.url"));
        assertEquals("2abcXYZ123.root", env.getProperty("spring.datasource.username"));
        assertEquals("p@ss+1", env.getProperty("spring.datasource.password"));
    }

    @Test
    void doesNotInjectTiDbTlsParamsForLocalhostJdbcUrl() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty(
                "SPRING_DATASOURCE_URL",
                "jdbc:mysql://localhost:3306/smart_parking");
        env.setProperty("spring.datasource.url",
                "jdbc:mysql://localhost:3306/smart_parking");

        processor.postProcessEnvironment(env, new SpringApplication());

        assertEquals(
                "jdbc:mysql://localhost:3306/smart_parking",
                env.getProperty("spring.datasource.url"));
    }
}
