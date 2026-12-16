# NuisanceMaps database CronJobs

The warmup reads New York and Chicago's centers from `locale.location`, the
same data `/init` supplies to the map. Each run derives the rounded phone and
desktop query boxes from those centers at the initial city zoom.


The API deployment and warmup CronJob each set `VITE_MAX_DATA_RECORDS` in
their container environment. Both default to 10,000 records per query.

The city query warmup runs at 03:45, 11:45, 15:45, 19:45, and 23:45 UTC and
skips starts more than 10 minutes late. These slots avoid the usual ERCOT job
windows. Check backup runtimes, particularly the Friday full backup, before
deployment.
