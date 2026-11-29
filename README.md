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
- Per-config effect: **Drop**, **Lag**, **Throttle**, **Out of order**, **Duplicate**, **Tamper**.
  Drop uses the client/server loss sliders; the other modes use their own slider.
- Up to five configs. Each gets its own rectangular floating button with the config name;
  per-config toggle controls whether it appears in the floating controls.
  Hold a button to drag it, release to save its position. Only one config can run at a time.
- Active config button turns green and shows its countdown. Other buttons dim while active.
- Floating bubble stays inside status/navigation bars.
- Battery-optimization exemption request in Settings keeps the VPN service alive.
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
2. Grant the overlay permission.
3. Press **Start Clumsy** and accept the VPN prompt.
4. Tap a floating config button to start a simulation. The VPN interface exists only while a
   simulation runs, so idle traffic stays on the normal network.
5. Press Pause / wait for the timer to return to normal.

## Build

```bash
./gradlew assembleDebug
./gradlew testDebug
```

GitHub Actions builds the APK and runs local/instrumented tests.

## Effect semantics

- **Drop**: packets are discarded permanently. TCP may recover through retransmission;
  UDP datagrams are gone.
- **Lag**: every packet is held for the configured client/server delay, then forwarded.
  Nothing is dropped by this mode. Applies to TCP and UDP; 0 ms is an immediate fast path.
- **Throttle**: packets are paced to the configured KB/s in both directions.
- **Out of order**: a percentage of packets is delayed by a random amount, so they overtake
  later packets.
- **Duplicate**: a copy of the selected percentage of packets is sent.
- **Tamper**: the last byte of the selected percentage of packets is flipped.

## Limits

- IPv6 is not captured by the tunnel; it uses the underlying network directly.
- ICMP and fragmented IPv4 packets are not forwarded.
- The whole device is routed; per-app routing is not implemented.
- Packet loss is applied above the kernel TCP stack, so TCP recovers through normal
  retransmission; UDP loss is final for that datagram.

The TCP/UDP pipeline is adapted from
[FreeProxy](https://github.com/xVanTuring/free-proxy) (Apache-2.0); see `NOTICE`.
