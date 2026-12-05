# Share interface (`ShareProvider`)

A read-only [content provider](https://developer.android.com/guide/topics/providers/content-providers) through
which a program running as Android's shell user (`adb shell`, uid 2000) on this head unit can read the trip and
charging data Trip Recorder NG has recorded, routes included. Nothing is sent over the network; this only answers
a local `content://` query made on the same device.

This is a contract, not the database: every column here is mapped from the app's own storage inside
`ShareProvider`, so the database is free to change without breaking a reader. The source is `ShareProvider.java`,
`ShareQuery.java` (the parameter parsing and a few small derived values), `ShareAnalysis.java` (the point-based
trip figures below), and the `Prefs.shareShell` switch.

## Turning it on

Setting > Backup and export > **Share trip data with the shell user**. Off by default. The switch only exists in
the app; there is nothing to configure on the provider's side.

## The access rule

Checked in `ShareProvider.query()`, before anything else, in this order:

1. The caller's uid (`Binder.getCallingUid()`) must be `2000` (`Process.SHELL_UID`). Anything else, including the
   app's own process, gets a `SecurityException`. There is no special case for the app itself.
2. The switch above must be on, or the query gets a `SecurityException` with the message `sharing is off`.

A bad parameter (a `limit` out of range, a value that is not a number, a missing required id) throws
`IllegalArgumentException`. An unknown path answers `null`.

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

A trip or charge still being recorded is included in `trips` / `charges`, and is answered again, with a later
`last_update_ms`, as it grows. Polling `trips`/`charges` with `since` set to the last `newest_update_ms` seen, and
`ids` now and then to notice a deletion, is enough to keep a mirror of the data up to date without re-reading
everything.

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
column uses (an energy price, the currency), or the one-time backfill of `seconds_above_100` / `climb_m` /
`descent_m` / `kwh_per_100km_by_band` on an older trip finishing. `since`/`newest_update_ms` polling alone would
never notice any of these, since no row's own `last_update_ms` moves; a reader that sees `computed_ms` change
should reread the lists (or at least the computed columns) to pick up the new values.

A new build's first start is the one trigger above that does not reach every computed column: `score`,
`advice`, `distance_source` and every computed column of `charges` are worked out fresh on every query, so a
build with different logic for them takes effect immediately. `seconds_above_100` / `climb_m` / `descent_m` /
`kwh_per_100km_by_band` are worked out once and kept (see the paragraph above the `trips` columns table); once a
trip has them, a later build does not redo them, so a logic change to those four only reaches a trip that did
not have them yet when that build first ran.

`computed_ms`, `cost_shown`, `advice_types`, `speed_bands` and the new `trips` columns below only add to the
contract -- nothing existing changed meaning or went away -- so `schema` (in `info`) stays 1.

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
| `cost_shown` | int (0/1) | Whether the app shows a cost at all (`Cost.enabled`). While 0, a reader should hide `cost_total` / `cost_driving` / `cost_electric` / `cost_fuel` and a charge's `cost` the same way the app does. |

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
| `drive_kwh`, `drive_s` | real | Energy and time of the driving alone (parking of 5 minutes or more left out), as last worked out by `DriveSplit`; null until that has run for this trip. |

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

`cost_total`, `cost_driving`, `cost_electric`, `cost_fuel` and a charge's `cost` all go by `info.cost_shown`: hide
them the same way the app does while it is 0 (today it never is, but the column exists so a reader does not have
to assume that stays true).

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
