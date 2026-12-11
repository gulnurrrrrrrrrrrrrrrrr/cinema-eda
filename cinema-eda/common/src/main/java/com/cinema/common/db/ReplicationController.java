package com.cinema.common.db;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Состояние репликации: со стороны primary (pg_stat_replication: отправлено / применено, лаг)
 * и со стороны реплики (в режиме восстановления? воспроизведение WAL на паузе? насколько отстаёт).
 */
@RestController
@ConditionalOnProperty(prefix = "db.replica", name = "url")
public class ReplicationController {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate readOnlyTx;

    public ReplicationController(JdbcTemplate jdbc, PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.readOnlyTx = new TransactionTemplate(txManager);
        this.readOnlyTx.setReadOnly(true);
    }

    @GetMapping("/admin/replication")
    public Map<String, Object> replication() {
        Map<String, Object> result = new LinkedHashMap<>();
        // без транзакции => primary
        List<Map<String, Object>> primary = jdbc.queryForList("""
                SELECT application_name, client_addr::text AS client, state,
                       sent_lsn::text AS sent_lsn, replay_lsn::text AS replay_lsn,
                       pg_wal_lsn_diff(sent_lsn, replay_lsn) AS replay_lag_bytes,
                       replay_lag::text AS replay_lag
                FROM pg_stat_replication""");
        result.put("primary.pg_stat_replication", primary);
        // read-only транзакция => реплика (если доступна)
        Map<String, Object> replica = readOnlyTx.execute(s -> jdbc.queryForMap("""
                SELECT pg_is_in_recovery() AS is_replica,
                       CASE WHEN pg_is_in_recovery() THEN pg_is_wal_replay_paused() END AS replay_paused,
                       pg_last_wal_replay_lsn()::text AS replay_lsn,
                       (now() - pg_last_xact_replay_timestamp())::text AS since_last_replayed_tx"""));
        result.put("replica", replica);
        result.put("readsServedBy", DbRouting.lastTarget());
        return result;
    }
}
