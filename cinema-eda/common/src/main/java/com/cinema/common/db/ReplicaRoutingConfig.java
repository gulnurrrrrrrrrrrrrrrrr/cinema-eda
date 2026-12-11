package com.cinema.common.db;

import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.datasource.LazyConnectionDataSourceProxy;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Primary + streaming read replica.
 * Включается, если задан db.replica.url (ticket-service и seat-service).
 *
 * Запись и обычные транзакции -> primary. @Transactional(readOnly = true) -> реплика.
 * Если реплика недоступна (проверка каждые 3 с) - чтения автоматически идут на primary
 * (graceful degradation, /health показывает replica: DEGRADED).
 */
@Configuration
@ConditionalOnProperty(prefix = "db.replica", name = "url")
public class ReplicaRoutingConfig {

    private static final Logger log = LoggerFactory.getLogger(ReplicaRoutingConfig.class);

    @Bean
    public ReplicaHealth replica(@Value("${db.replica.url}") String url,
                                       @Value("${spring.datasource.username}") String user,
                                       @Value("${spring.datasource.password}") String password) {
        HikariDataSource replica = new HikariDataSource();
        replica.setPoolName("replica");
        replica.setJdbcUrl(url);
        replica.setUsername(user);
        replica.setPassword(password);
        replica.setReadOnly(true);
        replica.setMaximumPoolSize(10);
        replica.setConnectionTimeout(2000);
        replica.setInitializationFailTimeout(-1); // не падать при старте, если реплика ещё не готова
        return new ReplicaHealth(replica);
    }

    @Bean
    @Primary
    public DataSource dataSource(DataSourceProperties properties, ReplicaHealth replica) {
        HikariDataSource primary = properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
        primary.setPoolName("primary");
        primary.setMaximumPoolSize(20);
        primary.setConnectionTimeout(3000);

        AbstractRoutingDataSource routing = new AbstractRoutingDataSource() {
            @Override
            protected Object determineCurrentLookupKey() {
                boolean readOnly = TransactionSynchronizationManager.isCurrentTransactionReadOnly();
                String target = readOnly && !DbRouting.primaryForced() && replica.isUp()
                        ? DbRouting.REPLICA : DbRouting.PRIMARY;
                DbRouting.recordTarget(target);
                return target;
            }
        };
        routing.setTargetDataSources(Map.of(DbRouting.PRIMARY, primary, DbRouting.REPLICA, replica.dataSource()));
        routing.setDefaultTargetDataSource(primary);
        routing.afterPropertiesSet();
        // Lazy proxy: настоящее соединение берётся при первом SQL, когда флаг readOnly транзакции уже известен
        return new LazyConnectionDataSourceProxy(routing);
    }

    /** Состояние реплики + health-индикатор "replica". */
    public static class ReplicaHealth implements HealthIndicator {

        private final HikariDataSource dataSource;
        private final AtomicBoolean up = new AtomicBoolean(false);

        ReplicaHealth(HikariDataSource dataSource) {
            this.dataSource = dataSource;
        }

        DataSource dataSource() {
            return dataSource;
        }

        public boolean isUp() {
            return up.get();
        }

        @Scheduled(fixedDelay = 3000, initialDelay = 1000)
        public void check() {
            boolean ok;
            try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
                st.setQueryTimeout(2);
                st.execute("SELECT 1");
                ok = true;
            } catch (Exception e) {
                ok = false;
            }
            boolean before = up.getAndSet(ok);
            if (before != ok) {
                if (ok) {
                    log.info("Реплика БД доступна - read-only запросы снова идут на реплику");
                } else {
                    log.warn("Реплика БД недоступна - read-only запросы переключены на primary");
                }
            }
        }

        @Override
        public Health health() {
            return up.get()
                    ? Health.up().withDetail("reads", "реплика").build()
                    : Health.status("DEGRADED").withDetail("reads", "переключены на primary").build();
        }
    }
}
