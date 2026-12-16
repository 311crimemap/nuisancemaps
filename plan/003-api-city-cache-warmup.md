# 003 - Database warmup and materialized view CronJobs

Type: feat
Branch: feat/003-api-city-cache-warmup-memory-reduction

## Goal

* Pilot database warming for New York 311 and crime and Chicago 311 using a
  standalone Kubernetes CronJob.

* Move the refresh of `locale_category_min_max_reported_at` out of the import
  worker into a separate Kubernetes CronJob.

## Context

* The pilot needs six initial viewport-and-layer combinations, plus any
  older-report fallback queries. PostgreSQL can reuse warmed pages across
  overlapping viewports without retaining GeoJSON responses in the API heap.

* Read-only tests showed lower query times with warmer pages. An uncapped New
  York 311 city-wide query hit the 12-second timeout, so the pilot uses the
  existing bounded queries.

* The worker currently refreshes the view five minutes after startup and every
  four hours while running. Production scales the worker to zero between runs.
  New York crime's older-report fallback uses the view to find its date anchor.

## Approach

### Commit 1 — Record the production memory reductions

* Completed in `26a065b`. Set the API request to 768 MiB and limit to 1.5 GiB.
  Set production PostgreSQL `shared_buffers` to 512 MiB and
  `maintenance_work_mem` to 256 MiB. Keep `work_mem` at 64 MiB.

### Commit 2 — Add the database warmup CronJob

* Added in `07b384b`. The pilot runs at 03:45, 11:45, 15:45, 19:45, and
  23:45 UTC.

* Call the existing crime and 311 services from the one-shot command. Use the
  same default date window as the frontend, including month boundaries, the
  10,000-record cap, and the existing older-report fallback. Discard each
  service result without serializing it to JSON or populating the API response
  cache. The command runs without starting the web server or import scheduler.

* Run representative phone and desktop boxes for New York crime and 311 and
  Chicago 311. Run one combination at a time with a per-query timeout. Log
  each combination's time, result count, and older-report count. Continue after
  individual failures and report partial failures in the run summary.

* Run the standalone CronJob outside the usual ERCOT job windows. Use
  `concurrencyPolicy: Forbid`, a 10-minute late-start allowance, and a four-minute
  Job deadline. The 11:45 UTC pass follows the morning view refresh. The 03:45
  and 23:45 UTC passes leave 1 hour 45 minutes after the daily differential and
  Friday full backup start times, respectively, assuming both backups use UTC.
  Use the last successful view snapshot if an import or refresh runs late.

* On each pass, read New York and Chicago's city centers from `locale.location`,
  the same source `/init` uses for the browser. Apply zoom-12 map projection
  and outward 0.1° rounding to the map dimensions measured at browser
  viewports of 390×844 and 1920×1080. Reuse each resulting box across the
  city's pilot layers.

* Check the four calculated boxes against the first requests captured from
  the browser. Store city coordinates only in the existing locale records.

### Commit 3 — Extract the materialized view refresh

* The view refresh runs once daily at 05:30 Central. Review the refresh and
  first warmup times against the actual import window before production cutover.

* Add a separate CronJob that runs the existing `REFRESH MATERIALIZED VIEW
  locale_category_min_max_reported_at` against the NuisanceMaps database.
  Schedule it after the usual import window and ahead of the warmup. Use
  `concurrencyPolicy: Forbid`, statement and lock timeouts, and a failed Job
  status if the refresh fails.

* Test the new refresh as a one-off Job while the worker is down. Verify the
  refresh completes and the API can read the updated aggregate. Remove the
  refresh timer from `WorkerScheduleService` at cutover so the two schedulers do
  not both refresh the view. Keep the worker's import queue schedule intact.

### Pilot verification

* Compare first-load latency and PostgreSQL buffer reads before and after the
  warmup for a target viewport and one overlapping viewport that was not warmed
  directly. Measure again just before the next scheduled pass to check whether
  the four-hour interval is warranted. Record warmup duration and PostgreSQL
  and API pod memory before deciding whether to add more boxes.

* Docker dev results. All six warmup combinations completed in 1.56 s of query
  time. New York 311 older-report SQL went from 192 ms to 5 ms at the desktop
  bounds and from 47 ms to 20 ms at overlapping bounds. A roughly 40-second
  follow-up measured 7 ms and 10 ms. PostgreSQL container memory was 392 MiB
  before and 429 MiB after, while API container memory was 1,014 MiB both times.
  Repeated queries also warm the cache, so these results do not isolate the
  improvement from the job itself.

* Both packaged commands ran against the worker-free Docker test database. The
  refresh rewrote the view, a test API instance read it through `/init`, and a
  blocked refresh exited with code 1 after hitting its lock timeout. Both
  manifests passed Kubernetes schema validation.

* With locale-derived bounds and direct service calls, the packaged warmup
  completed all six queries against the Docker dev database in 3.91 s.
  All 173 API tests passed.

## Scope control

* Keep browser requests, GeoJSON response contracts, API response caching, and
  the materialized view definition unchanged. The two CronJobs run
  independently. A schedule offset does not guarantee that the preceding Job
  completed.

* Limit the pilot to the six combinations above. Keep Denver out pending
  plan 004. Leave the import worker's behavior unchanged apart from removing its
  refresh timer.

## Acceptance

* [x] The API and PostgreSQL memory changes are isolated in a
      deployment-manifest commit.

* [x] The packaged warmup command runs the six configured default combinations
      sequentially in Docker dev and applies the existing fallback as needed.

* [x] The warmup reads the existing locale centers, and the computed bounds
      match the four captured browser request boxes.

* [x] The packaged refresh command updates the worker-free Docker test
      database's view, the API reads it, and the worker source no longer
      schedules a refresh.

* [x] Both jobs have explicit failure and timeout behavior. The API tests pass,
      the manifests validate, and Docker dev measurements cover latency,
      buffer reads, warmup duration, and container memory.

* [ ] At production cutover, verify the two Kubernetes Jobs with the worker
      scaled to zero. Measure first-load latency and how long the benefit lasts
      before adding more boxes.
