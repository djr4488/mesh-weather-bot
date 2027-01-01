# mesh-weather-bot

A Meshtastic bot that answers direct messages like `weather 78701` (or `wx 78701`) with a
one-line forecast from the National Weather Service:

```
Austin TX now 34F Cloudy NW 10mph | Tonight L25 Chance Light Snow 40% | Mon H41 Sunny
```

It also answers `alerts` with active NWS **warnings** within 25 miles:

```
⚠ Tornado Warning til 8:54a, ~12mi NW; Svr Tstorm Warning til 9:15a, ~here. Near 78701 Austin TX
```

| DM | Answers with |
|---|---|
| `alerts` or `alerts loc` | warnings near the sender's node position (as their node reports it) |
| `alerts zip 78701` | warnings near that zip |
| `alerts all`, `alerts all zip 78701` | warnings and watches |
| `alerts help` | usage |

Warnings with an outline (tornado, severe thunderstorm, flash flood) are measured to their nearest
edge; county-wide alerts (most watches, winter storms) count if they cover a county within the
radius. A "~" means the location is approximate: a zip's centre, or a node sharing a blurred position.
Several of the same event show as the nearest one plus a count. Advisories are not included.

It talks to `meshtasticd` over its TCP API (port 4403, the same one the CLI uses) using the
Meshtastic protobufs in `src/main/proto` (from meshtastic/protobufs tag v2.7.26, GPL-3.0).

It also serves a small **web page** on port 8080: a map of the nodes your node knows about,
a sortable node list, live public-channel and DM messages, and a box to send messages.

## Behaviour

- Only **direct messages** to the node are answered; channel messages are ignored.
- Anything that isn't a `weather` or `alerts` command is ignored, so people can still DM you normally.
- `weather` with no zip replies with usage help.
- One request per node every 30 s (weather and alerts together); forecasts cached per zip for 15 min,
  alerts per state for 2 min.
- Requests older than 10 min (e.g. queued while the bot was down) are skipped.

All of these are set in `src/main/resources/application.properties`.

## Build (on your computer)

```bash
./mvnw package                 # unit tests + jar
./mvnw test -Dlive=true -Dlive.zip=10001 -Dtest=WeatherBotLiveTest   # optional: real API check
```

Output: `target/mesh-weather-bot-1.0.0-SNAPSHOT-runner.jar` (self-contained).

## Install on the Pi

```bash
# on the Pi, once
sudo apt install -y openjdk-21-jre-headless
sudo mkdir -p /opt/mesh-weather-bot && sudo chown $USER: /opt/mesh-weather-bot

# from your computer
scp target/mesh-weather-bot-1.0.0-SNAPSHOT-runner.jar raspberrypi.local:/opt/mesh-weather-bot/mesh-weather-bot.jar
scp deploy/mesh-weather-bot.service raspberrypi.local:/tmp/

# on the Pi: run the bot as your own user, then install the service
sed -i "s/YOUR_USER/$USER/" /tmp/mesh-weather-bot.service
sudo mv /tmp/mesh-weather-bot.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now mesh-weather-bot
journalctl -u mesh-weather-bot -f
```

The service runs `/usr/bin/java` (any Java 21 or newer works). If Java was installed
some other way (Oracle, SDKMAN), set `ExecStart` to the path printed by
`readlink -f "$(which java)"`. This Pi uses an Oracle Java 25 install.

Override any setting without rebuilding by adding `-Dname=value` to `ExecStart` in the
service file (e.g. `-Dbot.rate-limit=60s`), or by putting an `application.properties`
in `/opt/mesh-weather-bot/config/`.

## Web page

`http://raspberrypi.local:8080` (or `http://<pi-ip>:8080`), login user `mesh`.

- **Map:** nodes that share a position, coloured by when they were last heard; click one for
  details and a *Send DM* button. Many positions are deliberately blurred by their owners.
- **Messages:** tabs for all, each channel, and DMs. Click a message to reply to its sender
  privately. The last 48 hours are saved to `data/messages.json` and survive a restart.
- **Status:** a tab with what the radio does besides text: your node's own telemetry and radio
  stats (packets sent/received/bad, noise floor; at most one line per kind every 10 min), other
  nodes' telemetry, positions and node info with the signal they arrived at, and connection
  events. Kept in memory only (last 500 lines).
- **Traceroute:** *Trace* in the node table, *Traceroute* in a map popup, or the box on the Status
  tab. Shows the path both ways with the SNR at each hop, like `meshtastic --traceroute`, without
  stopping the bot. The radio allows one every 30 s.
- **Send:** the coloured label always shows where a message goes: orange = public channel,
  blue = private DM, yellow = DM to a node with no key (readable by anyone with the channel key).
- **Nodes:** every known node, including ones with no position. Click a column to sort, a row
  to find it on the map.

Anyone who can open the page can send messages as your node, so it stays **off until you set a
password**. Keep the password out of the jar and the repo: put it in a config file next to it.

```bash
# on the Pi, once
mkdir -p /opt/mesh-weather-bot/config
nano /opt/mesh-weather-bot/config/application.properties
#   web.password=pick-something-good
chmod 600 /opt/mesh-weather-bot/config/application.properties
sudo systemctl restart mesh-weather-bot
```

Keep it on your home network; don't port-forward 8080. The map tiles come from
OpenStreetMap, loaded by your browser (the Pi itself fetches nothing for the map).

## License

GPL-3.0 (see `LICENSE`). The Meshtastic protobuf definitions in `src/main/proto` are GPL-3.0,
and this project compiles code generated from them, so the whole project uses the same license.

## Known limitation

meshtasticd serves one API client at a time; a new connection bumps the old one. In testing,
a leftover `meshtastic --listen` process on the Pi kept kicking the bot off. If the bot keeps
logging "closed the connection", find the other client with `sudo ss -tnp 'sport = :4403'`
and close it; the bot reconnects with backoff. Short CLI commands (`--info`, `--nodes`) are fine.
