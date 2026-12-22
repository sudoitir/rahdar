-- Run by scripts/load.sh against Rahdar's database after the simulation (psql, output in the report).
-- It answers two questions the HTTP load cannot: how the history queries are planned over the samples (ADR-0287), and how
-- many events per second the single writer under the broker_event write lock can flush.
\set ON_ERROR_STOP off
\pset pager off

SELECT cluster_id AS cid FROM metric_series WHERE subject_kind = 'QUEUE' LIMIT 1 \gset

\echo == the last samples of every queue, one metric (the rate read of the alert rules, MetricSamples.lastPairs)
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
SELECT s.subscription, s.node_id, last.ts, last.value
  FROM subscription_snapshot s
  LEFT JOIN metric_series e ON e.cluster_id = :'cid' AND e.subject_kind = 'QUEUE' AND e.metric = 'openbroker.enqueued'
                           AND e.subject_path = s.subscription AND e.node_id = s.node_id
  LEFT JOIN LATERAL (SELECT ts, value FROM metric_recent
                      WHERE series_id = e.id AND ts >= now() - interval '15 minutes'
                      ORDER BY ts DESC LIMIT 5) last ON true
 WHERE s.cluster_id = :'cid';

\echo == a cluster's total of each minute over one day (MetricSamples.clusterGaugeTotal)
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
SELECT c.hour + u.at * interval '1 millisecond' AS ts, u.value
  FROM metric_series s JOIN metric_chunk c ON c.series_id = s.id, unnest(c.offsets, c.samples) AS u(at, value)
 WHERE s.cluster_id = :'cid' AND s.subject_kind = 'CLUSTER' AND s.metric = 'openbroker.backlog'
   AND c.hour > now() - interval '25 hours';

\echo == one queue over one day
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
SELECT date_bin(interval '3 minutes', c.hour + u.at * interval '1 millisecond', TIMESTAMPTZ '2000-01-01') AS bucket, avg(u.value)
  FROM metric_series s JOIN metric_chunk c ON c.series_id = s.id, unnest(c.offsets, c.samples) AS u(at, value)
 WHERE s.cluster_id = :'cid' AND s.subject_kind = 'QUEUE' AND s.subject_path = 'load.q.1' AND s.metric = 'openbroker.backlog'
   AND c.hour > now() - interval '25 hours'
 GROUP BY 1 ORDER BY 1;

\echo == what is stored
SELECT (SELECT count(*) FROM metric_series) AS series, (SELECT count(*) FROM metric_recent) AS recent_samples,
       (SELECT coalesce(sum(cardinality(samples)), 0) FROM metric_chunk) AS packed_samples,
       (SELECT count(*) FROM broker_event) AS broker_events;

\echo == flush throughput under the write lock: 200 batches of 500 rows, one writer, one commit per batch
DO $$
DECLARE
  started timestamptz;
  cluster uuid := (SELECT cluster_id FROM metric_series LIMIT 1);
  batches int := 200;
  seconds double precision;
BEGIN
  started := clock_timestamp();
  FOR i IN 1..batches LOOP
    PERFORM pg_advisory_xact_lock(hashtext('broker_event.write'));
    INSERT INTO broker_event (occurred_at, type, address, routing_name, consumer_name, session_name,
                              connection_name, remote_address, username, props, cluster_id, node_id)
    SELECT now(), 'CONSUMER_CREATED', 'load.a.' || g, 'load.q.' || g, 'consumer-' || g, 'session-' || g,
           'connection-' || g, '10.0.0.' || (g % 250), 'artemis', '{"filter":null,"size":42}'::jsonb, cluster, NULL
      FROM generate_series(1, 500) g;
    COMMIT;
  END LOOP;
  seconds := extract(epoch FROM clock_timestamp() - started);
  RAISE NOTICE 'flush: % rows in % s = % rows/s', batches * 500, round(seconds::numeric, 2), round((batches * 500 / seconds)::numeric);
END $$;
