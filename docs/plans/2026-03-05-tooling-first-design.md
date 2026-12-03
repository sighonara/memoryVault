# MemoryVault — Tooling-First Design

**Date**: 2026-03-05
**Status**: Approved

## Overview

MemoryVault is a self-hosted content archival and aggregation platform — a personal RSS reader, bookmark manager, and YouTube archiver with AI interaction via MCP, a web UI, automated AWS sync jobs, and observability built in from the start. The goal is a system good enough to replace theoldreader.com, with enough polish and generality that others could use it too.

**Design strategy**: MCP tools are defined first. They serve as the living specification for the backend data model and API. Everything else is built to fulfill what those tools require.

---

## Approach: MCP Tools as the API Spec

Rather than designing the backend first and wiring AI on top, the MCP tool suite defines what the system can do. Each tool maps directly to a backend endpoint. The data model is derived from what those tools need to query and return.

---

## MCP Tool Suite (the spec)

### RSS / Feeds
- `add_feed(url)` — subscribe to an RSS feed
- `list_feeds()` — list subscribed feeds with unread counts
- `get_feed_items(feedId, limit, unreadOnly)` — browse items from a feed
- `mark_read(itemId | feedId)` — mark one item or all items in a feed as read
- `mark_unread(itemId)` — mark an item as unread
- `refresh_feed(feedId?)` — trigger sync; all feeds if feedId omitted

### Bookmarks
- `add_bookmark(url, title?, tags?)` — save a URL
- `list_bookmarks(query?, tags?)` — search and filter bookmarks
- `tag_bookmark(id, tags)` — update tags on a bookmark
- `delete_bookmark(id)` — soft-delete a bookmark
- `export_bookmarks(format?)` — export as Netscape HTML format for browser import

### YouTube Archival
- `add_youtube_list(url)` — subscribe a YouTube playlist for archival; immediately fetches metadata and queues all videos for download
- `list_youtube_lists()` — list tracked playlists with video counts, download progress, and removed count
- `list_archived_videos(listId?, query?, removedOnly?)` — browse the video archive; `removedOnly` filter surfaces videos no longer on YouTube
- `get_video_status(videoId)` — check download status, file path, and removal status for a single video
- `refresh_youtube_list(listId?)` — re-sync metadata, detect removals, queue new videos for download; all lists if listId omitted
- `delete_youtube_list(listId)` — soft-delete a tracked playlist

### Cross-cutting
- `search(query, types?)` — PostgreSQL full-text search across bookmarks, feed items, and videos with ranked results
- `getStats()` — content counts, storage used, last sync times, failure counts
- `listJobs(type?, limit?)` — view sync job execution history with status and metadata
- `getLogs(level?, service?, limit?)` — retrieve structured JSON logs from local file or CloudWatch (Phase 6)
- `get_aws_cost(billingCycle?)` — compute, storage, transfer costs per billing cycle (Phase 6)

---

## Claude Code Skills

### Install from skills.sh
These cover ground that doesn't need custom work:

| Skill                     | Source                   | Purpose                              |
|---------------------------|--------------------------|--------------------------------------|
| `mcp-builder`             | `anthropics/skills`      | MCP server design patterns           |
| `kotlin-springboot`       | `github/awesome-copilot` | Kotlin + Spring Boot conventions     |
| `python-testing-patterns` | `wshobson/agents`        | Python content processor testing     |
| `async-python-patterns`   | `wshobson/agents`        | Async patterns for content processor |
| `pytest-coverage`         | `github/awesome-copilot` | pytest for content processor         |
| `webapp-testing`          | `anthropics/skills`      | End-to-end testing guidance          |

### Custom skills to build (Phase 0)
These are project-specific and have no off-the-shelf equivalent:

- `/scaffold-entity <name>` — generates Kotlin JPA entity + Spring Data repository + service + REST controller following project package structure
- `/add-mcp-tool <name>` — adds a Spring AI `@Tool`-annotated method, wires it to the service layer, adds a stub test
- `/add-lambda <name>` — scaffolds an AWS Lambda function (Kotlin or Python) with Terraform resource block and local test harness
- `/add-content-processor <name>` — scaffolds a Python content processor module with standard interface and pytest stub

---

## Architecture

```
Claude (conversational)  →  MCP tools    →  Service layer  →  DB / S3
Angular UI               →  GraphQL      →  Service layer  →  DB / S3
External clients         →  REST API     →  Service layer  →  DB / S3
```

**Key decisions:**

- **MCP server runs inside Spring Boot** — `spring-ai-starter-mcp-server` handles the MCP wire protocol. Methods annotated with `@Tool` are automatically registered as MCP tools with JSON schemas derived from Kotlin types. No separate process, no TypeScript MCP server.
- **One service layer, three access paths** — MCP tools, GraphQL resolvers, and REST controllers all call the same service layer. No duplicated business logic.
- **GraphQL for the web UI** — Angular frontend communicates via GraphQL. The `/graphiql` playground is available in dev for ad-hoc queries.
- **Lambda for async jobs** — RSS sync, yt-dlp downloads, link health checks, and bookmark archival run as AWS Lambda functions triggered by EventBridge schedules. They write results to PostgreSQL and S3. Spring Boot reads those results.
- **Spring AI 2.0-M2** — milestone release, acceptable for a personal/portfolio project.

---

## Data Model

All primary keys are UUIDs. User-owned content uses soft deletes (`deletedAt`). Mutable entities carry a `version` field for optimistic locking.

### User
```
id (UUID), email, passwordHash, displayName
role (OWNER | ADMIN | VIEWER)
createdAt, updatedAt, deletedAt, version
```

### Tag
```
id (UUID), userId, name, color (nullable)
createdAt
```
Tags are per-user and shared across Bookmarks, FeedItems, and Videos via many-to-many join tables. `color` is for UI display; nullable and removable without impact if unused.

### Bookmark
```
id (UUID), userId, url, title
archivedAt, archivedHtmlPath (S3 key), screenshotPath (S3 key)
createdAt, updatedAt, deletedAt, version
tags → Tag[] (many-to-many via BookmarkTag)
```

### Feed
```
id (UUID), userId, url, title, description, siteUrl
lastFetchedAt, fetchIntervalMinutes, failureCount
createdAt, updatedAt, deletedAt, version
```

### FeedItem
```
id (UUID), feedId, guid (RSS guid for deduplication)
title, url, content, author, imageUrl
publishedAt, readAt (null = unread)
createdAt
tags → Tag[] (many-to-many via FeedItemTag)
```

### YoutubeList
```
id (UUID), userId, youtubeListId (external ID), url, name, description
lastSyncedAt, failureCount
createdAt, updatedAt, deletedAt, version
```

### Video
```
id (UUID), youtubeListId, youtubeVideoId (external ID)
title, description, channelName, thumbnailPath (S3 key)
youtubeUrl (canonical YouTube link)
filePath (S3 key, null until downloaded), downloadedAt, durationSeconds
removedFromYoutube (boolean), removedDetectedAt
createdAt, updatedAt
tags → Tag[] (many-to-many via VideoTag)
```

### SyncJob
```
id (UUID), userId
type (FEED_SYNC | YOUTUBE_SYNC | BOOKMARK_ARCHIVE)
status (PENDING | RUNNING | SUCCESS | FAILED)
startedAt, completedAt, errorMessage
triggeredBy (SCHEDULED | MANUAL)
metadata (JSONB — flexible payload per job type)
```

### AwsCostRecord
```
id (UUID), billingCycleStart, billingCycleEnd
computeCostUsd, storageCostUsd, transferCostUsd, totalCostUsd
fetchedAt
```

---

## Testing Strategy

Testing is first-class, not an afterthought. Every phase ships with scripts that exercise the running system.

### Test layers
- **Unit tests** — JUnit 5 + MockK for services and MCP tools
- **Integration tests** — TestContainers with real PostgreSQL; tests the full service → DB round trip
- **MCP tool tests** — invoke each `@Tool` method directly and assert response shape
- **Smoke tests** — `scripts/smoke-test.sh` hits a running instance (local or AWS) and verifies every endpoint
- **Python tests** — pytest + coverage for the content processor

### Scripts layout
```
scripts/
├── test-all.sh              # runs all test layers
├── test-bookmarks.sh        # full bookmark vertical slice
├── test-feeds.sh            # full RSS vertical slice
├── test-youtube.sh          # full YouTube archival vertical slice
├── smoke-test.sh            # quick sanity check against any running instance
├── logs.sh                  # tail and filter local logs by service/level
└── reset-db.sh              # wipe and reseed local dev database
```

### Logging
- Structured JSON logs via Logback — greppable locally, CloudWatch-compatible in production
- Log correlation IDs on every request — trace a single MCP tool call through the full stack
- `SyncJob` records provide a persistent audit trail for all Lambda runs
- `scripts/logs.sh` mirrors the `get_logs` MCP tool for terminal use

---

## Development Sequence

### Phase 0 — Tooling
- 4 custom Claude Code skills
- Spring AI MCP server skeleton (transport working, no tools yet)
- Docker Compose for local dev (PostgreSQL, Spring Boot app)

### Phase 1 — Bookmarks
Simplest domain. No async jobs, no external APIs. Validates the full stack: entity → service → MCP tool → talking to Claude about your bookmarks.

### Phase 2 — RSS / Feeds
The theoldreader replacement. Introduces the Lambda pattern for scheduled fetching. Validates the async job architecture.

### Phase 3 — YouTube Archival
Most complex: yt-dlp, S3 storage, long-running downloads. Built on Lambda patterns proven in Phase 2.

### Phase 4 — Cross-cutting
PostgreSQL full-text search, system stats, job history tracking with SyncJob entity, structured logging with local file reader and CloudWatch stub. AWS cost tracking deferred to Phase 9F.

### Phase 5 — Web UI + Auth
JWT authentication (jjwt, BCrypt), Spring for GraphQL (schema-first), Angular 21 frontend (zoneless, Angular Material, NgRx Signal Store, Apollo Angular, graphql-codegen). Pages: login, feed reader, bookmarks, YouTube archive, admin (jobs/logs/stats), global search. Auth interceptor handles token injection and redirects to login on 401/403.

### Phase 6 — Bookmark Management
Folder hierarchy (adjacency list with cycle detection), full bookmark manager UI (two-panel tree + list), browser bookmark ingestion via CLI commands generated in the UI (Chrome, Brave, Firefox, Safari), conflict resolution with preview/commit flow, Netscape HTML export with folder structure, pending ingest notification banner. See `docs/plans/2026-03-11-phase-6-bookmark-management.md`.

### Phase 7 — Mirror OldReader Functionality
Feed categories (single-level with "Subscribed" default), OPML import/export, full feed management UI (add/delete/move feeds, create/rename/delete/reorder categories), reader enhancements (list/full view toggle, newest/oldest sort, scroll-mark-as-read, manual read/unread, mark-category-read, "All Items" view), user preferences persisted on User entity. Stubs for starred articles, API keys, and OAuth (tables + commented-out code). See `docs/plans/2026-03-16-phase-7-mirror-oldreader-design.md`.

### Phase 8 — Real-Time Updates
WebSocket + STOMP with lightweight signals (client refetches on signal). Spring ApplicationEvents → WebSocketEventRelay → STOMP broker → Angular client. Five event types: feed sync completion, job status changes, video download status, bookmark ingest ready, cross-tab content sync. JWT auth on STOMP CONNECT. Simple in-memory broker now, external broker (Amazon MQ) on AWS later. See `docs/plans/2026-03-29-phase-8-real-time-updates-design.md`.

### Phase 9 — Infrastructure
Terraform, GitHub Actions CI/CD, production AWS deployment (EC2, RDS, S3, Lambda, EventBridge). AWS Cognito auth swap (CurrentUser abstraction is already in place), CloudWatch log retrieval (LocalLogService/CloudWatchLogService interface), AWS cost tracking (CostRecord entity with JSONB per-service breakdown, daily refresh via Cost Explorer API, admin UI card, MCP tool). Six sub-projects: 9A AWS Foundation + Terraform, 9B CI/CD Pipeline, 9C AWS Service Implementations, 9D Cognito Auth Swap, 9E Lambda Scheduling + Video Worker, 9F Cost Tracking. Sub-projects shipped; see `docs/plans/2026-04-03-phase-9-infrastructure-design.md`.

**Reopened defect (found 2026-11-12) — prod logs never reached CloudWatch.** The `/memoryvault/app` log group had 0 bytes and no streams since deployment, so the prod Admin → Logs tab could never show anything and container logs were lost on every redeploy. Three causes, fixed on `fix/prod-logging`:
- `logback-spring.xml` read `memoryvault.logging.path` with a plain `<property>`, which only sees JVM system properties. Prod therefore logged to `/home/memoryvault/.memoryvault/logs` inside the container instead of the bind-mounted `/app/logs` (host `/var/log/memoryvault`, tailed by the CloudWatch agent). Fix: `<springProperty>` + `memoryvault.logging.path=/app/logs` in `application-prod.properties`.
- The host mount was root-owned (755) while the container runs as a non-root user with an unpinned UID. Fix: pin UID/GID 10001 in the Dockerfile; deploy workflow, `ec2-deploy.sh` and `user_data.sh` `chown` the host dir before `docker run`.
- `CloudWatchLogService` parsed `@timestamp` with `Instant.parse`, but Logs Insights returns `yyyy-MM-dd HH:mm:ss.SSS` (UTC, no zone) — every row was dropped at DEBUG level. Fix: parse the Insights format; parse failures now log at WARN.
- Also: rolled log files now go to `archive/` so the agent's `*.log` glob does not re-ship each day's file.
- **Verified in prod 2026-11-15 (after #18/#19 deployed):** container runs as UID 10001; `/var/log/memoryvault/memoryvault.log` is owned by 10001 and growing; nothing written to the container home dir; `/memoryvault/app` has a stream for the instance; Logs Insights extracts `level`/`logger`/`message`/`thread`; the Admin → Logs tab shows entries (confirmed in the browser).
- **Follow-ups (fixed on `fix/log-format-followups`):** (1) `LOG_PATH` was context-scoped, so LogstashEncoder wrote `"LOG_PATH":"/app/logs"` into every event — now local scope. (2) The agent's `timestamp_format` had no `%f`, so every CloudWatch timestamp was whole seconds (`.000`) and same-second lines lost their order. Logback now writes a fixed UTC timestamp with exactly 3 fractional digits, and the agent parses `%Y-%m-%dT%H:%M:%S.%f` with `timezone: UTC`. The agent change is in `user_data.sh`, so it reaches prod only with the next `terraform apply` (instance replacement); until then the old format still matches the new timestamps at whole-second precision.

### Phase 10 — Cross-Platform Video Backup
Internet Archive as the built-in primary backup target for all archived YouTube videos. Dedup before upload (search IA by video ID), throttled sync job (10/day), daily health checks (3 consecutive failures → LOST → failover to secondary). Pluggable provider interface supports secondary providers (Rumble, etc.) as failover. EncryptionService (shared `crypto/` package) for provider credential storage (AES-256-GCM). Shield icons on YouTube page show backup status. Code shipped; see `docs/plans/2026-04-23-phase-10-cross-platform-video-backup-design.md`.

**Reopened defect (found 2026-11-12) — backup jobs have never run in prod.** `memoryvault.backup.upload-cron` and `memoryvault.backup.health-check-cron` default to `-` and nothing enables them on AWS; prod's startup log shows `Job 'backup-upload' registered but not scheduled (cron disabled)` (same for `backup-health-check`). No Internet Archive upload or health check has run since Phase 10 deployed. **Fixed on `fix/enable-backup-jobs-in-prod`:** both crons set in `application-prod.properties` to the Phase 10 design defaults (upload `0 0 */6 * * *`, health check `0 0 6 * * *`, UTC), in-process via `SpringJobScheduler` (records each run as a `SyncJob`) rather than EventBridge/Lambda — code-only, no `terraform apply`; guarded by `ProdBackupScheduleConfigTest`. Phase 11's `memoryvault.billing.video-purge-cron` got the same treatment on the Phase 11 branch (see Phase 11 status).
- **Actual impact so far: none.** Checked 2026-11-17: prod has 1 user and no feeds, bookmarks, YouTube lists, videos, backup providers or backup records, so there was nothing to back up (and the "backlog" previously predicted here does not exist). With no PENDING/BACKED_UP records both jobs are no-ops that record a successful `SyncJob` with zero counts.
- **To actually back anything up:** create an Internet Archive account, generate its S3 API keys (access + secret), and add them as a provider in Admin → Backup. Only needed once YouTube content is archived in prod.
- **Unverified until the first real upload:** the IA upload path (S3 `getObject` stream → `HttpRequest.BodyPublishers.ofInputStream` PUT to `s3.us.archive.org`) has never run against archive.org. The body has no known length, so it is sent chunked without `Content-Length`; S3-style APIs often require that header on PUT. Watch the first upload's `SyncJob`/logs; if it fails this way, pass the S3 object size and use a sized body publisher.

### Phase 11 — Public Self-Signup & Subscription Billing
Open self-service account creation via Cognito email verification, gated behind Stripe subscription billing (Free / Premium / Archive tiers). Free: 100 feeds, bookmarks, search, no video. Premium ($3/mo or $30/yr): unlimited feeds + YouTube archival up to 20h at 1080p. Archive ($10/mo or $90/yr): up to 100h of video. Metered per-GB billing was intentionally avoided — hours-based tiers are simpler for users to understand and yt-dlp is capped at 1080p to reduce storage variance. Includes: AOP `@TierGate` tier enforcement, Stripe Checkout/Portal, grace-period video purge on cancellation, admin user management. See `docs/plans/2026-05-08-phase-11-public-self-signup.md` for implementation plan.

**Status (2026-11-12): code complete on `feature/phase-11-public-self-signup`, NOT deployed.** All 13 plan tasks implemented; 374 backend + 93 frontend tests pass (2026-11-18, after merging master's #18–#22). Updated 2026-12: master's #23 merged in, plus the account and admin hardening below. Remaining before merge/launch:
- ~~**Blocker — scheduled jobs never run in prod.**~~ Resolved. The Phase 10 backup crons were enabled on master (#22). On this branch `memoryvault.billing.video-purge-cron` is set in `application-prod.properties` to daily `0 0 4 * * *` UTC — the design only said "daily"; 04:00 keeps it off the backup upload hours (00/06/12/18) and off 06:00, so it never deletes a file mid-upload and three jobs never queue on the 2-thread scheduler pool. In-process via `SpringJobScheduler` (no EventBridge, no `terraform apply`); guarded by `ProdBillingScheduleConfigTest`, including a no-collision check.
- **Purge follow-up (non-destructive, not yet fixed):** `VideoPurgeService.purge()` sets the subscription to `CANCELLED` even if some `storageService.delete` calls failed, so it leaves `GRACE_PERIOD` and those files are never retried (they stay in S3 and keep costing storage). Its log line also reports `count=videos.size` (attempted) rather than files actually purged. Fix: only mark `CANCELLED` when every delete succeeded, and log the real count. Further purge correctness issues are covered by the security & billing review below.
- **LAUNCH BLOCKER — security & billing review (2026-11-18).** A full security scan of the application and AWS setup found issues that must be fixed before public signup opens (before Phase 11's `terraform apply`). Details are kept in a private report outside this public repository; fixes will land as separate PRs. Do not open signup until the review's fix list is complete.
  - Application hardening shipped on master (#23, 2026-11-25) and is merged into this branch.
  - Phase 11 account and admin hardening done on this branch (2026-12): new signups are always viewers, emails are unique regardless of case, deactivated accounts get a clear 403, user administration is owner-only with denials logged, production requires the Stripe webhook signing secret, scheduled sync runs in the background (202/409) with bounded parallelism, and the client reads the user's id and role from `/api/me`.
  - Still pending before launch: billing correctness review, the Settings page, and the infrastructure items (Terraform/Cognito).
  - **Deploy order:** production now refuses to start without `STRIPE_WEBHOOK_SECRET` (a `whsec_…` value). Put `stripe_webhook_secret` in `terraform.tfvars` and `terraform apply` before this branch deploys.
- **Phase 11 follow-ups (non-blocking):**
  - A deactivated user's open browser keeps its stored token and every call returns 403; the client should treat `{"error":"account_inactive"}` like a sign-out and show a message on `/login`.
  - Sync workers can run video downloads inline when the download queue is full (`CallerRunsPolicy`), keeping a sync run open past `memoryvault.sync.max-run-minutes`; give downloads their own bound or count them against the deadline.
  - A sync job still running when the app shuts down stays `RUNNING`; mark stale `RUNNING` jobs failed at startup.
  - The sync Lambdas report a 409 ("already running") as a function error; decide whether that should count as success.
  - E2E: `reader-categories` view-mode toggle can fail when Playwright workers change the shared seed user's preferences in parallel; run that file serially or give each worker its own user.
- **Admin refund not implemented.** Spec defines `POST /api/admin/users/{id}/refund` / `adminRefundUser`; neither exists. Build it or explicitly defer (refunds can be issued from the Stripe dashboard).
- **Stripe setup:** create Premium/Archive products with monthly + annual prices, the `/api/stripe/webhook` endpoint (signing secret), and enable the Customer Portal. Start in test mode.
- **AWS state:** add the six `stripe_*` vars to `terraform.tfvars` (they have no defaults), then `terraform plan` / `apply`. **This replaces the EC2 instance** (`user_data` changed, `user_data_replace_on_change = true`). Must happen before merge, or the signup page ships while Cognito still rejects self-registration.
- **Public-launch concerns not in the spec:** Terms of Service + Privacy Policy pages (Stripe requires them), signup abuse protection (rate limit / CAPTCHA), Cognito default email sender's low daily cap (move to SES), smoke-test coverage for `/signup`, `/billing` and the webhook route. **PII in logs:** since 2026-11-15 prod logs persist to CloudWatch (`/memoryvault/app`, 30-day retention), and the app logs user email addresses (e.g. `Login successful for email=…`, Cognito user lookups). Fine for a single owner; before public signup, review what user data is logged and either mask/remove it or cover it in the Privacy Policy and retention settings.
- ~~**Merge hygiene:** stale duplicate plan `2026-05-22-phase-11-implementation-plan.md` on master~~ — removed 2026-11-12 when master was merged into this branch (deletion reaches master when Phase 11 merges).

---

## Tech Debt

- ~~**Jackson 3.x `asText()`/`textValue()` deprecation warnings**~~ — Resolved 2026-04-23. Migrated all 27 calls across `IngestService.kt`, `LocalLogService.kt`, and `YtDlpService.kt` to Jackson 3.x `stringValue()`/`intValue()`.
- ~~**scaffold-entity skill modified in-place**~~ — Resolved 2026-04-23. Extracted entity design conventions to `docs/entity-conventions.md`; skill now references the doc.
- ~~**`download_error` column on `videos` table**~~ — Resolved 2026-04-23. V8 migration adds nullable `download_error TEXT` column. `AsyncVideoDownloader` sets it on failure, clears on success. Surfaced in GraphQL schema, YouTube UI (orange FAILED badge with tooltip), and `getVideoStatus` MCP tool.
- ~~**Cognito IDs baked into Angular bundle**~~ — Resolved 2026-04-15. `GET /api/config` now returns Cognito IDs from backend env vars; Angular fetches it via `provideAppInitializer` before bootstrap (`ConfigService`). `environment.prod.ts` no longer carries Cognito IDs. Single source of truth = terraform → EC2 env file.
- ~~**WebSocket SockJS mismatch (Phase 8)**~~ — Resolved 2026-04-19. Removed `.withSockJS()` from `WebSocketConfig.kt`; Angular client already uses raw WebSocket via `rx-stomp`. Updated integration tests to use `StandardWebSocketClient` directly.
- ~~**Admin page 401 on cost queries (Phase 9F)**~~ — Resolved 2026-04-19. Root cause: Spring for GraphQL processes queries asynchronously via `DeferredResult`. The ASYNC dispatch went through Spring Security again after the `SecurityContext` was cleared (stateless mode). Fix: `dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()` in `SecurityConfig`. Also fixed `CostRecordDto.id` type mismatch (`String` vs `UUID` scalar).
- **E2E (Playwright) suite not run in CI** — Identified 2026-11-12. CI runs only backend + frontend unit tests, so 8 of 33 E2E specs silently drifted from the UI across Phases 6–8 (fixed 2026-11-12 in `fix/reader-graphql-and-dev-scripts`). Add a CI job that starts Postgres (service container), the backend (`bootRun` or the built jar), and `ng serve`, then runs `npm run e2e`. Related: the specs run against the seed user's real data and leave test rows behind (folders, uniquely-named bookmarks each run) — a CI job on a fresh DB avoids this; locally, consider a dedicated E2E user or cleanup in `afterEach`.
- **Re-evaluate the test suites: speed and redundancy (mostly done)** — Shared Postgres container and Spring context reuse landed in #24 (local backend suite 1m37s → 53s; 16 contexts → 4). Parallel cached CI jobs (backend / frontend / Docker with layer cache, Gradle caching) and removal of unused Karma/Jasmine packages are in `chore/faster-ci`. Still open: Deploy rebuilds the image instead of reusing CI's, and the `test-graphql.sh` overlap below. Identified 2026-11-15. CI went from ~6–7 min (April) to ~8–10 min (Nov) and will keep growing with each phase (and further once E2E joins CI). Breakdown of master CI run on 2026-11-13 (9.5 min total): Docker build (verify) 4.0 min, backend tests 2.7 min, frontend `npm` install 2.1 min. Review:
  - **Duplicate Docker builds** — CI's "Docker build (verify)" builds the full image, then the Deploy workflow builds it again from scratch. Build once (push from CI, deploy the pushed tag) or cache layers (`docker/build-push-action` with GitHub Actions cache).
  - **Dependency caching** — `npm ci` and Gradle downloads on every run; confirm `actions/setup-node` / Gradle caching is actually hitting.
  - **Redundant tests** — e.g. `scripts/test-graphql.sh` re-runs `AuthIntegrationTest` and `BookmarkIntegrationTest`, which `./gradlew test` already ran in `test-all.sh`; look for overlapping integration tests that each boot a Spring context + Postgres container.
  - **Spring context reuse** — integration tests with distinct `@SpringBootTest` property sets each start a new context (and Testcontainers Postgres); consolidate config so the context cache is reused, or share one container.
  - **Parallelism** — split backend / frontend / Docker into parallel jobs instead of one serial job.

---

## Notes

- **Browser extension for two-way bookmark sync** — push bookmarks directly into browser without manual HTML import. Deferred from Phase 6.
- **Configurable conflict resolution modes** — allow users to choose between merge-with-review, auto-accept-all, or manual-only during bookmark ingest. Deferred from Phase 6.
- **Scheduled bookmark ingest** — cron-based automatic ingestion if the user's bookmark file is accessible on the same machine. Deferred from Phase 6.
- `color` on `Tag` is nullable; can be dropped in a migration if a better theming approach is chosen later.
- Multi-tenancy (`userId` foreign keys) is in from the start. SaaS path remains open if the web UI proves compelling enough.
- ~~**Cross-platform video backup**~~ — Completed 2026-04-26 as Phase 10. Internet Archive primary, pluggable secondary provider interface, throttled sync jobs, health monitoring, admin UI, shield icons on YouTube page. 15 commits, 37 new/modified files, 331 backend + 93 frontend tests passing.
- ~~**Retroactive cross-cutting concerns audit (Phases 1–7)**~~ — Completed 2026-04-19. Added loggers to 19 files, fixed 4 silent exception handlers, added mutation logging across 7 services, hardened XXE in OpmlService, path traversal in LocalStorageService, error handling for RSS/yt-dlp external calls, bounded websocketRelayExecutor queue, ingest commit idempotency guard, AdminResolver input validation. 28 files, 312 tests passing.
- **Favicon / app icon** — replace the default Angular favicon with a branded MemoryVault icon for the browser tab.
- **YouTube "Watch Later" list handling** — "Watch Later" is a special YouTube playlist with different API behavior (private, no standard playlist URL). Phase 10 or YouTube archival should account for this.
- **TheOldReader 3rd-party API compatibility** — mirror TheOldReader's API so existing mobile apps (e.g., Reeder, FeedMe) can use MemoryVault as a drop-in replacement. Includes seamless data migration from TheOldReader.
