# Share interface (`ShareProvider`)

A read-only [content provider](https://developer.android.com/guide/topics/providers/content-providers) through
which a program running as Android's shell user (`adb shell`, uid 2000) on this head unit can read the trip and
charging data Trip Recorder NG has recorded, routes included. Nothing is sent over the network; this only answers
a local `content://` query made on the same device.

This is a contract, not the database: every column here is mapped from the app's own storage inside
`ShareProvider`, so the database is free to change without breaking a reader. The source is `ShareProvider.java`,
`ShareQuery.java` (the parameter parsing and a few small derived values), `ShareAnalysis.java` (the point-based
trip figures below), `ShareStats.java` (the Statistics and Attainment pages' own figures, below), and the
`Prefs.shareShell` switch.

## Turning it on

Setting > Backup and export > **Share trip data with the shell user**. Off by default. The switch only exists in
the app; there is nothing to configure on the provider's side.

## The access rule

Checked in `ShareProvider.query()`, before anything else, in this order:

1. The caller's uid (`Binder.getCallingUid()`) must be `2000` (`Process.SHELL_UID`). Anything else, including the
   app's own process, gets a `SecurityException`. There is no special case for the app itself.
2. The switch above must be on, or the query gets a `SecurityException` with the message `sharing is off`.

A bad parameter (a `limit` out of range, an `offset` below 0 or above 2147483647, a value that is not a number, a
missing required id) throws `IllegalArgumentException`. An unknown path answers `null`.

A permitted query writes to the app's own diagnostic log naming the path that was asked for (never the data, and
not a refused attempt), at most one line a minute for each path, with a count of how many times it was asked for
in that stretch -- so steady polling cannot fill the log, while the user can still tell whether and when
something has been reading through it.

A query's `projection` (the columns asked for), `selection`, `selectionArgs` and `sortOrder` are all accepted but
ignored: every column documented below is always returned, in the order documented, regardless of what a reader
passes.

## Trying it

From the Mac, with the switch on:

```bash
adb shell content query --uri content://org.triprecorderng.share/info
```

The `adb shell` user is uid 2000, so this is allowed once the switch is on, and refused (a `SecurityException` in
the output) while it is off.

```bash
adb shell content query --uri content://org.triprecorderng.share/stats_days
adb shell content query --uri "content://org.triprecorderng.share/stats_months?limit=3"
adb shell content query --uri content://org.triprecorderng.share/attainment
```

Combining `offset` and `limit` needs one more layer of quoting: `adb shell` re-joins its arguments into one line
and hands that whole line to a shell over there too, so a bare `&` between two parameters starts a background
job on the device instead of reaching the query string. Quote the whole remote command as one argument so the
`&` stays inside the inner quotes:

```bash
adb shell 'content query --uri "content://org.triprecorderng.share/stats_days?offset=2&limit=1"'
```

## Paths

| Path | Parameters | Rows |
| --- | --- | --- |
| `info` | none | one row: see below |
| `trips` | `since` (ms, default 0), `limit` (default 500, at most 1000) | trips with `last_update_ms` greater than `since`, ordered by `last_update_ms` then `id` |
| `charges` | `since`, `limit` (same as `trips`) | the same paging over charges |
| `points` | `trip` (required), `after` (ts, default 0), `limit` (default 500, at most 5000) | a trip's recorded points with `ts` greater than `after`, ordered by `ts` |
| `events` | `trip` (required) | a trip's hard acceleration / braking events, ordered by `ts` |
| `event_types` | none | what an event's `type` means |
| `charge_points` | `charge` (required), `after`, `limit` (same paging as `points`) | a charge's recorded points |
| `ids` | none | `kind` (`"trip"` or `"charge"`) and `id`, for every trip and charge that exists |
| `advice_types` | none | `code` and `text`, the English text behind each code `trips.advice` can hold |
| `speed_bands` | none | `index` and `name`, the speed bands of `trips.kwh_per_100km_by_band`, in order |
| `stats_days` | `offset` (default 0), `limit` (default 500, at most 1000) | one row for every calendar day with at least one trip, oldest first, at most `limit` rows after skipping `offset` |
| `stats_months` | `offset`, `limit` (same as `stats_days`) | the same, one row per calendar month |
| `attainment` | none | one row per figure listed under "An `attainment` row" below |

A trip or charge still being recorded is included in `trips` / `charges`, and is answered again, with a later
`last_update_ms`, as it grows. Polling `trips`/`charges` with `since` set to the last `newest_update_ms` seen, and
`ids` now and then to notice a deletion, is enough to keep a mirror of the data up to date without re-reading
everything.

That is not enough for `stats_days`, `stats_months` and `attainment`: they are worked out from all trips at every
query, and their rows for past days change without any row of theirs saying so -- when a trip is added, changes or
is deleted (deleting an older trip need not move `newest_update_ms`), when `computed_ms` moves, and when the head
unit's time zone changes (every trip is placed again, and nothing in `info` moves). Re-read them whenever
`info.trips`, `newest_update_ms` or `computed_ms` changes and when the time zone changes, or simply on every
refresh.

`since` and `after` keep only rows strictly greater than the value given. Two rows can share the exact same
`last_update_ms` or `ts`; if a page's `limit` cuts off in the middle of such a tie, resuming with that same value
skips whatever was left of the tie, since it is no longer strictly greater. Rare, but a reader that cannot afford
to miss a row should re-request starting from the last value it saw (not strictly past it) and ignore rows it has
already read, rather than always moving strictly forward.

Paging uses the database's existing indexes: `points_trip` (`points` on `trip_id, ts`), `charge_points_id`
(`charge_points` on `charge_id, ts`) and `events_trip` (`events` on `trip_id, ts`). The limits keep one answer well
under the 2 MB Android allows between apps.

`info.computed_ms` is the time (ms) of the last change that can change a computed column of `trips` or `charges`
for a row already recorded, without that row's own `last_update_ms` changing: a new build's first start (its
computed columns may be worked out differently from an older build's), a change in Setting of anything a computed
column uses (an energy price, the currency), or a one-time backfill on older trips finishing (`seconds_above_100` /
`climb_m` / `descent_m` / `kwh_per_100km_by_band`, or the driving/parked split `drive_kwh` / `drive_s` that
`driving_s`, `parked_s`, the energy split and `kwh_per_100km` follow). `since`/`newest_update_ms` polling alone would
never notice any of these, since no row's own `last_update_ms` moves; a reader that sees `computed_ms` change
should reread the lists (or at least the computed columns) to pick up the new values.

A new build's first start is the one trigger above that does not reach every computed column: `score`,
`advice`, `distance_source` and every computed column of `charges` are worked out fresh on every query, so a
build with different logic for them takes effect immediately. `seconds_above_100` / `climb_m` / `descent_m` /
`kwh_per_100km_by_band` are worked out once and kept (see the paragraph above the `trips` columns table); once a
trip has them, a later build does not redo them, so a logic change to those four only reaches a trip that did
not have them yet when that build first ran.

`computed_ms`, `cost_shown`, `min_mode_km`, `currency`, `advice_types`, `speed_bands`, `stats_days`,
`stats_months`, `attainment` and the new `trips` columns below only add to the contract -- nothing existing
changed meaning or went away -- so `schema` (in `info`) stays 1.

## Left out on purpose

Two columns the `trips` table stores are not in the contract, because they are not facts about a trip, only
running state kept so the app can carry on mid-trip after a restart:

- `journey_acc` -- km counted so far from the car's own journey (trip) counter.
- `journey_last` -- the last reading of that counter.

Everything else the app stores for a trip, a charge, a point, a charge point or an event is in the contract
below.

## Columns

### `info` (one row)

| Column | Type | Meaning |
| --- | --- | --- |
| `schema` | int | This contract's version, starting at 1. A change that only adds a column or a path keeps the number; anything that changes or removes an existing column raises it. |
| `app_version` | text | This build's version name (`PackageInfo.versionName`). |
| `trips` | int | Row count of the `trips` table. |
| `charges` | int | Row count of the `charges` table. |
| `points` | int | Row count of the `points` table. |
| `charge_points` | int | Row count of the `charge_points` table. |
| `events` | int | Row count of the `events` table. |
| `newest_update_ms` | int | The largest `last_update_ms` over trips and charges, 0 if there is neither. |
| `recording` | int | 1 while a trip is open right now, else 0. |
| `computed_ms` | int | See above. |
| `cost_shown` | int (0/1) | Whether the app shows a cost at all (`Cost.enabled`). While 0, a reader should hide every cost figure in this contract: `cost_total` / `cost_driving` / `cost_electric` / `cost_fuel`, a charge's `cost`, `stats_days` / `stats_months`' `cost` and `attainment.total_cost`. |
| `min_mode_km` | real | The least distance in a mode (hybrid, electric) for a figure over it to mean anything (`TripEnergy.MIN_MODE_KM`). Used by `l_per_100km_hybrid` and `attainment`'s own `fuel_economy_hybrid`; `attainment`'s `best_fuel_economy` uses a different, fixed minimum instead -- see there. |
| `currency` | text | What every cost figure in this contract is in (`Prefs.currency`): `trips`/`charges`' own `currency` columns, and `attainment.total_cost`'s `unit`. |

### `trips`

Raw, exactly as recorded (a value the app never recorded for that row is a null column, not zero):

| Column | Type | Meaning |
| --- | --- | --- |
| `id` | text | |
| `start_ms`, `end_ms`, `last_update_ms` | int (ms) | `end_ms` is 0 while the trip is open. |
| `ended` | int (0/1) | |
| `mode` | text | `"ignition"` or `"motion"`. |
| `distance_km` | real | The distance shown: the car's journey counter when it was available, else the speed-integrated figure. |
| `speed_integrated_km` | real | Always the speed-integrated figure (a few percent above the real distance). |
| `odo_start_km`, `odo_end_km` | real | The car's odometer at the start/end. |
| `moving_s`, `idle_s` | real (s) | |
| `max_speed_kmh` | real | |
| `soc_start_pct`, `soc_end_pct` | real | Battery percentage at the start/end. |
| `elec_start_kwh`, `elec_end_kwh` | real | The car's cumulative energy counter at the start/end (net, regeneration already subtracted). |
| `hard_accel`, `hard_brake` | int | Counts of each kind of event (see `events`). |
| `start_lat`, `start_lon`, `end_lat`, `end_lon` | real (deg) | Decimal degrees. |
| `fuel_start_l`, `fuel_end_l` | real | The car's fuel-burned counter (plug-in hybrid). |
| `ev_start_km`, `ev_end_km` | real | The car's electric-mode distance counter. |
| `hev_start_km`, `hev_end_km` | real | The car's hybrid-mode distance counter. |
| `drive_kwh`, `drive_s` | real | Energy and time of the driving alone (parking of 5 minutes or more left out), as last worked out by `DriveSplit`; null until that has run for this trip (for an older or restored trip, in the background; `info.computed_ms` moves when it finishes). |

Computed, exactly as the trip's own pages in the app show them (`Trip`, `TripEnergy` via `EnergyLoader`, `Cost`):

| Column | Type | Meaning |
| --- | --- | --- |
| `duration_s` | int | Start to end (or now), parked time included. |
| `driving_s`, `parked_s` | int | The split from `drive_s`; `driving_s` is the whole duration when the split is not known yet. |
| `avg_speed_kmh` | real | |
| `odo_delta_km` | real | `odo_end_km - odo_start_km`. |
| `energy_kwh` | real | Whole-trip net energy counter change. |
| `drive_energy_kwh`, `parked_energy_kwh` | real | The split of `energy_kwh` between driving and parked (air conditioning, the cable in). |
| `kwh_per_100km` | real | Driving only. |
| `whole_kwh_per_100km` | real | Parked time included. |
| `fuel_l`, `fuel_per_100km` | real | |
| `ev_km`, `hev_km` | real | |
| `soc_used_pct` | real | |
| `hybrid` | int (0/1) | The engine drove a good part of the way: the electric/hybrid figures below are meaningful. |
| `electric_kwh_per_100km` | real | Electric driving only; on a hybrid trip, the electric kilometres with what the engine charged added back. |
| `hybrid_l_per_100km` | real | Hybrid driving only (includes the fuel that charged the battery). |
| `charged_pct`, `charged_kwh` | real | What the engine and regeneration put back into the battery while driving. |
| `energy_traced` | int (0/1) | Whether the figures above came from the full battery-trace replay; while 0 (a very fresh hybrid trip), they are the counters-only estimate and may still refine. |
| `cost_total`, `cost_driving` | real | At the prices set in Setting (or the defaults). |
| `currency` | text | |
| `score` | real | The trip's page ring (`Stats.score`): 100 minus 5 per hard acceleration or hard braking event. Null under 0.5 km. |
| `advice` | text | The trip's page tips (`Advice.forTrip`), as stable codes joined by commas, most important first -- see `advice_types`. Empty where the page shows none (a trip under 2 km). |
| `distance_source` | text | `"trip_counter"` where `distance_km` came from the car's trip counter, `"speed"` where it is the speed-integrated figure instead. |
| `seconds_above_100` | real | Seconds spent above 100 km/h. Null under 2 recorded points. |
| `climb_m`, `descent_m` | real | The Elevation chart's summary: total climb and descent from the smoothed altitude, changes under 3 m ignored. Null without altitude. |
| `kwh_per_100km_by_band` | text | The Efficiency chart's bars: kWh per 100 km for each speed band, numbers joined by commas in the order of `speed_bands`, an empty place where a band has no value. Null where the chart shows none. |
| `cost_electric` | real | The trip page's "Electricity cost" (`Cost.elec`). Null where the page shows none. |
| `cost_fuel` | real | The trip page's "Fuel cost" (`Cost.fuel`). Null where the page shows none. |

`cost_total`, `cost_driving`, `cost_electric`, `cost_fuel`, a charge's `cost`, `stats_days` / `stats_months`' `cost`
and `attainment.total_cost` all go by `info.cost_shown`: hide them while it is 0 (today it never is, but the column
exists so a reader does not have to assume that stays true).

`seconds_above_100`, `climb_m`, `descent_m` and `kwh_per_100km_by_band` need every point of the trip, which would be
slow to work out at every query for a page of trips. They are worked out once, when the trip ends (`ShareAnalysis`),
and kept with it: null until then, and for a trip still being recorded. An older trip gets them worked out once in
the background; `info.computed_ms` moves when that finishes.

### `charges`

Raw:

| Column | Type | Meaning |
| --- | --- | --- |
| `id` | text | |
| `start_ms`, `end_ms`, `last_update_ms` | int (ms) | |
| `ended` | int (0/1) | |
| `soc_start_pct`, `soc_end_pct` | real | |
| `kwh_signal` | real | The car's own reading; null where it never gives one for that charge. The car can report exactly `0.0`, which is a real reading, not a missing one. |
| `max_power_kw` | real | |
| `gun` | int | 2 AC, 3 DC, 4 both, 0 unknown, as the car reports it. |
| `lat`, `lon` | real (deg) | |
| `partial` | int | 0 seen in full, 1 part missed, 2 only the before/after levels are known (the unit slept through it), as stored. |

Computed:

| Column | Type | Meaning |
| --- | --- | --- |
| `duration_s` | int | |
| `soc_gained_pct` | real | |
| `type_name` | text | `"AC"`, `"DC"`, `"AC+DC"` or empty. |
| `partial_flag`, `window_only` | int (0/1) | `partial` decoded into two booleans. |
| `energy_kwh` | real | The car's own signal when it gives a usable one, else the percentage gained times kWh per percent learned from this app's own trips. |
| `energy_is_estimate` | int (0/1) | |
| `cost` | real | At the electricity price set in Setting (or the default). |
| `currency` | text | |

### A point (`points`)

| Column | Type | Meaning |
| --- | --- | --- |
| `ts` | int (ms) | |
| `lat`, `lon` | real (deg) | |
| `alt` | real | GPS altitude, metres. |
| `gps_speed_kmh` | real | |
| `car_speed_kmh` | real | Null where the Vehicle data link was not giving one. |
| `bearing_deg` | real | |
| `soc_pct`, `elec_kwh` | real | Null on an older trip recorded before the battery trace was kept. |

### An event (`events`)

| Column | Type | Meaning |
| --- | --- | --- |
| `ts` | int (ms) | |
| `type` | int | 0 hard acceleration, 1 hard braking -- see `event_types`. |
| `lat`, `lon` | real (deg) | |
| `value_ms2` | real | The acceleration reached, m/s². |

### `event_types`

| `type` | `name` |
| --- | --- |
| 0 | `hard_accel` |
| 1 | `hard_brake` |

### A charge point (`charge_points`)

| Column | Type | Meaning |
| --- | --- | --- |
| `ts` | int (ms) | |
| `soc_pct`, `power_kw` | real | |

### `ids`

| Column | Type | Meaning |
| --- | --- | --- |
| `kind` | text | `"trip"` or `"charge"`. |
| `id` | text | |

### `advice_types`

| `code` | `text` |
| --- | --- |
| `acc1` | You often accelerate hard. Pressing the pedal gently and steadily makes the drive smoother and safer. |
| `acc2` | Repeated hard acceleration wears parts faster and shortens the life of the car. Build up speed gradually. |
| `dec1` | In busy traffic or at high speed, keep your speed in check and leave a generous gap to the car ahead. |
| `dec2` | Braking hard again and again wears the tires and brakes and shakes the suspension and drivetrain. Keep your distance and ease off the pedal early. |
| `speed1` | Driving fast raises the risk of a crash. Stay within the posted speed limits. |
| `speed2` | The faster you go, the narrower your view and the less time you have to react to something unexpected ahead. Keep your speed under control. |
| `energy1` | To use less energy: service the car regularly, avoid rush hour where you can, carry less load and keep the tires at the right pressure. |
| `energy2` | Steady driving at a moderate speed within the limit uses the least; going much faster or much slower costs more energy. |
| `fatigue1` | Plan breaks on long drives. If you feel tired, stop somewhere safe and rest; pushing on only adds to the tiredness and the risk of an accident. |
| `excellent` | Great driving! Keep it up. |

### `speed_bands`

| `index` | `name` |
| --- | --- |
| 0 | `0-30` |
| 1 | `30-60` |
| 2 | `60-90` |
| 3 | `90-120` |
| 4 | `120+` |

### A day or month (`stats_days`, `stats_months`)

`day` (text, `"YYYY-MM-DD"`) or `month` (text, `"YYYY-MM"`), in the head unit's own local time zone (the same
split `Stats.series` itself uses for its charts, except as below); `start_ms` (int, ms) is that day's or month's
local midnight / 1st.

Sums over the trips that started in it, with the same per-trip conditions `Stats.series` uses where its charts add
the same thing up:

| Column | Type | Meaning |
| --- | --- | --- |
| `trips` | int | How many trips started in it. |
| `distance_km` | real | |
| `drive_s` | real | The sum of `trips.driving_s` (not of `trips.drive_s`): a trip whose driving/parked split is not known yet counts its whole duration. |
| `energy_kwh`, `energy_km` | real | The trips that count for consumption: the sum of `trips.drive_energy_kwh` (not `trips.energy_kwh`) and of `distance_km`, over every trip of at least 0.5 km that has one. |
| `electric_kwh`, `electric_km` | real | The same, over the trips `Stats.electricOnly` counts as electric: a fuel reading that stayed under 0.05 L, or under 1 km driven in hybrid mode. A trip with no fuel reading is never among them. |
| `score_sum`, `scored` | real, int | Sum of `Stats.score` and how many trips had one (at least 0.5 km). |
| `cost`, `cost_trips` | real, int | Sum of `Cost.total` and how many trips had one. |
| `fuel_l`, `fuel_trips` | real, int | Sum of fuel burned and how many trips had a fuel reading. |
| `hybrid_fuel_l`, `hybrid_km` | real | Fuel and distance of the trips with a fuel reading and at least 1 km in hybrid mode (the sum itself asks this little; `info.min_mode_km` only gates `l_per_100km_hybrid` below). |
| `co2_kg`, `co2_trips` | real, int | As `Stats.co2Avoided` works out per trip, summed; **not** floored at 0 here (see below). |

Then the period's own ready figures, exactly as `Stats.series` gives them for it, null where it shows nothing (it
shows 0 there, for a continuous chart; treat a 0 denominator after summing a range the same way):

| Column | Type | Meaning |
| --- | --- | --- |
| `kwh_per_100km` | real | `energy_kwh / energy_km * 100`. |
| `electric_kwh_per_100km` | real | `electric_kwh / electric_km * 100`. Not an aggregate of `trips.electric_kwh_per_100km`, which is worked out differently. |
| `score_avg` | real | `score_sum / scored`. |
| `l_per_100km_hybrid` | real | `hybrid_fuel_l / hybrid_km * 100`, null under `info.min_mode_km` of `hybrid_km`. |

Every ready figure is the sum of its numerator over the sum of its denominator, so adding up a range of days'
(or months') sums first and only then dividing gives exactly what `Stats.series` would show for that whole
range. `co2_kg` is left unclamped per day/month for the same reason -- summable first; a reader wanting
`Stats.co2Avoided`'s own whole-history figure (never negative) should floor the sum of a range at 0 only once,
after adding it up, not floor each day/month on its own first.

The Statistics page's side card is not this rule: over the bars it shows, leaving out those at 0 or below, it gives
the total (distance, trips, cost, fuel) or the lowest (the other charts), the plain average of the bars, and the
highest.

Where a daylight-saving change falls at local midnight, the Statistics chart, for up to two weeks after it (a year
on the monthly chart), starts its bars from before the change at 01:00 instead of midnight, while these rows always
follow the real calendar day, so there the two can differ. On a day whose midnight happens twice, `start_ms` is the
second one, so the trips of that day's first hour start before it: place a trip by its local date, not by comparing
it with `start_ms`.

Reading the list: rows come oldest first and `info` does not say how many there are, so the newest ones (the last
14 days or 12 months the Statistics page charts) come last -- read up to `limit=1000` in one query, or keep paging
until a page comes back shorter than `limit`. The list is worked out afresh at every query, so a trip deleted or
restored, or a time-zone change, between two pages shifts the rows after it: read in one query where possible, or
key rows by `day` / `month` and drop any you already have.

### An `attainment` row

One row per figure listed below, so that a new one needs no change on the reading side (the page's "% driven
electric" line is not among them):

| Column | Type | Meaning |
| --- | --- | --- |
| `key` | text | Stable, e.g. `total_km`. |
| `title` | text | The English title the page shows. More than one row can share a title, where the page shows them under one heading (see "Left out on the one row" below). |
| `value` | real | Null where the page shows nothing ("--" or none). |
| `unit` | text | |
| `text` | text | Null for every row except `level` (its name). |
| `trip` | text | The trip id behind a record, else null. |
| `at_ms` | int | That trip's own `start_ms`, else null. |
| `mode` | text | `"electric"` or `"hybrid"`, the page's own prefix for some records; else null. |
| `count` | int | A row's own count, where the page keeps one; else null. |

Rows, by `key`:

- the level (`Stats.level`, `Stats.levelName`, `Stats.LEVEL_KM`): `level` (`value` the level's number starting at
  1, `count` how many levels there are, `text` the level's English name), `total_km`, `km_to_next_level` (null at
  the top level), `level_fraction` (0 to 1, how far into the current level).
- records (`Stats.records`), each with its `trip` and `at_ms`: `longest_trip` (km), `longest_drive` (s -- the
  trip with the longest driving time, `driving_s`, shown as its whole `duration_s`, as the page itself shows it),
  `top_speed` (km/h), `most_efficient` (kWh/100km, `mode` the page's own prefix or null), `most_efficient_electric`
  (kWh/100km, `mode` always `"electric"`), `best_fuel_economy` (L/100km, `mode` always `"hybrid"`), `best_score`
  (points).
- totals: `total_trips`, `total_drive_s` (s), `total_cost` (`unit` is `info.currency`), `fuel_used_l` (`count`
  the trips it is over), `fuel_economy_hybrid` (L/100km, null where the page shows "--"), `co2_avoided_kg`
  (`Stats.co2Avoided`, `count` the trips it is over), `co2_trees_per_year` (`count` null -- the same trips as
  `co2_avoided_kg`'s, not repeated on this row too).

Left out on the one row: the page's own Attainment screen shows `co2_avoided_kg` and `co2_trees_per_year` as one
row ("CO2 avoided", with the trees figure in its subtitle) -- here they are two rows sharing the one title, so
that each is its own plain figure. The same goes for `most_efficient` and `most_efficient_electric`, which the
page also shows under the one title ("Most efficient"), telling them apart only by the subtitle underneath, and for
`km_to_next_level` and `level_fraction`, both from the level card headed "Driving level".

`fuel_economy_hybrid` is **not** the same figure as `l_per_100km_hybrid` above added up over all time, even
though both sound like "hybrid fuel economy" and both need `info.min_mode_km` of hybrid distance before showing
a figure at all: `Stats.series` (and so `stats_days`/`stats_months`) counts a trip's fuel and hybrid distance in
once it has a fuel reading and at least 1 km in hybrid mode, the fuel included even where it is exactly 0; the
Attainment page's own total (`Stats.totals`) additionally requires the fuel burned to be a real, non-zero amount
(`Stats.burnedFuel`). (`best_fuel_economy` above, a different figure again, needs 10 km in hybrid mode of its
own, not `info.min_mode_km`.) All three are shared exactly as each page works them out; the difference is the
pages' own, not one this contract introduces.
