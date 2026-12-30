package com.example.parking.config;

import java.util.Locale;

import org.hibernate.dialect.Dialect;
import org.hibernate.engine.jdbc.dialect.spi.DialectResolutionInfo;
import org.hibernate.engine.jdbc.dialect.spi.DialectResolver;

/**
 * Resolves MySQL and TiDB JDBC connections to {@link SmartParkingMySQLDialect}
 * while leaving H2 (used by automated tests) and all other databases to
 * Hibernate's standard JDBC metadata dialect resolver.
 */
public class SmartParkingDialectResolver implements DialectResolver {

    @Override
    public Dialect resolveDialect(DialectResolutionInfo info) {
        if (info == null || info.getDatabaseName() == null) {
            return null;
        }
        String name = info.getDatabaseName().toLowerCase(Locale.ROOT);
        if (name.contains("mysql") || name.contains("tidb")) {
            return new SmartParkingMySQLDialect(info);
        }
        return null;
    }
}
