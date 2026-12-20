# Airport Shuttle release checklist

## Who can do what

| Dispatcher workspace level | Access |
|---|---|
| Dispatcher | Trip queue, assignments, shared rides, route changes, history, ride reports and a limited driver roster |
| Manager | Dispatcher capabilities plus personnel, vehicles, driver documents, earnings, financial records, payment entry and system health |
| Administrator | Manager capabilities plus account access changes and the activity log |

Migration V40 keeps existing dispatch operators at Manager so they retain their operational tools. New dispatcher accounts default to Dispatcher. Existing passenger and driver accounts keep their original roles. The separate staff directory describes jobs and does not grant sign-in rights.

With the database on the same machine, run `npm run admin:first -- person@example.org` from the project root with the approved operator's actual email. The command refuses demo addresses and will not create a second administrator. After a reload, use **Access and activity** to change other accounts. Self-changes are disabled. The server rechecks protected operations against the database on each request. Reload a previously open tab to refresh its menus. Review existing Managers and restrict access before launch.

The log records actor ID, workspace, time, route, target and HTTP result for operational writes. For trip detail changes, consult the trip event history as well. The activity log excludes GPS streams, login credentials, uploaded files and request bodies. It starts at migration time. It is an application log written after request handling. Failure to write the log raises an alert and does not reverse a completed payout. Retain independent copies if immutable audit records are required.

## Financial reviews

In **Company finances**, compare completed fares and recorded costs with confirmed receipts minus refunds. The completion cohort includes all confirmed receipts to date for rides completed in the selected range. Cash flow uses actual confirmation dates. Payroll uses paid dates and expenses use spent dates, all in Bamako time. A refund can create a difference that requires explanation. An unmatched fare is not evidence of customer debt. Never manufacture receipts to close a difference.

`npm run finance:check` runs aggregate checks in a read-only transaction on local MySQL. Review any discrepancies against external receipts. The checks include payout allocations, missing CFA conversions, refund links, cancelled trips with retained payments, missing fares, driver availability and scheduling conflicts. The full scan belongs off the dashboard and may take time on large databases.

## Release gates

1. Run `npm run build`, `npm run test:reliability -- --recovery`, `npm run test:alerts` and `npm run finance:check`. Review the [load-test procedure](PERFORMANCE.md). Test data goes into a disposable MySQL instance.
2. Install the project's Playwright Chromium and WebKit binaries. Run `npm run test:release -- --previous /absolute/path/to/previous.jar`. This requires local MySQL binaries, NGINX, OpenSSL and the built apps. It exercises a synthetic V39 to V40 upgrade, concurrent reservation and assignment, local HTTPS and secure cookie checks, an application rollback and a return to the new JAR. A temporary certificate is verified by the Python client. The browser tests use that loopback proxy with a simulated routing service. The phone profiles exercise home, settings or history, and relevant operational pages. They cannot certify actual mobile networks, background GPS, push delivery or battery life.
3. Run `bash deploy_airport_shuttle_firebase.sh --check` to stage all three bundles without publishing or rewriting local config. Keep the previous UI releases, server JAR, server configuration and a verified database backup together. Store an encrypted backup off the host with access controlled separately.
4. Review HTTPS hostnames, certificate expiry, database isolation, cookie and CORS settings, mail delivery and reset links. The iMac launcher uses `PRODUCTION_PASSENGER_PUBLIC_URL`, `PRODUCTION_DRIVER_PUBLIC_URL`, `PRODUCTION_DISPATCHER_PUBLIC_URL` and `PRODUCTION_APP_PUBLIC_URL` with HTTPS Firebase defaults. Demo seeding stays disabled. The production database session uses UTC. Confirm report boundaries against existing data before switching from the former New York database time zone.
5. On the target host, check the backup and monitoring jobs with real production paths and permissions. The local macOS watcher reads the health endpoint and application log every minute. It distinguishes overdue or failed transactions, audit logging failures, and service problems. It alerts after three failed health checks and again on recovery. System health checks failed transactions created in the last 15 minutes and pending ones older than one hour. Verify alert delivery from a second machine before release. A local watcher cannot report loss of its entire host.
6. Release the API before the UIs. Confirm each real hostname, role login, financial totals, file downloads and alert delivery. If a release fails, pause writes, preserve logs, roll back the corresponding UIs, and switch to a compatible previous server JAR. V39 does not enforce V40 permissions, so keep old binaries isolated during recovery. Never restore over newer transactions. Restore the last verified backup to an isolated database and reconcile subsequent records before any cutover.

The release command with no previous JAR performs a fresh-install test only. The rollback drill checks application compatibility and data continuity. It does not reverse Flyway migrations or publish to the iMac, GitHub or Firebase.
