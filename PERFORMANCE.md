# Airport Shuttle performance checks

## Running locally

Use `npm run build` to package the Java server and all three web apps. Run `npm run test:scale` on a development machine with Python 3, MySQL 8+ server and client tools, and a JDK including `jcmd` on the path. Allow several gigabytes of temporary disk space and several minutes for setup. The benchmark runs a private MySQL server on loopback, builds its own data under a temporary directory and removes it on exit.

For a short smoke test use `npm run test:scale -- --batches 1 --seconds 10`. Each batch adds 20,000 completed rides. The full test adds 100 batches plus 300 active rides and signs in 500 separate test accounts. To compare compatible builds, save the old packaged JAR outside the build directory before rebuilding and pass `--baseline /path/to/old.jar`. Use builds with compatible schemas. Each JVM signs in its own test sessions. For a longer memory check use `--seconds 3600`.

The comparison warms each JVM with 1,200 reads and runs six synchronized rounds at each concurrency, repeating the sequence three times by default. Use `--repeats 1` for a single pass. Each group contains 60% passengers, 30% drivers and 10% dispatchers. It measures authenticated reads of trips, queue pages and notifications on localhost. A separate run exercises the combined passenger endpoint and active dashboards. The load generator checks HTTP results and response structure. Heap samples use forced garbage collection, which briefly pauses the test JVM.

To exercise crash recovery run `python3 -B scripts/reliability.py --recovery --pools 8`. This requires `pgrep` and targets only the direct Java child of a newly created test supervisor.

## Operational behavior

- Dispatcher **System health** checks every 30 seconds while visible. A failed refresh marks the last snapshot stale. The warning state covers connection waits, three or more server errors or ten or more slow requests in the last minute.
- The dispatcher dashboard caches drivers and vehicles for 30 seconds between automatic updates. Local edits invalidate that cache. The backend invalidates its location directory on new locations and caches up to 64 successful route geometries between saved places for two minutes. Live GPS positions are excluded.
- Driver location sharing requests lower accuracy when hidden or stationary. Moving updates are spaced by at least eight seconds and stationary updates by 30 seconds, subject to browser scheduling and available GPS fixes.
- Background startup and the iMac launcher supervise the JVM. A failed process gets up to five retries with delays of 2, 4, 8, 16 and 32 seconds. Five minutes of uptime resets the retry budget. Intentional stops use the supervisor PID. Foreground startup and machine reboot are outside this recovery mechanism.
- Deploy the backend before publishing the updated Passenger UI because it calls `/api/trips/passenger-live`. The iMac NGINX configuration revalidates app pages and gives fingerprinted assets a one-year immutable cache lifetime. Firebase hosting has separate cache settings.

## Local observations

The large fixture had 2,000,000 historical trips and 300 active trips. MySQL used the status and pickup index, estimating 302 rows for the simplified active queue lookup. It still sorted the matching rows. The plan does not describe every search or report.

| Concurrent accounts | Earlier build p95 | Updated build p95 |
|---|---:|---:|
| 100 | 67.1 ms | 99.6 ms |
| 250 | 128.0 ms | 171.4 ms |
| 500 | 215.5 ms | 224.2 ms |

All reads succeeded. This first pass reused the baseline sessions for the second JVM, so the updated JVM had less warm-up. The updated dashboard workload at 500 accounts had a 215.2 ms p95. The two-minute follow-up at 100 accounts completed 31,500 reads without failures. Post-GC heap stayed between 69 and 70 MiB. Other local checks were running during part of the sustained test.

The disposable backend recovered in about seven seconds in repeated crash tests. Intentional stops held. Browser checks signed in to all three apps and exercised the Dispatcher health view at desktop and phone widths. Local NGINX served gzip-compressed hashed assets and marked app pages for revalidation.

### Repeated comparison

A separate 100,300-trip run signed in 500 accounts per JVM and warmed each with 1,200 reads. Both completed all 15,300 measured reads successfully. The table gives the median of three p95 measurements per group, in milliseconds.

| Concurrent accounts | Earlier build | Updated build |
|---|---:|---:|
| 100 | 40.6 | 46.8 |
| 250 | 92.1 | 93.1 |
| 500 | 178.8 | 192.1 |

The individual API reads did not get consistently faster. The largest groups showed considerable variation between rounds. This mix intentionally uses the same original endpoints to compare builds and leaves out the reduction in requests per screen refresh. Run the test again on production-like hardware before choosing a capacity limit. These measurements exclude external routing, real phone battery usage, sustained writes and long-lived event streams. A two-minute heap sample cannot rule out slow leaks.

### Passenger dashboard refresh

On the updated JVM with 100,300 trips, 100 concurrent passengers fetched both trips and notifications. The two original calls ran in parallel and the timer stopped after both finished. Each strategy completed 1,800 refreshes in three rounds without errors. The median of the round p95 timings fell from **83.0 ms to 37.7 ms** with the combined endpoint, about **55% lower**. This is a loopback API measurement and excludes browser rendering.

## V40 readiness run

The ten-minute local test completed 155,100 dashboard reads at 100 concurrent accounts with zero failures. The 52 post-collection heap samples ranged from 66.8 to 70.0 MiB. There was no sustained growth in this window. Other development checks ran on the same host. This run used the initial V40 package before the final roster and vehicle-lock changes. The final package was tested separately for concurrent writes, mobile layouts and recovery.

The fixture contained 100,300 trips. Median p95 across three rounds for 100, 250 and 500 concurrent users was 41.0, 98.1 and 189.6 ms before, then 40.7, 100.3 and 185.4 ms with V40. The small differences varied by concurrency. No consistent latency improvement is established. The combined passenger refresh measured 36.2 ms compared with 68.7 ms for two parallel requests. The 500-user dashboard burst measured 176.4 ms at p95.

The driver live-list query skips a payment subquery discarded by its mapper. The final Dispatcher dashboard fetches a limited roster without fetching a second full vehicle list or loading ratings and document metadata for each driver. Recheck with production-like fleet sizes before choosing hardware.
