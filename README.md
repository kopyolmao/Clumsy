# Clumsy (Android)

Mobile port of [Clumsy](https://github.com/jagt/clumsy): drop packets on the whole device
and pause traffic with a floating control that keeps working while the app is in the
background.

## Features

- Client-side (outbound) and server-side (inbound) packet-loss sliders, 0–100 %.
- Configurable resume delay in seconds.
- Play/pause overlay button on top of other apps (`SYSTEM_ALERT_WINDOW`), hosted by a
  foreground `VpnService`.
- Turning the VPN on applies no loss. Press **Play** to start dropping packets.
- Pressing **Pause** stops the loss and starts the countdown; traffic is held during the
  countdown. At zero the app returns to normal, loss-free traffic and the overlay switches
  back to the Play icon. Remaining seconds are shown in a bordered badge next to the button.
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
