# NuisanceMaps database CronJobs

The city query warmup runs at 03:45, 11:45, 15:45, 19:45, and 23:45 UTC and
skips starts more than 10 minutes late. These slots avoid the usual ERCOT job
windows. Check backup runtimes, particularly the Friday full backup, before
deployment.

The locale summary refresh runs daily at 05:30 Central, before the 11:45 UTC
warmup. Before deployment, verify the refresh follows the usual import window.
Each CronJob prevents overlapping runs of itself. If the refresh is delayed
or fails, the warmup can use the last successful summary.

The warmup reads New York and Chicago's centers from `locale.location`, the
same data `/init` supplies to the map. Each run derives the rounded phone and
desktop query boxes from those centers at the initial city zoom.

The API deployment and warmup CronJob each set `VITE_MAX_DATA_RECORDS` in
their container environment. Both default to 10,000 records per query.

Use the API image built with `DatabaseJobApplication`. From the repository root,
render the manifests with the registry in `IMAGE_REPO` and apply them to the
intended cluster.

```sh
: "${IMAGE_REPO:?Set IMAGE_REPO to the API image registry}"
for manifest in ops/deploy/production/jobs/*-cronjob.yml; do
    envsubst '${IMAGE_REPO}' < "$manifest" | kubectl apply -f -
done
```

For cutover, keep the import worker scaled down while testing the refresh Job.
Check for the completion log and confirm the API's `/init` reads the summary.
Deploy the worker version that omits its old refresh timer before resuming
imports. The refresh uses the existing PostgreSQL command, which can block
readers while it runs.

```sh
kubectl -n crimemap create job --from=cronjob/locale-summary-refresh locale-summary-refresh-check
kubectl -n crimemap logs -f job/locale-summary-refresh-check
kubectl -n crimemap create job --from=cronjob/city-query-warmup city-query-warmup-check
kubectl -n crimemap logs -f job/city-query-warmup-check
```
