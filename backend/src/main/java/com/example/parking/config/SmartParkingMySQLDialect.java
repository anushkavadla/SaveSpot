package com.example.parking.config;

import org.hibernate.dialect.DatabaseVersion;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.RowLockStrategy;
import org.hibernate.dialect.lock.PessimisticLockStyle;
import org.hibernate.dialect.lock.spi.ConnectionLockTimeoutStrategy;
import org.hibernate.dialect.lock.spi.LockTimeoutType;
import org.hibernate.dialect.lock.spi.LockingSupport;
import org.hibernate.dialect.lock.spi.OuterJoinLockingType;
import org.hibernate.engine.jdbc.dialect.spi.DialectResolutionInfo;

import jakarta.persistence.Timeout;

/**
 * MySQL 8 / TiDB Cloud Starter compatible Hibernate dialect.
 *
 * Hibernate 7's stock MySQLDialect emits table-alias locks
 * ("FOR UPDATE OF alias") on joined queries, which TiDB Cloud Starter
 * rejects with a SQL syntax error. Disabling alias-qualified lock items
 * causes Hibernate to emit standard "FOR UPDATE", which works identically
 * on both MySQL 8 and TiDB Cloud Starter.
 */
public class SmartParkingMySQLDialect extends MySQLDialect {

    private final LockingSupport lockingSupport;

    public SmartParkingMySQLDialect() {
        super();
        this.lockingSupport = wrapLockingSupport(super.getLockingSupport());
    }

    public SmartParkingMySQLDialect(DatabaseVersion version) {
        super(version);
        this.lockingSupport = wrapLockingSupport(super.getLockingSupport());
    }

    public SmartParkingMySQLDialect(DialectResolutionInfo info) {
        super(info);
        this.lockingSupport = wrapLockingSupport(super.getLockingSupport());
    }

    @Override
    protected boolean supportsAliasLocks() {
        return false;
    }

    @Override
    public LockingSupport getLockingSupport() {
        return lockingSupport;
    }

    private static LockingSupport wrapLockingSupport(LockingSupport delegate) {
        LockingSupport.Metadata delegateMeta = delegate.getMetadata();
        LockingSupport.Metadata metadata = new LockingSupport.Metadata() {
            @Override
            public PessimisticLockStyle getPessimisticLockStyle() {
                return delegateMeta.getPessimisticLockStyle();
            }

            @Override
            public LockTimeoutType getLockTimeoutType(Timeout timeout) {
                return delegateMeta.getLockTimeoutType(timeout);
            }

            @Override
            public RowLockStrategy getReadRowLockStrategy() {
                return RowLockStrategy.NONE;
            }

            @Override
            public RowLockStrategy getWriteRowLockStrategy() {
                return RowLockStrategy.NONE;
            }

            @Override
            public OuterJoinLockingType getOuterJoinLockingType() {
                return OuterJoinLockingType.FULL;
            }

            @Override
            public boolean supportsForUpdate() {
                return delegateMeta.supportsForUpdate();
            }

            @Override
            public boolean supportsWait() {
                return delegateMeta.supportsWait();
            }

            @Override
            public boolean supportsNoWait() {
                return delegateMeta.supportsNoWait();
            }

            @Override
            public boolean supportsSkipLocked() {
                return delegateMeta.supportsSkipLocked();
            }
        };

        return new LockingSupport() {
            @Override
            public Metadata getMetadata() {
                return metadata;
            }

            @Override
            public ConnectionLockTimeoutStrategy getConnectionLockTimeoutStrategy() {
                return delegate.getConnectionLockTimeoutStrategy();
            }
        };
    }
}
