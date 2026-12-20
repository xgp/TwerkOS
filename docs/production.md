# Hosting TwerkOS in production

TwerkOS is Keycloak with extensions, so you run it the way you run Keycloak. The nodes are
interchangeable: everything that has to survive is in the database, and any node can serve any
request. This page sets out how to run it that way. [docker.md](docker.md) covers the image, its
settings and the first start, and [self-hosted-and-air-gapped.md](self-hosted-and-air-gapped.md)
running it in a closed network. Keycloak's own guides, linked throughout, cover every option in depth.

## Principles

1. **The database is the only stateful part.** Realms, users, credentials, sessions and every TwerkOS
   row (WorkOS sessions, events, the webhook outbox, migrations) are stored in it. Back it up and
   look after it. The Keycloak nodes can be replaced at any time.
2. **Nodes are stateless and identical.** Run two or more from the same image, with the same
   settings, behind a load balancer. Add nodes to scale and remove them freely.
3. **The image is immutable.** It is built once (`kc.sh build`, already done for Postgres) and started
   with `start --optimized`. Configure it with environment variables and pin a timestamp tag, never
   `latest`.
4. **TLS and hostnames are handled at the edge.** A proxy or load balancer terminates TLS, passes the
   original `Host` header and sends `X-Forwarded-*` headers. TwerkOS picks the environment by
   hostname.
5. **Health decides traffic.** Route only to nodes whose readiness check passes, and restart those
   whose liveness check fails.

## The database

- **Use a managed Postgres, or run one with replication, backups and point-in-time recovery.** The
  image is built for Postgres. For another database Keycloak supports, set `KC_DB` and start without
  `--optimized`, so that the image rebuilds once at start ([Configuring the database](https://www.keycloak.org/server/db)).
- **Size the connection pool.** Each node opens up to `KC_DB_POOL_MAX_SIZE` connections. Multiply that
  by the node count and keep the total under the database's limit. Keycloak recommends the same
  initial, minimum and maximum size in production
  ([Concepts for database connection pools](https://www.keycloak.org/high-availability/concepts-database-connections)).
- **Back up before upgrades.** A new Keycloak or TwerkOS version can migrate the schema at its first
  start.

## How the nodes share state

- **Sessions are persistent.** Keycloak 26 stores user and client sessions in the database and loads
  them into memory on demand. A node that restarts, or a whole cluster that restarts, loses no sessions.
- **The caches are distributed and find each other through the database.** Nodes discover each other
  with `jdbc-ping`, the default, which uses the same database, so no multicast or extra discovery
  service is needed. They talk on port 7800, encrypted with TLS by default. Allow that port between
  nodes only. Clusters that share a database merge unless they have different cluster names
  ([Configuring distributed caches](https://www.keycloak.org/server/caching)).
- **Session affinity is optional.** Any node can continue a sign-in that another node started. See
  [Configuring a reverse proxy](https://www.keycloak.org/server/reverseproxy) for the proxy
  headers, the paths to expose, and affinity.
- **TwerkOS's background work is safe on many nodes.** Every node runs the webhook outbox, the
  migration jobs and the purge, and each piece of work is claimed in the database first:
  - Webhook deliveries are row-locked with `SKIP LOCKED`, so no delivery is posted twice.
  - A migration is held by one node at a time under a lease. If that node dies, another node resumes
    it when the lease expires (a minute).
  - Writes that must not race, such as refresh-token rotation, take row locks.
- **Hostnames reach the other nodes within seconds.** A hostname added to an environment is re-read
  by every node every 15 seconds (`KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_HOST_RELOAD_SECONDS`).

## The edge

- **Point every hostname at the load balancer:** the admin hostname (`KC_HOSTNAME`) and each
  environment's hostname and aliases.
- **Terminate TLS at the proxy.** Set `KC_HTTP_ENABLED=true` and `KC_PROXY_HEADERS=xforwarded` (or
  `forwarded`), and make sure the proxy overwrites those headers from clients
  ([Configuring the hostname](https://www.keycloak.org/server/hostname)).
- **Keep the master realm on the admin hostname.** Refuse `/realms/master`, `/admin/master` and
  `/admin/realms/master` on environment hostnames ([docker.md](docker.md)).
- **Keep the management port (9000) private.** It serves health checks and metrics, and is for the
  load balancer and your monitoring only.

## Health, upgrades and observability

- **Health:** `GET :9000/health/ready` for routing and `GET :9000/health/live` for restarts
  ([Tracking instance status with health checks](https://www.keycloak.org/observability/health)).
- **Rolling updates:** for a patch release, replace nodes one at a time. Before any other upgrade,
  `kc.sh update-compatibility` says whether a rolling update is possible or the cluster must stop
  ([Checking if rolling updates are possible](https://www.keycloak.org/server/update-compatibility)).
- **Metrics:** `metrics-enabled` is a build option, and the published image is built without it. Set
  `KC_METRICS_ENABLED=true` and start without `--optimized`, or build your own image from ours
  ([Gaining insights with metrics](https://www.keycloak.org/observability/configuration-metrics)).
- **Logs:** write them to the console as JSON (`KC_LOG_CONSOLE_OUTPUT=json`) and collect them from
  there ([Configuring logging](https://www.keycloak.org/server/logging)).

## Sizing

Start with two nodes and grow with load. Keycloak publishes CPU and memory figures per sign-in rate
and per stored session, and sets the JVM heap from the container's memory limit
([Concepts for sizing CPU and memory resources](https://www.keycloak.org/high-availability/concepts-memory-and-cpu-sizing)).
Password hashing is the main CPU cost, so plan for your peak sign-in rate.

## Secrets

- **The bootstrap admin is temporary.** Replace it with a permanent admin after the first start.
- **Pass the database password and other secrets from your platform's secret store,** not from files
  in the image.
- **The WorkOS API key used by a migration** is stored encrypted, and deleted when the migration
  finishes ([migrating-from-workos.md](migrating-from-workos.md)).

## Further reading

- [Configuring Keycloak for production](https://www.keycloak.org/server/configuration-production)
- [Running Keycloak in a container](https://www.keycloak.org/server/containers)
- [High availability and scaling](https://www.keycloak.org/high-availability/introduction): single
  and multiple clusters, including multi-site
- [The Keycloak Operator](https://www.keycloak.org/operator/basic-deployment), for Kubernetes
- [All configuration options](https://www.keycloak.org/server/all-config)
