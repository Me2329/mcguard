# McGuard 2.0

Server-side anticheat and anti-bot plugin for the whole Bukkit family.
**One jar** runs on Minecraft **1.20 → 26.3** on CraftBukkit, Spigot, Paper,
Purpur, Pufferfish, Folia and their forks (Leaf, hybrids such as Arclight/Mohist).
No NMS, no ProtocolLib, no client mod: players join with whatever client they have.

📖 **Wiki:** https://mcguard-source-wiki.netlify.app · 📋 **All 263 commands:** [docs/COMMANDS.md](docs/COMMANDS.md)

---

## What's new in 2.0

| Area | 2.0 |
|---|---|
| Checks | **43** (was 13): movement, combat, world, vision (X-ray, bait, ESP), player, client and network |
| Join-time client scan | hacked clients and single cheat mods detected **when the player joins** (brand, plugin channels, translation/keybind probe) against 29 editable signatures |
| X-ray | ore-ratio + tunnel analysis **and** fake-ore bait that only an X-ray client *or an X-ray resource pack* can see |
| ESP | live tracking of players aiming at / following targets hidden behind walls |
| Attacks | live bot/join-flood, ping-flood, packet-flood and network-saturation detection, automatic attack mode, temporary firewall, incident history |
| Commands | **263** subcommands (was 6), with typo-tolerant values (`flase`, `ture`, `on`, `no`…) |
| Who is checked | `/mcguard applies to op false` style targeting for ops, staff, creative, flight, Bedrock, per check and per player |
| Staff roles | Owner / Admin / Mod / Helper / Trial Helper (and your own) shown as tags in public chat and staff chat, matched from LuckPerms groups |
| Compatibility | proven by an automated link check against 18 server APIs (see below) |

---

## Detection overview

**Movement** - Speed, Flight, Glide (elytra), NoFall, InvalidMove, Step, Jesus,
Spider, Timer, NoSlow, Vehicle, Phase, FastClimb, NoWeb.
**Combat** - Reach, KillAura, MultiAura, WallHit, Aim, AutoClicker, Criticals,
Velocity (anti-KB), FastUse, AutoTotem, CrystalAura.
**World** - FastBreak, Nuker, FastPlace, Scaffold, GhostHand, AirPlace.
**Vision** - X-Ray (statistics), X-Ray Bait (fake ores), ESP.
**Player** - BadPackets, InventoryMove, ChestStealer, Spam, PacketFlood, Exploit.
**Client** - ClientBrand, ClientMods. **Network** - Bot.

Every check has `enabled`, `weight`, `sensitivity`, `alert`, `cancel`, `punish`
and `punish-vl`, plus its own parameters, all changeable live:
`/mcguard check set reach margin 0.3`.

### New in 2.0: hack modules with a hard server-side trace

| Check | Hack module | How it is caught |
|---|---|---|
| **FastClimb** | FastLadder / ReverseStep | vanilla climbs exactly 0.1176 blocks per tick; a faster climb is set back to where it started |
| **NoWeb** | NoWeb / AntiCobweb | cobwebs scale movement to 25 % sideways and 5 % vertically |
| **AirPlace** | AirPlace | a block placed against air or with no neighbour - no client can click nothing |
| **AutoTotem** | AutoTotem / OffhandTotem | the offhand refilled faster than a human can see the pop and react (< 150 ms) |
| **CrystalAura** | CrystalAura / AutoCrystal | a crystal hit before its spawn could reach the client (entity-ID prediction), or > 12 breaks per second |

### Join-time hacked-client scan

When a player joins McGuard reads what the client itself reveals:

- **Brand** - known cheat brands (Meteor, Wurst, LiquidBounce, ThunderHack, Aristois,
  BleachHack, Aoba, Shoreline, RusherHack, Future, Impact, KAMI…), oversized,
  missing or spoofed brands (a "vanilla" brand while a mod loader is running).
- **Plugin channels** - channels that cheat clients and mods (freecam, X-ray mods,
  world downloaders, minimaps…) register, also when registered mid-session.
- **Translation / keybind probe** - asks the client to render translation keys
  only a given mod defines. A client that resolves them has the mod; a client that
  refuses to resolve even vanilla keys runs a detection hider and is watched.

Each signature has an action (`allow`, `info`, `watch`, `flag`, `kick`, `ban`) you
can change in `signatures.yml` or live with `/mcguard signatures action <id> <action>`.

### Live attack detection

A plugin cannot see raw network traffic, so McGuard correlates every signal that
*is* visible from inside the server once per second: login rate, per-IP login
rate, repeated bot-name shapes, server-list ping rate, in-game packet floods, and
every player's ping rising together while the server still ticks at 20 TPS
(network saturation). On an attack it switches to attack mode (only known players
may join), firewalls flooding addresses for a while, posts live updates to staff
every 10 s and records the incident (`/mcguard attack history`).

> A volumetric DDoS that saturates your line must still be absorbed by your host or
> a proxy/DDoS-protection service. McGuard detects it and keeps bots out of the game.

---

## Install

1. Put `mcguard-2.0.0.jar` in `plugins/` (Java 17+; 26.x servers need Java 25).
2. Start the server: `plugins/McGuard/config.yml` and `signatures.yml` are created.
   A 1.x config is migrated automatically (the old file is kept as `config-1.0.yml`).
3. Run `/mcguard selftest`, then watch `/mcguard alerts` during normal play.
4. Start in `mode: observe` if you want alerts only, then switch to `balanced`.

Behind BungeeCord/Velocity **enable IP forwarding**. Without it every player
arrives from 127.0.0.1; McGuard detects this and never rate-limits, firewalls or
IP-bans loopback addresses, but per-IP protection then cannot work.

### Modes

| Mode | Effect |
|---|---|
| `observe` | alerts only - nothing cancelled or punished |
| `balanced` | default: cancels cheats, punishes at the configured VLs |
| `strict` | 15 % tighter tolerances |
| `paranoid` | 30 % tighter; expect more false positives |

### Permissions

| Node | Default | |
|---|---|---|
| `mcguard.use` | op | view commands |
| `mcguard.staff` | op | staff commands + alerts |
| `mcguard.admin` | op | everything, attack notifications |
| `mcguard.alerts` / `mcguard.notify.attack` | op | receive alerts / attack updates |
| `mcguard.command.<path>` | - | allow or deny one command (`mcguard.command.attack.end`) |
| `mcguard.bypass` / `mcguard.bypass.<check>` | false | skip all / one check (never automatic for ops) |
| `mcguard.role.<id>` | false | gives that staff role (`mcguard.role.trial-helper`) |

### Staff roles in chat

Staff get a tag in front of their messages in the normal server chat:

```
[Trial Helper] <Steve> hi, need help?
[Mod] <Alex> please stop spamming
```

The default roles are **Owner, Admin, Mod, Helper and Trial Helper**. They live in
`plugins/McGuard/roles.yml`. A player gets the highest-priority role that matches one of these:

* **LuckPerms group**: being in group `trial-helper` gives role `trial-helper` (`/lp user Steve parent add trial-helper`).
* **Permission**: `mcguard.role.<id>`.
* **Command**: `/mcguard role assign Steve trial-helper`.

Being op does not give a role. Each role also:

* **grants McGuard access**: Trial Helper and Helper get `view` (alerts + view commands), Mod gets `staff`,
  Admin and Owner get `admin`. Change it with `/mcguard role access <role> <none|view|staff|admin>`.
* **shows in the tab list** (`[Mod] Alex`) and in **join/quit messages** (`[Mod] Alex joined the game`).
* **shows in punishment notices**: `Steve was banned by [Mod] Alex`.

LuckPerms group changes apply within 5 seconds, no relog needed. Manage roles in-game:

| Command | |
|---|---|
| `/mcguard role list` / `role online` / `role of <player>` | see roles and who has them |
| `/mcguard role create <id> <priority> <display>` | e.g. `role create builder 30 &d[Builder]` |
| `/mcguard role display\|priority\|group\|rename\|delete <role> …` | edit a role |
| `/mcguard role preview <role>` | show how the tag looks in chat |
| `/mcguard role access <role> <level>` / `role refresh` | McGuard access per role / re-apply now |
| `/mcguard roleconfig chat-tags\|tab-tags\|join-tags\|grant-access false` | turn a part off |

The tag is added last, on top of whatever format your chat plugin uses. If
LuckPerms prefixes already show through EssentialsX Chat or another chat plugin,
turn `chat-tags` off to avoid showing the role twice.

---

## Compatibility, verified

`gradlew linkCheck` walks every class, method and field reference in the jar
(19 600+) and resolves it against each server API the way the JVM does at runtime:

Paper 1.20.1, 1.20.4, 1.20.6, 1.21.1, 1.21.4, 1.21.8, 1.21.11, 26.1.2, 26.2, 26.3 ·
Folia 26.3 · Purpur 26.3 · Spigot 1.20.1, 1.20.4, 1.21.1, 1.21.11, 26.1.2, 26.3.

Paper-only features (pre-attack event, async chat, ping event, Folia schedulers)
live in `compat.paper` and are only loaded on Paper-based servers.

## Build from source

```
./gradlew build        # compile with -Werror, run the 52 MockBukkit tests -> build/libs/mcguard-2.0.0.jar
./gradlew linkCheck    # needs a JDK 26 (or -PlinkCheckJava=25)
./gradlew installToServer -PserverPlugins="C:/path/to/server/plugins"
```

The tests boot the real plugin on a mock server and cover the lifecycle, every
command (run as console and as an op), client signatures, attack mode, floods,
freeze/mute and config migration. `build/docs/commands.md` is regenerated from the
live command registry on every test run.

Logs: `plugins/McGuard/logs/flags-<day>.log`, `punishments.log`, `attacks.log`.
