# McGuard command reference

Generated from the plugin's command registry: 263 commands. Aliases: `/mcguard`, `/mcg`, `/anticheat`.

Levels: **view** = `mcguard.use`, **staff** = `mcguard.staff`, **admin** = `mcguard.admin`. Every command also has its own node `mcguard.command.<path>` (spaces become dots).

## general (15)

| Command | Level | What it does |
|---|---|---|
| `/mcguard help [page\|category\|words]` | view | Lists commands, a category, or searches them |
| `/mcguard status` | view | Overview: mode, players, server health and attack state |
| `/mcguard version` | view | Plugin, server and platform versions |
| `/mcguard reload` | admin | Reloads config.yml and signatures.yml |
| `/mcguard platform` | view | Which optional server APIs McGuard detected and uses |
| `/mcguard tps` | view | Server tick rate as McGuard sees it (lag compensation input) |
| `/mcguard stats` | view | Flags per check since the server started |
| `/mcguard top [count]` | view | Online players with the highest total violation level |
| `/mcguard enable` | admin | Turns all protection on |
| `/mcguard disable` | admin | Turns all checks off (anti-bot and firewall keep running) |
| `/mcguard debug [true\|false]` | admin | Verbose debug output in the console |
| `/mcguard selftest` | admin | Validates config, regexes, signatures and platform support |
| `/mcguard testalert [check]` | view | Shows you a sample alert in the configured format |
| `/mcguard permissions` | view | Lists McGuard permission nodes |
| `/mcguard ping [player]` | view | Ping of a player (or yourself) and whether it is lag compensated |

## checks (22)

| Command | Level | What it does |
|---|---|---|
| `/mcguard checks [category]` | view | Lists every check with its state |
| `/mcguard check <check> [action ...]` | view | Details of one check (or: check &lt;check&gt; &lt;action&gt; ...) |
| `/mcguard check enable <check>` | admin | Turns a check on |
| `/mcguard check disable <check>` | admin | Turns a check off |
| `/mcguard check toggle <check>` | admin | Flips a check on/off |
| `/mcguard check weight <check> [0-100]` | admin | VL added per flag is multiplied by this |
| `/mcguard check sensitivity <check> [0.1-10]` | admin | Tolerance multiplier for one check (lower = stricter) |
| `/mcguard check alert <check> [true\|false]` | admin | Whether this check alerts staff |
| `/mcguard check cancel <check> [true\|false]` | admin | Whether this check cancels/sets back cheating actions |
| `/mcguard check punish <check> [none\|kick\|ban\|tempban:<time>\|command:<cmd>]` | admin | What happens at the punish VL |
| `/mcguard check punishvl <check> [vl]` | admin | VL at which the punishment runs (0 = never) |
| `/mcguard check set <check> <param> <value>` | admin | Sets any tuning parameter of a check |
| `/mcguard check get <check> <param>` | view | Shows one tuning parameter of a check |
| `/mcguard check params <check>` | view | Lists every tuning parameter of a check |
| `/mcguard check reset <check>` | admin | Restores a check's defaults |
| `/mcguard check stats <check>` | view | Flags for one check and who is flagging it now |
| `/mcguard category list` | view | Lists check categories |
| `/mcguard category enable <category>` | admin | Turns every check in a category on |
| `/mcguard category disable <category>` | admin | Turns every check in a category off |
| `/mcguard flood limits` | view | Per-second packet/event limits of the flood guard |
| `/mcguard flood limit <type> [limit\|0=off]` | admin | Sets one flood limit |
| `/mcguard flood rate <player>` | view | Live packet/event rates of a player |

## applies (6)

| Command | Level | What it does |
|---|---|---|
| `/mcguard applies [to] <target> [true\|false\|default] [check\|all]` | admin | Whether checks apply to ops, creative, fliers, Bedrock... e.g. /mcguard applies to op false |
| `/mcguard applies list [check]` | view | Shows which groups checks apply to |
| `/mcguard applies player <player> [true\|false\|default]` | admin | Forces checks on or off for one player regardless of groups |
| `/mcguard applies players` | view | Lists per-player applies-to overrides |
| `/mcguard applies reset [check]` | admin | Restores default applies-to rules (global or one check) |
| `/mcguard applies test <player> [check]` | view | Explains whether McGuard checks a player right now |

## players (24)

| Command | Level | What it does |
|---|---|---|
| `/mcguard player <player>` | view | Full profile: violations, trust, client, state |
| `/mcguard vl <player> [check]` | view | Violation levels of a player |
| `/mcguard setvl <player> <check> <value>` | admin | Sets a player's VL for one check |
| `/mcguard reset <player> [check\|all]` | admin | Clears a player's violations |
| `/mcguard resetall [check\|all]` | admin | Clears violations of everyone online |
| `/mcguard history <player> [page]` | view | Recent flags of a player with details |
| `/mcguard flags <player>` | view | Flag counts this session and lifetime |
| `/mcguard trust <player>` | view | Trust score and what lowers or raises it |
| `/mcguard exempt <player> [check\|all] [duration]` | admin | Temporarily exempts a player (default all, 10m) |
| `/mcguard unexempt <player> [check\|all]` | admin | Removes exemptions |
| `/mcguard exemptions <player>` | view | Lists a player's active exemptions |
| `/mcguard verify <player>` | admin | Marks a player as trusted (raises trust, lets them in during attacks) |
| `/mcguard unverify <player>` | admin | Removes the verified mark |
| `/mcguard notes <player>` | view | Staff notes about a player |
| `/mcguard note <player> <text>` | view | Adds a staff note to a player's record |
| `/mcguard delnote <player> <number>` | admin | Deletes a staff note |
| `/mcguard lookup <player\|uuid>` | view | Stored record of any player, online or not |
| `/mcguard alts <player>` | view | Accounts that shared an IP with this player |
| `/mcguard ips <player>` | admin | IP addresses a player used (last 20) |
| `/mcguard online` | view | Everyone online with VL, trust, ping and client |
| `/mcguard suspects [max-trust]` | view | Online players with low trust or hack-client signals |
| `/mcguard teleport <player>` | view | Teleports you to a player to watch them |
| `/mcguard inspect <player>` | view | Live movement and combat state of a player |
| `/mcguard mining <player>` | view | Mining statistics of a player this session |

## staff (21)

| Command | Level | What it does |
|---|---|---|
| `/mcguard alerts [on\|off]` | view | Turns your violation alerts on or off |
| `/mcguard alerts status` | view | Shows your alert preferences |
| `/mcguard alerts minvl <vl\|default>` | view | Only alert you at or above this VL |
| `/mcguard alerts verbose [on\|off]` | view | Verbose alerts include every flag detail |
| `/mcguard alerts sound [on\|off]` | view | Plays a sound with your alerts |
| `/mcguard alerts mute <check>` | view | Stops alerts from one check (for you only) |
| `/mcguard alerts unmute <check\|all>` | view | Shows a muted check's alerts again |
| `/mcguard alerts reset` | view | Resets your alert preferences |
| `/mcguard monitor <player\|off>` | view | Shows you every flag of one player, even below the alert VL |
| `/mcguard watch <player>` | view | Adds a player to the watchlist (joins, quits, client scans are announced) |
| `/mcguard unwatch <player>` | view | Removes a player from the watchlist |
| `/mcguard watchlist` | view | Players on the watchlist |
| `/mcguard staffchat <message>` | view | Sends a message to all online staff |
| `/mcguard staff` | view | Online staff and whether their alerts are on |
| `/mcguard alertconfig enabled [true\|false]` | admin | Server-wide switch for staff alerts |
| `/mcguard alertconfig minvl [number]` | admin | Default VL before staff are alerted |
| `/mcguard alertconfig cooldown [number]` | admin | Minimum ms between alerts per check and player |
| `/mcguard alertconfig sound [true\|false]` | admin | Default alert sound |
| `/mcguard alertconfig clickable [true\|false]` | admin | Click an alert to teleport/inspect |
| `/mcguard alertconfig console [true\|false]` | admin | Also print alerts to the console |
| `/mcguard alertconfig format [text]` | admin | Alert text; placeholders {player} {check} {detail} {vl} {ping} {trust} |

## roles (25)

| Command | Level | What it does |
|---|---|---|
| `/mcguard role list` | view | Lists the staff roles, highest first |
| `/mcguard role info <role>` | view | Shows one role: tag, priority, group, permission and who has it |
| `/mcguard role of [player]` | view | Shows a player's staff role and where it comes from |
| `/mcguard role online` | view | Online staff grouped by role |
| `/mcguard role preview <role> [message]` | view | Shows how a role's tag looks in chat |
| `/mcguard role assigned` | view | Players given a role with /mcguard role assign |
| `/mcguard role assign <player> <role>` | admin | Gives an online player a role (stored in roles.yml) |
| `/mcguard role unassign <player>` | admin | Removes a role given with /mcguard role assign |
| `/mcguard role create <id> <priority> <display>` | admin | Creates a role, e.g. role create trial-mod 50 &d[Trial Mod] |
| `/mcguard role delete <role>` | admin | Deletes a role and its command assignments |
| `/mcguard role display <role> <display>` | admin | Changes a role's tag text (& colour codes) |
| `/mcguard role priority <role> <priority>` | admin | Sets which role wins when a player has several (higher wins) |
| `/mcguard role group <role> <group\|none>` | admin | Links a role to a permission group (LuckPerms group name) |
| `/mcguard role access <role> <none\|view\|staff\|admin>` | admin | Sets the McGuard access a role grants (view = alerts + view commands) |
| `/mcguard role refresh` | admin | Re-applies everyone's role now (after LuckPerms changes) |
| `/mcguard role rename <role> <new-id>` | admin | Renames a role id (keeps assignments) |
| `/mcguard role defaults` | admin | Restores the default roles (Owner, Admin, Mod, Helper, Trial Helper) |
| `/mcguard role reload` | admin | Reloads roles.yml |
| `/mcguard roleconfig enabled [true\|false]` | admin | Turns staff roles on or off |
| `/mcguard roleconfig chat-tags [true\|false]` | admin | Shows the role tag in front of staff messages in public chat |
| `/mcguard roleconfig staff-chat-tags [true\|false]` | admin | Shows role tags in /mcguard staffchat and /mcguard staff |
| `/mcguard roleconfig grant-access [true\|false]` | admin | Gives each role the McGuard access set with /mcguard role access |
| `/mcguard roleconfig tab-tags [true\|false]` | admin | Shows role tags in the tab list |
| `/mcguard roleconfig join-tags [true\|false]` | admin | Shows role tags in join and quit messages |
| `/mcguard roleconfig chat-format [format]` | admin | Where the tag goes in public chat; {tag} is the role's text |

## punish (20)

| Command | Level | What it does |
|---|---|---|
| `/mcguard kick <player> [reason]` | admin | Kicks a player and records it |
| `/mcguard ban <player> [duration] [reason]` | admin | Bans a player (online or offline); permanent without a duration |
| `/mcguard tempban <player> <duration> [reason]` | admin | Bans a player for a time |
| `/mcguard ipban <player\|ip> [duration] [reason]` | admin | Bans a player's IP (and the player) |
| `/mcguard unban <player\|ip>` | admin | Lifts a McGuard ban |
| `/mcguard bans [page]` | view | Active McGuard bans |
| `/mcguard baninfo <player\|ip>` | view | Details of a ban |
| `/mcguard banpurge` | admin | Removes expired bans now |
| `/mcguard warn <player> <reason>` | view | Warns a player (counts toward trust) |
| `/mcguard punish <player> <check> [reason]` | admin | Runs a check's configured punishment on a player now |
| `/mcguard punishlog [player]` | view | Recent kicks, bans, warnings and commands |
| `/mcguard punishments <player>` | view | Lifetime punishment history from the player's record |
| `/mcguard autokick [true\|false]` | admin | Lets checks kick automatically |
| `/mcguard autoban [true\|false]` | admin | Lets checks ban automatically |
| `/mcguard announce [true\|false]` | admin | Tells staff about every punishment |
| `/mcguard banduration [duration]` | admin | Length of 'ban' punishments |
| `/mcguard kickmessage [text]` | admin | Kick screen text ({check}, {reason}) |
| `/mcguard banmessage [text]` | admin | Ban screen text ({reason}, {expires}, {by}) |
| `/mcguard totalvl kick [number]` | admin | Kick when a player's total VL reaches this (0 = off) |
| `/mcguard totalvl ban [number]` | admin | Ban when a player's total VL reaches this (0 = off) |

## moderation (10)

| Command | Level | What it does |
|---|---|---|
| `/mcguard freeze <player> [reason]` | view | Freezes a player for a screenshare (no moving, hitting, items) |
| `/mcguard unfreeze <player>` | view | Unfreezes a player |
| `/mcguard frozen` | view | Lists frozen players |
| `/mcguard freezeall [reason]` | admin | Freezes everyone without mcguard.staff |
| `/mcguard unfreezeall` | admin | Unfreezes everyone |
| `/mcguard mute <player> <duration> [reason]` | view | Mutes a player (chat and blocked commands); survives relogs |
| `/mcguard unmute <player>` | view | Lifts a mute |
| `/mcguard muted` | view | Lists muted players who are online |
| `/mcguard freezemessage [text]` | admin | Message frozen players see ({reason}, {staff}) |
| `/mcguard freezespot <player>` | view | Teleports you to where a frozen player was frozen |

## client (29)

| Command | Level | What it does |
|---|---|---|
| `/mcguard client <player>` | view | Client report: brand, channels, probe result, detected hacks/mods |
| `/mcguard client scan <player>` | view | Re-scans a player's client for hacked clients and hack mods now |
| `/mcguard client scanall` | admin | Re-scans every online Java player |
| `/mcguard client flagged` | view | Online players with hack-client signals, spoofed brands or blocked probes |
| `/mcguard client mods <player>` | view | Mods and clients detected on a player, with evidence |
| `/mcguard client brand <player>` | view | Client brand and where it came from |
| `/mcguard client channels <player>` | view | Plugin channels a client registered (mods announce themselves here) |
| `/mcguard client brands` | view | Which clients the online players use |
| `/mcguard client action <event> [allow\|info\|watch\|flag\|kick\|ban]` | admin | What to do when a probe is blocked/shielded/times out, the brand is missing, or spoofed |
| `/mcguard client scanning [true\|false]` | admin | Scans every Java client on join |
| `/mcguard client delay [number]` | admin | Ticks after join before the scan starts |
| `/mcguard client rescan [number]` | admin | Re-scan everyone every N minutes (0 = off) |
| `/mcguard client probe [true\|false]` | admin | Translation/keybind probe that finds hidden mods (Paper) |
| `/mcguard client proberounds [number]` | admin | Probe rounds per scan (more = more mods checked) |
| `/mcguard client autowatch [true\|false]` | admin | Adds players with hack signals to the watchlist |
| `/mcguard client maxchannels [number]` | admin | Channel registrations before a client is kicked as a flood |
| `/mcguard client kickmessage [text]` | admin | Kick text for disallowed clients ({name}) |
| `/mcguard client banduration [duration]` | admin | Ban length for signatures with action ban |
| `/mcguard client fairplay [true\|false]` | admin | Sends the Xaero/JourneyMap fair-play codes that disable radar/cave maps |
| `/mcguard client pack [url\|off] [sha1]` | admin | Server resource pack sent on join (overrides x-ray packs) |
| `/mcguard client packenforce [true\|false]` | admin | Marks the pack as required (1.17+ clients) |
| `/mcguard client packkick [true\|false]` | admin | Kicks players who decline or fail the pack |
| `/mcguard signatures [category]` | view | Known hacked clients, hack mods, hiders and allowed mods |
| `/mcguard signatures info <id>` | view | Everything McGuard matches for one signature |
| `/mcguard signatures action <id> [allow\|info\|watch\|flag\|kick\|ban]` | admin | Changes what happens when a client/mod is detected |
| `/mcguard signatures reload` | admin | Reloads signatures.yml |
| `/mcguard signatures reset` | admin | Restores the bundled signatures.yml |
| `/mcguard signatures test <brand\|channel\|key> <value>` | view | Shows which signatures a brand/channel/key would match |
| `/mcguard signatures cheats` | view | Only hacked clients and hack mods |

## vision (13)

| Command | Level | What it does |
|---|---|---|
| `/mcguard vision <player>` | view | X-ray, bait and ESP status of a player at once |
| `/mcguard xray <player>` | view | Live x-ray analysis: hidden veins, beelines, ore ratio |
| `/mcguard xray ores <player>` | view | Log of valuable ores a player mined, with exposure |
| `/mcguard xray top [count]` | view | Online players ranked by hidden-ore ratio this session |
| `/mcguard xray history <player>` | view | Lifetime ores and stone from the player's record |
| `/mcguard xray tracked` | view | Ores the x-ray analysis tracks |
| `/mcguard xray reset <player>` | admin | Clears a player's x-ray window and score |
| `/mcguard bait <player> [count]` | admin | Places fake ores near a mining player now (only x-ray can see them) |
| `/mcguard bait clear <player>` | admin | Removes a player's baits (restores the real blocks for them) |
| `/mcguard bait list <player>` | view | Active baits around a player |
| `/mcguard bait info <player>` | view | Bait score of a player |
| `/mcguard esp <player>` | view | Live ESP analysis: tracking of hidden players, pre-aims |
| `/mcguard esp reset <player>` | admin | Clears a player's ESP state |

## network (29)

| Command | Level | What it does |
|---|---|---|
| `/mcguard attack` | view | Live attack status: join/ping rates, network saturation, current incident |
| `/mcguard attack history` | view | Past attacks (also stored in attacks.yml) |
| `/mcguard attack mode [auto\|on\|off]` | admin | auto = detect attacks; on = force attack mode; off = never |
| `/mcguard attack end` | admin | Ends the current attack incident now |
| `/mcguard attack simulate <joins-per-second>` | admin | Injects a fake join burst to test alerts and attack mode |
| `/mcguard attack shapes` | view | Bot name shapes currently blocked during the attack |
| `/mcguard lockdown [true\|false]` | admin | Only known players may join while on |
| `/mcguard firewall add <ip\|cidr> [duration] [reason]` | admin | Refuses connections from an IP or range |
| `/mcguard firewall remove <ip\|cidr>` | admin | Removes a firewall rule |
| `/mcguard firewall list [page]` | view | Active firewall rules |
| `/mcguard firewall clear [temporary]` | admin | Removes all rules (or only temporary/automatic ones) |
| `/mcguard firewall check <ip>` | view | Shows whether an IP is blocked and by which rule |
| `/mcguard firewall stats` | view | Firewall rule count and refused connections |
| `/mcguard network` | view | All anti-bot and DDoS settings |
| `/mcguard network jointhreshold [number]` | admin | Joins per 10 seconds that start attack mode |
| `/mcguard network pingthreshold [number]` | admin | Server-list pings per second that count as a ping flood |
| `/mcguard network perip [number]` | admin | Joins per IP per 10 s before the IP is blocked |
| `/mcguard network peripblock [duration]` | admin | How long a flooding IP is blocked |
| `/mcguard network maxaccounts [number]` | admin | Players online from one IP (0 = unlimited) |
| `/mcguard network calm [number]` | admin | Quiet seconds before attack mode ends |
| `/mcguard network allowknown [true\|false]` | admin | Known players may join during attacks |
| `/mcguard network mintrust [number]` | admin | Trust a known player needs during attacks |
| `/mcguard network pingspike [true\|false]` | admin | Detect volumetric DDoS from everyone's ping rising at once |
| `/mcguard network spikemultiplier [number]` | admin | Ping must rise this many times above baseline |
| `/mcguard network attackmessage [text]` | admin | Kick text for new players during attacks |
| `/mcguard network lockdownmessage [text]` | admin | Kick text during lockdown |
| `/mcguard network botpatterns` | view | Name patterns refused during attacks |
| `/mcguard network botpattern add <regex>` | admin | Adds a regex for bot names (applied during attacks) |
| `/mcguard network botpattern remove <regex>` | admin | Removes a bot-name regex |

## config (16)

| Command | Level | What it does |
|---|---|---|
| `/mcguard config get <path>` | view | Shows any config.yml value |
| `/mcguard config set <path> <value>` | admin | Sets any config.yml value (type-checked, saved, applied live) |
| `/mcguard config reset <path>` | admin | Restores one value or section to its default |
| `/mcguard config resetall confirm` | admin | Restores the whole config.yml to defaults (backs up first) |
| `/mcguard config list [section]` | view | Lists the keys of a config section |
| `/mcguard config search <text>` | view | Finds settings whose path contains the text |
| `/mcguard config warnings` | view | Problems found while loading config.yml |
| `/mcguard config backup [name]` | admin | Saves a copy of config.yml in backups/ |
| `/mcguard config restore <name>` | admin | Restores config.yml from a backup |
| `/mcguard config backups` | view | Lists config backups |
| `/mcguard profile save <name>` | admin | Saves the current settings as a named profile |
| `/mcguard profile load <name>` | admin | Switches to a saved profile (backs up first) |
| `/mcguard profile delete <name>` | admin | Deletes a saved profile |
| `/mcguard profile list` | view | Lists saved profiles |
| `/mcguard preset <name>` | admin | Applies a ready-made setting bundle (backs up first) |
| `/mcguard preset list` | view | Shows what each preset changes |

## tuning (17)

| Command | Level | What it does |
|---|---|---|
| `/mcguard mode [observe\|balanced\|strict\|paranoid]` | admin | Global enforcement mode |
| `/mcguard sensitivity [low\|normal\|high\|extreme]` | admin | Global detection sensitivity |
| `/mcguard lagcomp [true\|false]` | admin | Compensates checks for high ping |
| `/mcguard pingthreshold [number]` | admin | Ping above which lag compensation kicks in |
| `/mcguard maxping [number]` | admin | Ping above which movement checks pause |
| `/mcguard tpsthreshold [number]` | admin | TPS below which checks relax |
| `/mcguard setbacks [true\|false]` | admin | Teleports cheaters back instead of only flagging |
| `/mcguard nofalldamage [true\|false]` | admin | Applies the fall damage NoFall avoided |
| `/mcguard bedrocklenient [true\|false]` | admin | Looser tolerances for Bedrock players |
| `/mcguard decay [number]` | admin | VL removed per second from quiet checks |
| `/mcguard decayinterval [number]` | admin | How often decay runs |
| `/mcguard historysize [number]` | admin | Flags kept per player for /mcguard history |
| `/mcguard prefix [text]` | admin | Chat prefix of McGuard messages |
| `/mcguard grace <join\|teleport\|world\|respawn\|velocity\|gamemode> [ms]` | admin | Pause after an event during which checks are lenient |
| `/mcguard worlds` | view | Worlds where McGuard checks are off |
| `/mcguard world disable <world>` | admin | Turns checks off in a world |
| `/mcguard world enable <world>` | admin | Turns checks back on in a world |

## storage (16)

| Command | Level | What it does |
|---|---|---|
| `/mcguard webhook [true\|false]` | admin | Discord webhook on/off |
| `/mcguard webhook url <url>` | admin | Discord webhook URL (https://) |
| `/mcguard webhook test` | admin | Sends a test message to the webhook |
| `/mcguard webhook minvl [number]` | admin | Minimum VL before flags are posted |
| `/mcguard webhook username [text]` | admin | Name the webhook posts as |
| `/mcguard webhook event <flags\|punishments\|attacks> [true\|false]` | admin | Chooses what is posted |
| `/mcguard logfile [true\|false]` | admin | Writes flags to logs/flags-&lt;date&gt;.log |
| `/mcguard logconsole [true\|false]` | admin | Prints every flag to the console |
| `/mcguard saveinterval [number]` | admin | How often player records are saved |
| `/mcguard retention [number]` | admin | Days before inactive records may be purged |
| `/mcguard logs [player] [lines]` | view | Today's flag log, optionally for one player |
| `/mcguard save` | admin | Saves all McGuard data now |
| `/mcguard purge <days>` | admin | Deletes records of players not seen for N days |
| `/mcguard records` | view | Player record storage statistics |
| `/mcguard export <player>` | admin | Writes a full evidence report for a player to logs/ |
| `/mcguard checkids` | view | Every check id (for permissions like mcguard.bypass.&lt;id&gt;) |
