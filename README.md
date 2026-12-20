**English** | [العربية](README.ar.md) | [Русский](README.ru.md)

# Trip Recorder NG

An unofficial trip recorder for BYD cars with a DiLink head unit. It records every drive on the head unit
itself (route, speed, battery and energy use, fuel, charging sessions, cost) and shows it in screens modelled
on BYD's stock "Driving behavior" app: This Trip, My Trips, Attainment, Statistics, Charging and Tweaks, plus
Q&A and Setting pages. Everything stays on the car, nothing is uploaded. The app is in English, Arabic
(with a right-to-left layout) and Russian.

Package `org.triprecorderng`. Built and tested on one plug-in hybrid with DiLink 5.1 (Android 13). Other BYD
models and software versions may behave differently; reports and fixes are welcome.

> **Not affiliated with BYD.** "BYD" and "DiLink" belong to their owners and are used here only to say what
> the app works with. Read the [Disclaimer](#disclaimer) before installing.

## Why this exists
BYD's own trip recorder, part of the My Car app ("Driving behavior"), depends on a BYD server. BYD has applied
geo-restrictions to that server, so in the affected regions the recorder no longer works.

Trip Recorder NG fills that gap. It records the same kind of data directly on the head unit, keeps everything on
the car, and needs neither a BYD server nor a BYD account, so a geo-restriction cannot switch it off.

## Screenshots
The head unit's screen, showing the app's built-in sample trips and charging sessions.

| | |
|---|---|
| ![This Trip](docs/screenshots/01-this-trip.png) | ![My Trips](docs/screenshots/02-my-trips.png) |
| ![Trip details: route coloured by speed, events and charts](docs/screenshots/03-trip-details.png) | ![Charging details](docs/screenshots/05-charging-details.png) |
| ![Open track with: exact track in OsmAnd, road routes in other apps](docs/screenshots/10-open-track-with.png) | ![Attainment](docs/screenshots/06-attainment.png) |
| ![Statistics](docs/screenshots/07-statistics.png) | ![My Trips in Arabic](docs/screenshots/08-arabic-my-trips.png) |
| ![Trip details in Arabic](docs/screenshots/09-arabic-trip-details.png) | |

The Arabic screens are mirrored right to left in the content area, with the menu kept on the left.

## Quick start
1. Build the APK with `./build.sh` (see [Build](#build)).
2. Install it on the head unit over ADB: `adb install -r --user 0 TripRecorderNG.apk` (you need ADB access to the head
   unit; how to enable it depends on the model and software version; see [Install / update](#install--update) for `--user 0`).
3. Open the app and allow location.
4. In the car's Setting > BYD auto-start apps ("Disable background Apps"), turn **Trip Recorder NG OFF**
   (OFF = allowed to start), then restart the head unit once. Without this BYD blocks the app from starting
   by itself. This switch is reset by **every** install or update (see [Install / update](#install--update)).
5. Optional but recommended: switch on Setting > Vehicle data link, to get battery, energy, odometer, fuel and
   charging data (see [Vehicle data link](#vehicle-data-link-optional-off-by-default)). The app also asks about it
   when it is first opened after an install or an update, and again after a week while it is off.
6. Optional, with the link on: Setting > **Start without BYD's switch**, so that installs and updates no longer
   need step 4 (see [Start without BYD's switch](#start-without-byds-switch-optional-off-by-default)).

## Disclaimer
- This is an unofficial hobby project, provided as is with no warranty (see [LICENSE](LICENSE)). You install
  and use it at your own risk. It is not endorsed or supported by BYD.
- It reads vehicle data through BYD's internal, undocumented vehicle API. Any software update of the car can
  change or break that. The only things the app changes on the car are Android's data-roaming switch, the request to
  connect to BYD's cloud, the AVAS (external EV sound) switch and a modem reboot, when you press the button or turn
  on the toggle in the Tweaks tab; with **Blind-spot cameras** on it also gives itself the camera and the
  draw-over-apps permission, and, only with its cluster option, sets the car's flag for showing a window on the
  instrument cluster while that window is up; with **Start without BYD's switch** on it gives itself the permission
  to change secure settings and lists its own accessibility service in Android's settings (other apps' entries are
  left as they are); and the app itself, when you choose Install after Check for updates (it replaces itself with a
  build downloaded from this project's GitHub releases, signed with the same key).
- The optional **Vehicle data link** starts a small helper through the head unit's own debugging service on
  127.0.0.1 (loopback ADB), with a key the app creates itself. On the tested unit the car accepted that key
  without asking, which means any app on that unit could do the same; this is a property of the car, not of
  this app. Leave the link off if you are not comfortable with that. Switching it off stops the helper and
  **Forget** deletes the key.
- Do not operate the screen while driving. The app records by itself and needs no attention on the road.

## Privacy
Trips are stored in the app's own database on the head unit. Backups and exports (JSON, CSV, GPX) are written
to `Documents/TripRecorderNG`, a shared folder that any app with storage permission can read. They contain GPS
tracks, so they show where you live and drive: delete or do not share them if that matters to you. The app asks
for the INTERNET permission for loopback connections to the helper and the car's debugging service, and for
**Setting > Check for updates**. The app never goes online by itself and uploads nothing. It contacts GitHub
(`api.github.com`, and `github.com` to download a build) only when you tap Check for updates or Install; GitHub then
sees the car's IP address and the app's build name. Opening a trip in a map app (trip details) hands the trip to the app you pick.

## What it does
- A foreground service starts at boot and records trips locally (SQLite). Nothing is uploaded.
- Data source, chosen automatically (see `VehicleProvider`):
  1. BYD's vehicle API called directly,  2. the `autoservice` binder called directly,
  3. the shell-user helper (only when Setting > Vehicle data link is on, see below),
  4. **GPS only** (the fallback; trips are then detected by movement).
  The car refuses 1 and 2 to a normal app (`SecurityException: permission deny`): the readings need
  BYD's signature-level `BYDAUTO_*_GET` permissions, which only system apps can hold.
- GPS-only mode records: speed, distance, duration, route (GPS track), max/avg speed, hard
  acceleration/braking and a simple drive score. A trip starts after 3 s above 5 km/h and ends after
  3 min standing still; trips under 50 m are discarded.
- Not available in GPS-only mode: ignition state, battery %, energy counter, odometer
  (those columns show "--").
- Export: CSV (all trips) and GPX (per trip) to Documents/TripRecorderNG.
- Trip details: tapping the track opens an **Open track with** list of the map apps installed on the car
  (`MapLink`, `TrackProvider`):
  - Apps that can open GPX files, such as OsmAnd, get the trip as a GPX file and draw the **exact track**,
    off-road parts included. This is the entry to use when the route left the roads.
  - Google Maps, Yandex and 2GIS cannot open GPX or draw an arbitrary line from a link, so they get the trip as
    a driving route (start, end and up to 8 shape points as waypoints). They follow the roads between those
    points, so the list marks them "Follows roads, not the exact track" (the 186 km test trip showed 207 km in
    Maps) and they need internet on the car.
  - "Other apps" hands the GPX file to Android's own chooser (file managers and other GPX viewers).
  The list is built from what is installed; the GPX file is a temporary copy in the app's cache and is only readable
  by the app you pick.

## This Trip
The left card is what the car is doing now: the recording state, a gauge that shows the battery while the car is
parked or charging and the speed while it drives, and the state of GPS and of the vehicle data. A note under it
says what to fix when BYD blocks auto-start or the Vehicle data link is off (tap it to open Setting). The right
card is the current trip, or the last one: distance, drive time and drive score, then speed, energy and behavior, and
at the bottom what the trip has used so far (electricity in kWh, fuel in litres) and what it cost; on a trip that
burned fuel, what the whole trip used per 100 km is under the kWh and the litres. The energy tile shows the battery
left and used and the consumption: kWh/100 km with how far that is from the median of your earlier all-electric
trips, or, when the engine drove the car 5 km or more, the two figures explained under
[Consumption on a hybrid trip](#consumption-on-a-hybrid-trip). Tap the card to open the trip's details.
Source: `ThisTripPage`, `GaugeView`.

## Driving and parked time
A trip lasts while the ignition is on, so a car left parked with the air conditioning on, or with the cable in, stays
in the same trip for hours. The app tells the driving from the parking in every trip: standing still for 5 minutes or
more is parking, and shorter stops (junctions, queues) are part of the drive. What the car used while parked is shown
as **While parked** in the trip details and is left out of kWh/100 km everywhere (This Trip, My Trips, the details,
Statistics, Attainment, the driving advice); the parked time is left out of the drive time, the longest drive and the
total drive time. What the trip used in total (kWh, litres, battery, cost) still includes everything. The split is made
from the recorded samples as the trip goes and, once, for trips recorded before it existed or restored from a backup;
a trip with no saved samples keeps its whole figures. The CSV export has the drive and parked time and energy.
Source: `DriveSplit`, `Trip`.

## Consumption on a hybrid trip
The car's energy counter is net: it also goes down when the engine charges the battery and when the car
recovers energy, so one kWh/100 km figure for a trip the engine drove is misleading (the petrol kilometres count
as free). A trip the engine drove for 5 km or more is therefore shown as two figures, split by the car's own electric
and hybrid kilometre counters:
- **Electric**: kWh per 100 km driven on electricity. The energy the engine put into the battery is added back to
  the kWh used (it is estimated from the rises of the battery level while moving, at the kWh per battery point
  measured on the same trip), so charging by the engine does not make the electric driving look better.
- **Hybrid**: litres per 100 km driven with the engine running. It includes the fuel that charged the battery.

Both are estimates. Electric shows "--" when the trip has under 5 km on electricity or the battery fell by under 8
points while driving; Hybrid needs 5 km of hybrid driving. A trip the engine drove less than that is shown as an
electric trip. The totals (kWh, litres, cost) stay exact, and the plain figures are still there: what the whole trip
used per 100 km, parked time included (under the totals on This Trip and in the Consumption block of the details).
In Statistics, Consumption is the car's net kWh per 100 km of every trip and Electric leaves out the trips that
burned fuel; Fuel is the litres burned and Fuel economy is litres per 100 km of hybrid driving. In Attainment, Most
efficient is the lowest net figure of any trip and, in a second row, of the trips that burned no fuel, and Best fuel
economy is litres per 100 km of hybrid driving. Source: `TripEnergy`, `EnergyLoader`, `Stats`.

## My Trips and Charging
Both lists group the rows by day: a card per day with its date and the day's totals (trips, distance and cost; or
sessions, battery gained and energy added), and the day's rows inside it, under column captions shown once above
the list. My Trips has Export CSV in its header. On a trip's details Export GPX and Delete are in the title bar; on a charging session's details Show
place and Delete are. Source: `MyTripsPage`, `ChargingPage`, `TripDetailPage`, `ChargeDetailPage`.

## Backup and restore
Each finished trip and charging session is also written as a small JSON file (summary, track, events,
battery and energy samples) to `Documents/TripRecorderNG/backup`, so it survives an uninstall or a cleared
app. Setting has Automatic backup (on by default), Back up now and Restore from backup (adds what is
missing, never overwrites; deleting a trip or session in the app also deletes its backup file). My Trips
offers the restore button when it is empty and backup files exist. Source: `Backup`.

## Trip details
Route coloured by speed (green slow, red 130+ km/h), red/amber dots for hard braking/acceleration, and
under the map a chart of Speed, Battery, Elevation or Efficiency (kWh/100 km by speed band). Touching
a chart marks that moment on the map. Battery, Efficiency and the event dots need data recorded by
this version (older trips show speed and elevation). Source: `RouteView`, `TripChartView`,
`TripChartsPanel`, `TripAnalysis`.

## When a trip ends
A trip started by the ignition ends when the ignition reads off (5 s grace). If the ignition cannot be
read (the data-link helper is down and only GPS is left) the trip is held open instead of being closed
by the standing-still rule: it ends only if the ignition stayed unreadable for 10 minutes and the car has
stood still for 3 minutes, and its end time is then the last moment the ignition was on or the car moved.
It never ends by this rule while the car is moving, and 10 minutes without any speed data still ends it.
A trip started by movement (no ignition available) ends after 3 minutes standing still, as before. The
rules live in `TripEnd`; tested on the car by disabling the data link for 5 minutes
while parked: the trip stayed open and carried on when the link came back. Separately, an open trip is
resumed if the app restarts within 10 minutes (so a restart does not split a trip).

## Standing still
While the car is stopped a point (speed 0, battery, position) is still stored every 10 s (3 s while moving), so the
speed, battery and elevation charts have no hole at stops. With no GPS fix and the car stopped (garage) the last
known position is reused. For trips recorded before this change the speed chart draws a gap as a flat line when both
sides are at or below 5 km/h (a real data hole at speed still breaks the line), and the battery and elevation charts
join across gaps. Dragging a finger over a chart moves the cursor with the finger and shows values interpolated between
samples, including across a stretch with no samples; across a real data hole (line broken) it snaps to the nearest
sample. The efficiency chart ignores samples where the car was standing still. Source: `RecorderService`,
`TripAnalysis`, `TripChartView`.

A parked car's GPS fix wanders by tens of metres, and a long idle session would draw that as a scribble. Samples
taken while the car's speed reads under 1 km/h therefore keep the position (and altitude) of the last moving sample
when a trip is shown or exported (`TripAnalysis.holdStill`; the stored points are not changed, so older trips are
cleaned up too). A trip that never moved shows a single dot and "The car did not move"; the map never zooms in to
less than about 65 m.

## Trip distance
The distance of a trip is read from the car's own trip counter (the instrument cluster's journey
mileage, `BYDAutoInstrumentDevice.getCurrentJourneyDriveMileage`, 0.1 km steps, via the helper), added up
step by step so a restart of the counter is handled. It matched the odometer and the GPS path on the
checked trip (35.5 / 35 / 35.49 km). The recorder also integrates the speedometer value, which reads
about 4 % above the real speed (37.0 km for the same trip); that integral (`speed_km`) is only used
below 1 km, when no counter reading exists, and to estimate the part driven before the counter was first
read. A long trip refines the stored ratio (starts at 0.958). GPS is used for the route, not for distance.
Source: `JourneyTracker`. If two charging sessions follow each other at the same battery level with no trip
between them (up to 12 h apart) they are joined into one (`ChargeRecorder.repairSplits`).

## Charging
Needs the Vehicle data link: the helper reads `BYDAutoChargingDevice` (read-only getters). A session
starts when the battery-management state is "charging" (1, or 13 paused) with a cable connected and
ends a minute after that stops; the battery % is sampled along the way. On the tested unit the car
reports the state and cable type (AC/DC) but charging power and charged kWh read 0, so the energy
shown is an estimate: % gained x kWh per % learned from the trips (median of trips with at least 8 %
used; 0.32 kWh/% here). If a unit does report kWh, that value is used.
The head unit sleeps when the car is off and the app does not run while it sleeps. A session whose
start the app did not see, or with a gap of 2.5 min or more in the readings, is marked *Partial*; when
a session ends, the battery level at that moment becomes its final level (a lower reading, as when the
car is driven off, is ignored). Partial sessions show no average power.
If the unit slept through a whole charge (car off, plugged in, charged, then switched on), the app saves
the last battery level it saw (persisted) and compares it with the level at wake: a rise of 2 % or more
with a charge sign (cable connected or a charge state), or 5 % or more without one, is logged as a
"window only" session (levels before and after, times are the window, not the charge duration). A
smaller jump with no charge sign is treated as a battery recalibration and ignored. Source: `ChargeRecorder`,
`Charge`, helper protocol v2 (`chg`).

## Features taken from the stock Driving behavior app
This car is a plug-in hybrid: besides the battery, the car reports a fuel counter (litres), EV and
hybrid-mode distance counters, the fuel level and the remaining EV / fuel range. Each trip now records
the fuel and EV/HEV counters like it does the energy counter (helper protocol v3, DB v5), and This Trip
shows what the trip has used so far (electricity in kWh, fuel in litres) and what it cost. Trips from before
this update have no fuel data.
- **Cost calculator** (Setting > Energy prices: electricity per kWh, fuel per litre, currency; the
  defaults are 0.010 OMR/kWh and 0.239 OMR/L, the author's local prices, used for any price you leave
  empty so a cost is always calculated: set your own currency and prices there). Trip
  cost = energy used x electricity price + fuel used x fuel price; shown on each trip, in the My Trips
  total, as a Cost chart in Statistics (daily/monthly) and in the CSV. Charging sessions get a cost from
  the energy added. Charging losses are not included. `Cost`, `Prefs`.
- **Trip details**: the trip's cost at the top, a Consumption block (electric and hybrid figures, engine charging,
  the whole trip per 100 km, cost per 100 km), fuel used, electric/hybrid distance, idle time, time above 100 km/h
  and Driving advice (short tips picked by simple rules). `Advice`.
- **Attainment**: the driving level and the way to the next one (16 levels, stepped by recorded km),
  records (longest trip and drive, top speed, most efficient trip and most efficient electric-only trip, best fuel
  economy of hybrid driving, best drive score) and totals (trips, drive time, cost, fuel used, fuel economy, CO2 avoided: an estimate against
  a petrol car at 8 L/100 km, minus fuel burned and 0.4 kg CO2 per kWh).
- **Record route** switch (stock "Historical track"): off = new trips keep no route or event positions.
- Not possible offline: the stock app's national/city rankings and place names (they come from BYD's
  server). Not done: scoring from seat belt, A/C, turn-signal and lane-change signals.

## Auto-start reminder
BYD's own switch ("Disable background Apps") cannot be read, so the app infers it: if the system's start
broadcast did not reach the app after the last restart, auto-start is blocked; right after an install or update it is
"not confirmed yet" (BYD resets the switch then). In either case a dialog explains how to turn the switch OFF and
offers **Open BYD settings**. It is shown **every time the app is opened**: a new start of the app, or coming back
after the screen was away for more than 3 seconds (a language change or a dialog is not a new opening, and the
reminder waits 10 minutes after you went to BYD's screen from it). It is not shown while the car is
moving, nor in the first 3 minutes after a boot (the start broadcast may not have arrived yet), and it stops by
itself once a restart has started the app. A start through [Start without BYD's switch](#start-without-byds-switch-optional-off-by-default)
counts too; with that option working, the dialog only appears if a restart did not start the app. With the Vehicle
data link on and the option off, the dialog mentions it.
- **Don't show again** mutes it, but the reminder still comes back on every 15th opening of the app while
  auto-start is blocked (openings are counted from the moment you muted; the reminder dialog then offers **Show every
  time** to turn the mute off). Source: `MainActivity.maybeAutoStartAlert`, `Prefs.countMutedOpening`.
- `adb shell am start ... --ez skip_alert true` suppresses it (for testing).

## Tweaks
The Tweaks tab in the left menu holds small changes that need the shell user's rights. They are made through the
car's loopback debugging (`AdbLoopback`), the same route that starts the helper, so they need the Vehicle data link.
Each tweak is a card with a switch or a button; the **Details** button opens a sheet that explains how each one
works and lists the exact commands. The Connection card on the right shows whether the cellular internet connection
is up and validated (and roaming) and which network apps use right now (`NetStatus`; it reads Android's connectivity
state and needs the `ACCESS_NETWORK_STATE` permission). With the Vehicle data link on, the same card also
shows the mobile network (LTE, 3G, 2G or no signal) and the state of the car's two mobile connections, APN2 (the
internet one) and APN3 (BYD's), with the raw values under them. The helper reads them from the system properties
`net.lte.apn2.real_state`, `net.lte.apn3.real_state`, `gsm.network.type` and `gsm.sim.state` (request `net`, helper
protocol v5) every 30 seconds, and a line is written to the log (`modem: apn2=... apn3=... net=... sim=...`)
whenever one of them changes, so a real outage leaves its exact values behind. Source: `TweaksPage` (the screen) and
`Tweaks` (the actions).

**Data roaming**: the switch sets `settings put global data_roaming 1` or `0`. **Keep data roaming on** (off by
default) runs the "on" command again at app start, whenever the helper has just been started, and within a minute if
the setting is found off (the setting is read without special rights; the command only runs when it is not 1, at most
once a minute, 30 s after a failure). Switching roaming off also switches that option off, otherwise it would be
switched back on within a minute. Note the car's own engineering screen shows its internal flag for apn2, which can
read "disconnected" while the connection works.

**Connect to BYD cloud** runs `service call cloudmanager 1 i32 4`, which asks the car's cloud service to connect to
BYD's server over whatever network is available, whether or not the car's own mobile connection (APN3) is up, so the
BYD phone app can reach the car. It is only run when you press the button.

**AVAS (external EV sound)**: the car brings this switch back on every time it starts, and the control center's
switch is the only way to turn it off. **Turn off now** sets the same switch to off through BYD's vehicle API
(`BYDAutoEngineDevice.setEngineVoiceSimulatorState(0)`), run by a small one-shot process (`AvasTool`) under the shell
user. **Keep AVAS off** (off by default) does that when the app starts and whenever the ignition comes on, and keeps
checking for 90 seconds, because the car can bring it back shortly after it starts. At other times it leaves the
switch alone, so turning it on yourself stays on until the next start. AVAS is the car's warning sound for
pedestrians, which some regions require: check your local rules before keeping it off.

**Modem reboot**: a full modem reboot using AT commands, for when the car's mobile connection is stuck. After a
confirmation it sends `AT+CFUN=1,1` (full functionality, reset first) to the modem, the same command Engineer Mode's
AT Command Tool sends. It goes through the phone service (`service call phoneEx 45`, `invokeOemRilRequestRawBySlot`
for SIM slot 0), which the shell user is allowed to use. The mobile connection drops for about a minute. The modem is
then asked for its own LTE registration (`AT+CEREG?`, once a second for up to a minute), so the line under the button
says **LTE back after N s**, or **still not on LTE: reboot again**: after a reboot the modem sometimes registers on 2G
first, where this SIM gets no data, and a second reboot fixes it.

**Reboot automatically** (off by default) runs that reboot by itself when both mobile connections (the car's APN2 and
APN3, read from `net.lte.apn2.real_state` and `net.lte.apn3.real_state`) are down and the modem has no network type
although the SIM is loaded, for about 2.5 minutes in a row. It uses the same 30-second readings, reboots at most
3 times in a row, at least 15 minutes apart, and starts counting again once a connection is back. Anything unclear
(the properties cannot be read, the SIM is still loading) counts as "not stuck".

**Turn off daytime running lights when parked** (off by default): the lights go off while the gearbox is in P and come
back on as soon as it is not; switching the option off, or stopping the recorder, turns them back on. It acts only when
the gear changes, so a change made on the car's own settings page while parked is left alone until the gear moves. The
gear and the lights go through the helper (requests `turn` and `drl`), so it needs the Vehicle data link. Daytime
running lights are required by law in some places: check your local rules. Source: `DaytimeLights`.

**Blind-spot cameras** (off by default): while a turn signal is on, the camera on that side is shown in a window over
the other apps, next to the car's own blind-spot window (the Image app's "Triggered by Turn Signal"), and stays for two
seconds after the signal goes off, as the car's own does; a tap on it closes it. **Picture** chooses **Side view**, the
car's own side view rebuilt from its camera calibration (the ground beside and ahead of the car, the car's side down one
edge), or **Fisheye**, the camera's picture as it comes; **Fisheye while parked** shows the fisheye whenever the car is in P
(the gear comes with the helper's turn-signal reply), whatever **Picture** says. **On the instrument cluster** sends the left signal's picture
to the cluster instead of the centre screen (the right signal's stays on the centre screen); without it both go to the
centre screen. The cluster only shows one small rectangle of its display (the area the car's own window uses), so the
picture there takes the right third of that rectangle, beside the car's own (the car's own window is only there in gear D and when its Triggered by Turn Signal setting puts the left signal's window on the instrument, which the app reads from the Image app, read-only; in P, R or N, or with that setting off or on the centre screen only, ours takes the whole rectangle). With the car set to a full-screen image, ours stays off the centre screen in D at 15 km/h or less, where the car already shows the same picture. **Show cameras only within a speed range** limits the pictures to the speeds between the
two knobs of the slider under it (0 to 150 km/h in steps of 5, starting at 0 to 60; with the upper knob at the top there is no
upper limit); a missing speed reading lets the picture through, and in P the range does not apply: parked, the pictures always show. The window is titled **Left Front** or **Right Front** and has rounded corners, as the car's own windows do. The window needs two permissions, which the card asks for in one place: it shows **Needs permission** with an
**Allow** button that gives the app the camera and the right to draw over other apps (`pm grant ... CAMERA`, `appops set
... SYSTEM_ALERT_WINDOW allow`, through the loopback debugging like the other tweaks). The turn signal is read through the
helper (the car refuses to tell an ordinary app; it is read the way the car's own window reads it, from the lamps' output
`LIGHT_TURN_SIGNAL_LIGHT`, which stays on for as long as the lamps are in use, three blinks of a flick of the stalk
included, with the stalk's position as a second source; request `turn`, helper protocol
v8), so the card needs the Vehicle data link, as does the cluster option, where the helper also writes the car's
"show the head unit's picture on the instrument cluster" flag (`PANORAMA_SCREEN_PROJECTION_STATUS_IVI_TO_INS_SET`, request
`proj 1` while the window is up, `proj 2` after): the one thing the helper writes. The picture is the car's 360-degree camera
feed opened through its own camera class (`android.hardware.AVMCamera`, the CAMERA permission only) and drawn with OpenGL
at the camera's 30 frames a second; the camera is open only while the window is. The research behind it (the camera
feed, the car's own calibration, why the engine cannot serve two windows, the cluster window) is written down in
[docs/byd-internals](docs/byd-internals/README.md). Source: `BlindSpot` (turn signal, windows), `SideCamera` (camera and
drawing), `HelperLink` (the helper connection for the turn signal and the flag), `Tweaks.allowBlindSpot`.

## Updates
**Setting > Updates > Check for updates** asks GitHub for the newest release of the channel you follow. It is manual
only: the app never checks by itself. If a different build is available it offers to install it, with the list of what changed in the builds since
the installed one (taken from the releases' notes); the app downloads
the APK, checks its size and SHA-256 against GitHub's digest, checks that it is this app and signed with the same
key as the installed one, saves a backup of the trips, and then replaces itself through the car's loopback
debugging and starts again. So installing needs the **Vehicle data link** to be on, and the car to be parked. BYD
resets its auto-start switch on every install, so afterwards do the same two steps as after any update (Install /
update), unless **Start without BYD's switch** is on. The downloaded file stays in `Android/data/org.triprecorderng/files/update`. The file is streamed into the
installer (`cat file | pm install -r --user 0 -S size`, as `adb install` does, for the main user only, after which the app's copy in the
second user is removed): handing `pm install` the path failed on the
tested unit with "Failed to load asset path from fd" because the system could not read the shared-storage file.
Replacing the app ends the debugging connection the command runs in, and the shell goes with it, so the install and
the restart run detached (`nohup`, writing to `/data/local/tmp/triprecng-update.out`) and the command only waits for
that file to say it is done; a refused install is read back from it.
- **Channels.** Releases are named `stable-N` and `dev-N` (dev builds are pre-releases); `N` counts up across
  both. The installed build's name is its version name (`dev-9`; a build made on a computer is just `0.1`). **Setting > Advanced > Update channel** chooses
  which channel the check follows; choosing the other one offers its newest build straight away, which is how you
  switch between stable and dev in either direction.
- **Why the version code is always 1.** Android refuses to install a lower version code over a higher one, which
  would make going back from dev to stable impossible without uninstalling. With one version code, any build signed
  with the project key installs over any other. The cost: Android's app info shows the version name, not a number.
- **Going back from dev to stable** keeps the trips. The database is only ever extended (new tables or columns), and
  an older build opens a newer database as it is (`TripDb.onDowngrade`), but that cannot be guaranteed for every
  future dev change: the backup in `Documents/TripRecorderNG/backup` (written before each install) is the safety net.
- Source: `Updates` (check, download, verification, install), `MainActivity` (the Setting rows and dialogs).

## Languages (English, Arabic and Russian)
**Setting > Language** chooses Automatic (follows the head unit's language; Arabic or Russian only when that is
Arabic or Russian, otherwise English), English, Arabic or Russian. The choice is stored as `lang` (`auto|en|ar|ru`) in the app's preferences and
the app restarts its screens when it changes. Numbers always use Latin digits (as the car's own screens do), and
dates use Arabic month and day names in Arabic and Russian ones in Russian. Russian reads left to right like English;
only Arabic changes the layout direction.
- **Where RTL is used.** The title bar and the left menu stay on the left in both languages (easier to reach from
  the driver's seat). Only the content area is right-to-left in Arabic: cards, rows, buttons, lists and text.
  The charts, the route map and the ring are drawn by hand and keep their left-to-right time and number axes.
  Dialogs are right-to-left in Arabic. File paths and signed numbers are kept left-to-right inside Arabic text
  (`L.ltr`). Code: `L` (translation lookup), `Ui.contentDirection`, `Ui.show` (dialogs), `MainActivity` (root
  layout forced LTR, `content` view takes the content direction).
- **How text is translated.** Every visible string goes through `L.t("English text")` or
  `L.f("English %s", args)`; the English text is the key into `assets/ar.tsv` and `assets/ru.tsv` (`english<TAB>translation`, `\n`, `\t`
  and `\\` escapes). A missing entry shows the English text, so a forgotten string is visible but never crashes.
  Keep the same `%s`/`%d` placeholders in both columns (`%1$d` form when the order changes).
- **Adding or changing a text.** Wrap the string in `L.t`, then add the pair to `assets/ar.tsv` and `assets/ru.tsv` (or run
  `python3 tools/check_translations.py`, which lists texts that are missing from the file, entries no longer used,
  placeholder differences and UI strings that were not wrapped). The Arabic wording is plain Modern Standard
  Arabic and has not yet been reviewed by a native speaker; the Russian wording likewise. Edit `ar.tsv` or `ru.tsv` directly to improve it,
  no code change needed.
- The app name "Trip Recorder NG" is never translated: the title bar, notification and launcher label are the same in both languages.

## Build
`./build.sh` builds `TripRecorderNG.apk` with the plain Android SDK tools (no Gradle). It needs JDK 21 and an
Android SDK with a platform (android-34 or newer) and build-tools 35 or newer (build-tools 34's d8 crashes on
JDK 21 class files). The script looks for them in the Homebrew locations; set `JAVA_HOME` and
`ANDROID_SDK_ROOT` if yours are elsewhere. `VERSION_NAME` sets the version name (the default is `0.1`);
the version code is always 1 (see Updates).

**Signing key.** The APK is signed with `triprec.keystore` (alias `triprec`). If the file does not exist the script
creates a new key with a random password, stored in `triprec.keystore.pass`. Both files are git-ignored and must
never be published. Keep them and a backup: an update only installs over an earlier build that was signed with
the same key, so with a new key you must uninstall first (the backup folder keeps your trips). To use an
existing keystore set `KEYSTORE=path` and `KS_PASS=password`.

**Translations.** `python3 tools/check_translations.py` checks `assets/ar.tsv` and `assets/ru.tsv` against the code (see Languages).

## Install / update
`adb install -r --user 0 TripRecorderNG.apk`, then grant location (or accept the on-screen prompt).

**Use `--user 0`.** The head unit has a second Android user (999, the second display). A plain `adb install -r` puts the app
there too, where it only receives boot events and does nothing. `--user 0` keeps it in the main user. To remove a copy that is
already in user 999: `adb shell pm uninstall --user 999 org.triprecorderng`. The in-app update does both.

**Every install or update resets BYD's per-app start switch to "disabled"**, which blocks the
recorder from starting by itself after a restart. After each install: in the car's Setting > BYD
auto-start apps ("Disable background Apps"), turn **Trip Recorder NG OFF** (OFF = allowed to start), then
restart the head unit once. The app's own Setting screen shows whether the last restart started it
automatically, and warns on This Trip when it did not. With **Start without BYD's switch** on, these steps are
not needed.

## Test hook
`adb shell am start -n org.triprecorderng/.MainActivity --ez demo_trips true` adds 7 sample trips (one of them a
hybrid trip) and 2 charging sessions; `--ez clear_demo true` removes them.

## Vehicle data link (optional, OFF by default)
The Setting > Vehicle data link switch turns it on. When on, the app asks the car's own network debugging (ADB, on
127.0.0.1) to start a small helper process under the shell user (`Helper`). The helper can call BYD's
vehicle API and serves ignition, battery %, energy counter and odometer to the app over a loopback
socket protected by a random token. Trips then get battery used, consumption and odometer change.

- The first time the app is opened after an install or an update with the link off, it asks whether to turn it on, with the
  same explanation as the switch (**Turn on**, or **Not now**, which keeps it off). It asks again only after a week if the
  link is still off, never at every opening, and it does not look at the speed. The switch in Setting stays the place to
  change it.
- First enable: some head units show "Allow debugging?" for this app (tick **Always allow**, tap Allow).
  On the tested unit the car accepted the app's key over loopback automatically, with no prompt.
- After that the helper is restarted automatically at every boot while the switch is on.
- Connection handling: the app retries with a growing delay (3, 5, 8, 13, 20, 30, 45, 60 s), a press
  of Enable or "Reconnect - Retry now" is never dropped (it is queued if an attempt is running), the
  recorder re-checks for the helper every 3 s while the link is wanted, and the status line in
  Setting reflects what is really connected ("Connected - helper running", "Connecting...",
  "Not connected - ... (retrying in N s)"). Typical times: ~6 s from Enable to data, ~10-14 s to
  recover after the helper is killed. A trip is not started in GPS-only mode while the helper is
  still connecting (25 s hold), so the ignition-based start is used when the link is on.
- Switching it off stops the helper and the retries (GPS-only again). **Forget** (Setting > Debugging key)
  deletes the app's key. Whatever the car stored on its side (if anything) is outside the app's reach;
  "Revoke debugging authorizations" in the car's developer options, if the unit has it, clears that.
- Source: `AdbKey`, `AdbLoopback`, `Helper`, `HelperVehicle`, `HelperLauncher`, `Prefs`.

## Start without BYD's switch (optional, OFF by default)
BYD's "Disable background Apps" switch is reset by every install or update, and while it is on the app cannot
start by itself. **Setting > Start without BYD's switch** starts it without that switch. It is offered only while
the Vehicle data link is on (greyed out otherwise).
- **After a restart or an update:** an accessibility service of the app (`AutoStartService`), which Android binds
  by itself and BYD's switch does not stop. It asks for no events and cannot read the screen; it only starts the
  recorder. Android may show a notice about it.
- **When the car is switched on:** the car stops apps at every ignition-off, so the Vehicle data link's helper,
  which keeps running, asks the app to start the recorder when the ignition comes back or the unit wakes
  (`WakeWatch`, `AutoStartProvider`; the provider answers only the shell user).
- **After a force quit:** BYD's app switcher force-stops an app, which also removes its accessibility entry. The
  helper notices that the app has gone quiet and the entry is missing, and starts the recorder again a few seconds
  later (`QuitWatch`), so swiping the app away only closes its screen. Switch the option off if a force quit should
  stop recording.
- Switching it on asks first. The app then gives itself the permission to change secure settings
  (`pm grant ... WRITE_SECURE_SETTINGS`, through the loopback debugging) and adds its service to
  `enabled_accessibility_services`, leaving other apps' entries as they are. If the entry is gone (a force-stop
  removes it), the app puts it back the next time it runs. The car's ignition-off kill leaves the service stopped
  until the next restart or update; the app leaves it so, as the helper covers switching the car on.
- Switching it off, or turning the Vehicle data link off, removes the entry. The permission stays until the app
  is uninstalled.
- It relies on how the car's system treats accessibility services and the shell user, which a software update
  could change. BYD's switch keeps working as before.
- Source: `AutoStart`, `AutoStartService`, `AutoStartProvider`, `WakeWatch`, `QuitWatch`, `ServiceList`, `Helper`.

## Share trip data with the shell user (optional, OFF by default)
The Setting > Backup and export > "Share trip data with the shell user" switch turns on a read-only
content provider (`ShareProvider`, authority `org.triprecorderng.share`) that a program running as the
car's own shell user (`adb shell`, uid 2000) can query to read every trip and charging session this app
has recorded, routes included. Nothing is sent over the network; this only answers a local query from
the same head unit.

- Off by default. While off, or for any caller that is not the shell user, every query is refused.
- Read-only: there is no way to add, change or delete anything through it.
- The full contract (every path, parameter and column) is documented in
  [docs/share-provider.md](docs/share-provider.md).
- Source: `ShareProvider`, `ShareQuery`, `ShareAnalysis`, `ShareStats`, `Prefs`.

## Tested on the head unit (DiLink 5.1, 2026-10-04)
- Vehicle data link: enabled from Setting, helper started over loopback ADB, `bind: ok`, recorder switched to
  "BYD API via helper": ignition (power level 2), battery %, energy counter and odometer are read; trips run
  in ignition mode. Disable stops the helper; Forget deletes the key; both work.
- The car accepted a brand-new app key over loopback **without any prompt** (so any app on this unit can
  start shell commands through loopback ADB; this is a property of the car, not of this app).
- If the helper is killed, the running app restarts it within seconds. The recorder service keeps running
  with the screen closed.
- **Start after a reboot depends on BYD's per-app switch.** BYD's modified Android skips manifest
  broadcasts (BOOT_COMPLETED and custom ones) to a third-party app whose process is not running, when
  BYD's per-app startup value for it says "disabled" (`BroadcastQueue: skip reciever ... ignored !!!`;
  with the switch off the log shows `UID ... is running now` and `boot receiver: ...` instead).
  The value cannot be read or changed from the shell; it is reset to "disabled" by every install or
  update. The switch is the Trip Recorder NG entry in Setting > BYD auto-start apps ("Disable background
  Apps"): OFF = allowed. The head unit also has a second Android user (999, the second display) that
  receives boot events too; the app ignores it and only runs in the main user.
- Opening the app once starts the service (and the helper, if the link is on) when the switch is still on.
- Real drives were recorded with GPS routes and, with the link on, battery and energy per trip (e.g. one
  186 km trip, 99% to 27%, 22.9 kWh).
- Not confirmed: auto-start after a real head-unit restart with the BYD switch off for the newest install.

## License
Trip Recorder NG is free software under the **GNU General Public License v3.0**; see [LICENSE](LICENSE).
