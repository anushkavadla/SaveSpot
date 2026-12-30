package com.example.parking.config;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Set;

import org.hibernate.LockMode;
import org.hibernate.LockOptions;
import org.hibernate.Timeouts;
import org.hibernate.dialect.DatabaseVersion;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.RowLockStrategy;
import org.hibernate.engine.jdbc.dialect.spi.DialectResolutionInfo;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.internal.PessimisticLockKind;
import org.hibernate.sql.ast.internal.StandardLockingClauseStrategy;
import org.hibernate.sql.ast.spi.LockingClauseStrategy;
import org.hibernate.sql.ast.tree.from.NamedTableReference;
import org.hibernate.sql.ast.tree.from.StandardTableGroup;
import org.hibernate.sql.ast.tree.from.TableGroup;
import org.junit.jupiter.api.Test;

class SmartParkingMySQLDialectTest {

    @Test
    void stockMySQL8EmitsAliasLockWhichTiDBRejectsWhileCustomDialectEmitsPlainForUpdate() {
        DatabaseVersion v8 = DatabaseVersion.make(8, 0, 11);
        MySQLDialect stock = new MySQLDialect(v8);
        SmartParkingMySQLDialect tidbSafe = new SmartParkingMySQLDialect(v8);

        assertEquals(" for update of ps1_0", stock.getWriteLockString("ps1_0", Timeouts.WAIT_FOREVER));
        assertEquals(" for update", tidbSafe.getWriteLockString("ps1_0", Timeouts.WAIT_FOREVER));
        assertEquals(RowLockStrategy.NONE, tidbSafe.getLockingSupport().getMetadata().getWriteRowLockStrategy());
        assertEquals(RowLockStrategy.NONE, tidbSafe.getLockingSupport().getMetadata().getReadRowLockStrategy());
        assertTrue(tidbSafe.supportsOuterJoinForUpdate());

        TableGroup rootGroup = new StandardTableGroup(
                true,
                new NavigablePath("ParkingSession"),
                null,
                "ps1_0",
                new NamedTableReference("parking_sessions", "ps1_0", false),
                null,
                null);

        assertEquals(" for update of ps1_0", renderWriteLock(stock, rootGroup));
        String renderedTiDB = renderWriteLock(tidbSafe, rootGroup);
        assertEquals(" for update", renderedTiDB);
        assertFalse(renderedTiDB.toLowerCase().contains("for update of"));
    }

    @Test
    void dialectResolverSelectsTiDBSafeDialectOnlyForMySQLAndTiDB() {
        SmartParkingDialectResolver resolver = new SmartParkingDialectResolver();

        assertInstanceOf(SmartParkingMySQLDialect.class, resolver.resolveDialect(infoFor("MySQL", 8, 0)));
        assertInstanceOf(SmartParkingMySQLDialect.class, resolver.resolveDialect(infoFor("TiDB", 8, 0)));
        assertNull(resolver.resolveDialect(infoFor("H2", 2, 4)));
        assertNull(resolver.resolveDialect(null));
    }

    @SuppressWarnings("removal")
    private static String renderWriteLock(org.hibernate.dialect.Dialect dialect, TableGroup rootGroup) {
        StringBuilder rendered = new StringBuilder();
        LockingClauseStrategy strategy = new StandardLockingClauseStrategy(
                dialect,
                PessimisticLockKind.UPDATE,
                dialect.getLockingSupport().getMetadata().getWriteRowLockStrategy(),
                new LockOptions(LockMode.PESSIMISTIC_WRITE),
                Set.of(rootGroup.getNavigablePath()));
        strategy.registerRoot(rootGroup);
        strategy.render(rendered::append);
        return rendered.toString();
    }

    private static DialectResolutionInfo infoFor(String dbName, int major, int minor) {
        return new DialectResolutionInfo() {
            @Override
            public String getDatabaseName() {
                return dbName;
            }

            @Override
            public String getDatabaseVersion() {
                return major + "." + minor + ".0";
            }

            @Override
            public int getDatabaseMajorVersion() {
                return major;
            }

            @Override
            public int getDatabaseMinorVersion() {
                return minor;
            }

            @Override
            public String getDriverName() {
                return "test-driver";
            }

            @Override
            public int getDriverMajorVersion() {
                return 1;
            }

            @Override
            public int getDriverMinorVersion() {
                return 0;
            }

            @Override
            public String getSQLKeywords() {
                return "";
            }
        };
    }
}
