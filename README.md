# Boss Contribution Tracker

A server-side NeoForge mod for Minecraft 1.21.1 that records player contributions during boss fights.

## Requirements

- Minecraft 1.21.1
- NeoForge 21.1.x (developed against 21.1.248)
- Java 21

## Features

- Tracks final post-mitigation damage dealt by each player to a boss.
- Tracks unattributed damage from non-player sources.
- Tracks effective damage taken while a player is the boss's current target.
- Tracks how long each player holds the boss's aggro.
- Shows an opt-in, private live sidebar with the boss name and the top five damage dealers.
- Sends fight highlights only to online players who participated in the fight.
- Provides a clickable `Show details` message that suggests `/bosstrack history 1`.
- Stores up to 200 completed fights as JSON in the world directory.
- Provides English and Simplified Chinese output based on each player's language.
- Exposes query methods, a fight-end listener, and `BossFightEndEvent` for other mods.

The mod uses server-rendered chat components and vanilla scoreboard packets. It does not add a custom client UI or custom network protocol.

## Installation

1. Install NeoForge for Minecraft 1.21.1 on the server.
2. Place the mod JAR in the server's `mods` directory.
3. Start the server once to generate the configuration file.

The configuration is written to:

```text
config/boss_contribution_tracker-common.toml
```

## Commands

| Command | Description |
| --- | --- |
| `/bosstrack` | Shows command help. |
| `/bosstrack query [player]` | Shows active fights and up to five recent records, optionally filtered by player name. |
| `/bosstrack history [count]` | Shows detailed recent records. The default is 5 and the maximum is 20. |
| `/bosstrack display` | Shows whether your private live sidebar is enabled. |
| `/bosstrack display <true\|false>` | Enables or disables your private live sidebar. |
| `/bosstrack clear` | Clears all stored history. Requires permission level 2. |

Console output uses English. Player output uses `en_us` or `zh_cn` according to the player's selected language.

## Statistics

A fight starts when a player deals damage to a configured boss.

- **Damage dealt** is recorded after armor, effects, and other damage reductions.
- **Effective damage taken** is recorded only when the damaged player is the active boss's current target.
- **Aggro time** increases once per tick while a player remains the boss's current target.
- **Unattributed damage** includes tracked damage that cannot be assigned to a player.

A fight ends when the boss is killed, unloaded, loses its target for the configured timeout, or the server stops. The final chat summary reports the best damage dealer, the player with the most effective damage taken, and the player with the longest aggro time.

## Boss Detection

Boss detection follows these rules:

1. The blacklist always excludes matching entity types.
2. The whitelist and boss tags form a union. Matching either one is sufficient.
3. An empty whitelist leaves tag-based detection enabled.

The built-in tags are:

```text
c:bosses
neoforge:bosses
```

This project supplies `c:bosses` entries for the Ender Dragon and Wither. Datapacks and other mods can extend either tag.

Entity type IDs in the configuration use namespaced values such as `minecraft:wither`.

## Configuration

```toml
[boss_detection]
whitelist = []
blacklist = []

[tracking]
enableTracking = true
lostTargetTimeoutSeconds = 5
```

- `whitelist`: Additional entity types treated as bosses.
- `blacklist`: Entity types never treated as bosses, even if a tag or whitelist entry matches.
- `enableTracking`: Master switch for all tracking.
- `lostTargetTimeoutSeconds`: Ends a fight after the boss has no target for this many seconds. Valid range: 1 to 3600.

## Stored Data

Fight history is stored per world at:

```text
<world>/boss_contribution_tracker/boss_damage_history.json
```

The newest records are stored first, with a maximum of 200 records. Missing statistics in older records default to zero.

## Mod API

The primary API is available through:

```java
com.komorebi.boss_contribution_tracker.tracker.BossDamageTracker
```

Useful entry points include:

- `isBoss(Entity)` and `isBossType(EntityType<?>)`
- `getActiveSession(UUID)` and `getActiveSessions()`
- `getActivePlayerDamage(UUID)`
- `getFightHistory(MinecraftServer)`
- `addFightEndListener(Consumer<BossFightRecord>)`

The mod also posts `BossFightEndEvent` to the NeoForge event bus after a completed fight is saved.

## Building

Use the included Gradle Wrapper:

```powershell
.\gradlew.bat build --no-parallel --no-configuration-cache
```

On Linux or macOS:

```bash
./gradlew build --no-parallel --no-configuration-cache
```

The reobfuscated mod JAR is generated in `build/libs`.

## License

This project is licensed under the MIT License.
