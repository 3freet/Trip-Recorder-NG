# Roadmap

What is planned. Nothing here is built yet, and nothing here is confirmed to work on the car unless it says so. For
each item the first step is to find out on the car what it needs, before promising it.

## Features planned

| Feature | What it would do | Where it would live | First step | Care |
| --- | --- | --- | --- | --- |
| **Maintenance Schedule** | Keeps track of past and upcoming maintenance: what was done and when, and what is due next. | A menu of its own, with a switch in Setting to turn it on or off. | Decide what an entry holds (date, odometer, what was done, and when the next one is due, by date or by distance). The odometer is already recorded with every trip. Entries would stay on the device, like the trips, and be part of the backup. | None to speak of: it only keeps notes and does not control the car. |
| **Start without BYD's switch** | Starts the recorder on its own after an update, at a restart and at every ignition-on, even while BYD's "Disable background Apps" switch is on for the app. Today every install turns that switch back on, and it has to be turned off again by hand. | A switch in Setting, off by default, next to "BYD auto-start apps", greyed out until the Vehicle data link is on. Without it, today's way stays: BYD's switch is turned off by hand, with its reminder. | Try it on the car. A do-nothing accessibility service, which BYD's switch does not block, starts the recorder at a restart and after an install. A small check in the Vehicle data link helper starts it again at ignition-on, since the car stops the app at every ignition-off. Confirm that restarts, ignition cycles, installs and in-app updates all start it while BYD's switch is on, and that other apps' accessibility services are left untouched. | It relies on how BYD's system treats accessibility services and the shell, which a system update could change; the app would then fall back to BYD's switch. The app would show up as an accessibility service (it would read nothing on the screen) and would need permission to change one system setting that other apps share. It is offered only with the Vehicle data link on, since starting at ignition-on depends on it. |

## How an item moves

An item stays here until it is built. When it is, it gets a section in the [README](../README.md) and leaves this
list. An item that turns out not to be possible on the car is removed with a line saying why, so it is not tried
again.
