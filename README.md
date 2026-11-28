# Clumsy (Android)

Mobile port of [Clumsy](https://github.com/jagt/clumsy): drop packets on the whole device
and pause traffic with a floating control that keeps working while the app is in the
background.

## Features

- Named configurations: add, rename, delete, select, import JSON, export JSON.
- Configuration editing and switching are locked while the VPN is running; export stays available.
- Client-side (outbound) and server-side (inbound) packet-loss sliders, 0–100 %.
- Configurable loss duration in seconds, decimals included (for example `1.8`).
- Optional **Delete client packets after timer**: when the countdown ends, all outbound
  traffic is blocked until Pause is pressed.
- Floating bubble shows the countdown inside the circle; tap to play/pause, hold for the
  configured time (default 2 s) to drag it, release to lock it in place. The ring turns
  green while dragging is enabled, and the bubble stays inside the status/navigation bars.
- Settings drawer: About, Developer notkopyo link, button/timer colors, hold duration.
- Play/pause overlay button on top of other apps (`SYSTEM_ALERT_WINDOW`), hosted by a
  foreground `VpnService`. There is no in-app play button.
- Turning the VPN on applies no loss. Press **Play** on the floating button to start
  dropping packets; the countdown starts at the same moment.
- Pressing **Pause** skips the remaining countdown and returns to normal traffic at once.
  At zero the loss stops automatically and the overlay switches back to the Play icon.
  Remaining seconds are shown in a bordered badge next to the button.
- No root, no native libraries, no external VPN server: a small userspace IPv4 TCP/UDP
  stack forwards traffic over protected sockets.

## Use

1. Install and open the app.
2. Grant the overlay permission (required so the floating button can stay visible).
3. Press **Start Clumsy** and accept the system VPN prompt.
4. Adjust client/server loss and the resume delay while the tunnel is running.
5. Use the floating button (or the notification actions) to pause and resume.

## Build

```bash
./gradlew assembleDebug
./gradlew testDebug
```

GitHub Actions builds the APK and runs local/instrumented tests.

## Limits

- IPv4 only. IPv6 is captured and dropped to avoid leaks.
- ICMP and fragmented IPv4 packets are not forwarded.
- The whole device is routed; per-app routing is not implemented.
- Packet loss is applied above the kernel TCP stack, so TCP recovers through normal
  retransmission; UDP loss is final for that datagram.

The TCP/UDP pipeline is adapted from
[FreeProxy](https://github.com/xVanTuring/free-proxy) (Apache-2.0); see `NOTICE`.
