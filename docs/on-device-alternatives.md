# Run the gateway on your phone with Termux or Appine

The easiest way to run agents on your phone is **On this device (beta)** in Ferngeist, which uses [Porthole](https://github.com/Ferngeist/porthole/releases) and needs no commands. This page is for people who would rather use a Linux terminal app they already have.

Both routes below run Debian inside the terminal app, then use the same commands. You need a 64-bit ARM phone.

> We haven't tested either route from start to finish on a phone. The setup is manual, and Ferngeist can't start, stop or repair a gateway you run this way.

| | Termux | Appine |
|---|---|---|
| What it is | Terminal app, with Debian through `proot-distro` | Terminal app with its own Linux environment |
| Get it from | [F-Droid](https://f-droid.org/en/packages/com.termux/) or [GitHub](https://github.com/termux/termux-app/releases) | [Google Play](https://play.google.com/store/apps/details?id=io.github.mthli.appine) or [GitHub](https://github.com/mthli/appine/releases) |
| Android version | 7 or later (Ferngeist itself needs 11) | 11 or later |
| Slower at | Work with many files, such as `git status` | Heavy computing, such as compiling |
| Watch out for | Android 12 and later can kill its processes | Switching to Debian changes the Linux system it runs |

## 1. Open Debian

### Termux

Termux's own README recommends the F-Droid or GitHub version over the one on Google Play.

```sh
pkg update
pkg install proot-distro
proot-distro install debian:13
termux-wake-lock
proot-distro login debian
```

`termux-wake-lock` keeps the phone's processor awake. Run `termux-wake-unlock` in Termux when you're done.

Every new Termux session starts outside Debian, so run `proot-distro login debian` again in each one.

### Appine

1. In Appine's settings, switch the Linux distribution to Debian. If you already use Appine, back up its files first.
2. Set **Screen-off running** to **Always run**.
3. Turn off battery optimisation for Appine in Android's settings.

## 2. Install Node.js and the gateway

Run these inside Debian, as root. Node.js is there because many agents need it.

```sh
apt-get update
apt-get install -y --no-install-recommends ca-certificates curl git
cd /tmp

# Node.js
base=https://nodejs.org/dist/latest-v24.x
file=$(curl -fsSL $base/SHASUMS256.txt | grep -o 'node-v.*-linux-arm64.tar.gz')
curl -fLO $base/$file
curl -fsSL $base/SHASUMS256.txt | grep "$file" | sha256sum -c &&
  tar -xzf $file -C /usr/local --strip-components=1

# Ferngeist Gateway
base=https://github.com/arafatamim/ferngeist-acp-gateway/releases/latest/download
file=$(curl -fsSL $base/SHA256SUMS | grep -o 'ferngeist-gateway_.*_linux_arm64.tar.gz')
curl -fLO $base/$file
curl -fsSL $base/SHA256SUMS | grep "$file" | sha256sum -c &&
  tar -xzf $file -C /usr/local/bin ferngeist-gateway
```

To update the gateway later, stop it and run the last block again.

## 3. Save the gateway's settings

Every app on the phone can reach `127.0.0.1`, so the gateway needs an admin token to keep other apps from controlling it. This creates one and saves it with the other settings:

```sh
mkdir -p ~/.ferngeist-gateway
cat > ~/.ferngeist-gateway/env <<EOF
export FERNGEIST_GATEWAY_ADMIN_TOKEN=$(head -c 32 /dev/urandom | sha256sum | cut -c1-64)
export FERNGEIST_GATEWAY_PUBLIC_BASE_URL=http://127.0.0.1:5788
export FERNGEIST_GATEWAY_STATE_DB=$HOME/.ferngeist-gateway/gateway.db
export FERNGEIST_GATEWAY_LOG_DIR=$HOME/.ferngeist-gateway/logs
export FERNGEIST_GATEWAY_KEEP_AWAKE=0
EOF
chmod 600 ~/.ferngeist-gateway/env
```

## 4. Start the gateway

```sh
. ~/.ferngeist-gateway/env
ferngeist-gateway daemon run
```

Leave this terminal open. The gateway stops when you close it, and you have to start it again after the phone restarts.

If your agent uses an API key, export it (for example `export OPENAI_API_KEY=...`) before you start the gateway.

## 5. Pair Ferngeist

Open a second Debian terminal and run:

```sh
. ~/.ferngeist-gateway/env
ferngeist-gateway pair
```

It prints a pairing code and a line that starts with `ferngeist-gateway://pair`.

1. Copy that whole line.
2. In Ferngeist, open **Add gateway** and choose **On another computer**. That's the right choice even though the gateway is on this phone, because **On this device** only works with Porthole.
3. Paste the line as the pairing payload, then save the gateway.

If pasting doesn't work, enter the details by hand: HTTP, host `127.0.0.1:5788`, and the pairing code.

Then add an agent in Ferngeist. The first launch downloads it, so it can take a while.

## If something goes wrong

| Problem | Try this |
|---|---|
| `pair` says the gateway is in local-only mode | Load the settings with `. ~/.ferngeist-gateway/env`, then restart the gateway |
| `pair` says "admin authorization required" | Load the same settings in the second terminal too |
| "Address already in use" | A gateway is already running. Stop it with Ctrl-C in its terminal |
| Ferngeist can't connect | Run `curl http://127.0.0.1:5788/v1/status` in Debian. If that fails, start the gateway again |
| Termux shows `Process completed (signal 9)` | Android killed it. See [Termux's notes for Android 12 and later](https://github.com/termux/termux-app#readme) |
| The gateway stops when the screen is off | Check the wake lock in Termux, or **Screen-off running** in Appine |

## Can I skip Debian?

In Termux you can: the [one-command installer](https://github.com/arafatamim/ferngeist-acp-gateway/blob/master/docs/install.md) has an Android version of the gateway. But the gateway can then only install agents that ship as npm or Python packages, and some of those still need a Linux program that won't run on Android. OpenCode isn't available that way.

In Appine, its default Alpine system may work too, but agents built only for Debian-style systems won't run there.
