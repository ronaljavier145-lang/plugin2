# VegaCore (Fase 1) - plugin competitivo para BoxPvP

Paper 26.3 - Java 25 - sin economia (todo con items).

## Como compilarlo

Necesitas **Java 25** (JDK).

- **En tu PC:** abre una terminal en esta carpeta y ejecuta `./gradlew build` (Windows: `gradlew.bat build`).
  El jar queda en `build/libs/VegaCore-1.0.0.jar`.
- **IntelliJ IDEA:** File > Open > selecciona la carpeta > deja que importe Gradle > panel Gradle > Tasks > build > build.
- **Sin instalar nada:** sube la carpeta a un repositorio de GitHub. La pestana *Actions* compila sola
  (`.github/workflows/build.yml`) y te deja el jar para descargar.

Si Gradle no encuentra `paper-api:26.3.build.+`, cambia esa linea en `build.gradle.kts` por una version exacta
que veas en https://repo.papermc.io/service/rest/repository/browse/maven-public/io/papermc/paper/paper-api/

Si en la consola de Paper sale un error por `api-version`, ajusta `api-version` en `plugin.yml` a `'26.3'`.

## Instalacion

1. Copia el jar a `plugins/`, reinicia. Se crea `plugins/VegaCore/config.yml`.
2. **Prueba primero en un server de pruebas**, no en el principal.
3. Todo lo que ves en config es editable. `/vc reload` recarga la config (activar o desactivar modulos pide reinicio).

## Comandos

| Modulo | Comando | Que hace |
|---|---|---|
| General | `/vstats [jugador]`, `/vstats top <level\|kills\|streak\|best>` | Nivel PvP, kills, racha |
| General | `/claim` | Reclama items pendientes (inventario lleno u offline) |
| Bounties | `/bounty set <jugador>` | Pone el item de tu mano como recompensa |
| | `/bounty list`, `/bounty view <j>`, `/bounty cancel <j>` | Ver y retirar |
| Efectos | `/killeffect` | GUI para elegir efecto al matar |
| Misiones | `/quests` | Misiones diarias |
| Clanes | `/clan create <nombre> <tag>`, `invite`, `accept`, `leave`, `kick`, `transfer`, `disband`, `info`, `top`, `chat` | Clanes. `/cc <msg>` = chat de clan |
| Duelos | `/duel <jugador> [stake]`, `/duel accept`, `deny`, `forfeit` | 1v1, con apuesta de item opcional |
| KOTH | `/koth`, `/koth list` | Ver evento activo |
| Airdrops | `/airdrop` | Ver airdrops activos y sus coordenadas |

### Comandos de admin (permiso `vegacore.admin`)

**KOTH**
1. `/koth create colina`
2. Parate en una esquina: `/koth setpos1 colina`; en la esquina opuesta (otra altura): `/koth setpos2 colina`
3. `/koth loot colina` (pon los items con encantamientos en el GUI y cierralo)
4. `/koth start colina` (o `koth.auto.enabled: true` en config para que salga solo)

**Duelos**
1. `/duel arena create arena1`
2. `/duel arena setspawn1 arena1` y `/duel arena setspawn2 arena1` (parado donde aparece cada jugador)

**Airdrops en zonas fijas (tu decides donde cae)**
1. Parate EN el bloque donde quieres que caiga el cofre: `/airdrop create spawn_norte`
2. `/airdrop loot spawn_norte` (el pool de items; cada airdrop saca `loot-amount` al azar)
3. `/airdrop spawn spawn_norte` para lanzarlo a mano, o `/airdrop auto on` + `/airdrop interval 30`
   para que rote solo entre tus zonas (`airdrops.auto.mode`: ROTATE, RANDOM o ALL)
4. Otros: `/airdrop setloc <zona>`, `remove <zona>`, `delete <zona>`, `tp <zona>`, `list`

Ciclo: aviso con cuenta atras (rayo de particulas en la zona) -> cae el cofre bloqueado -> se abre -> desaparece
o se elimina al saquearlo. Nadie lo puede romper ni explotar.

## Placeholders (PlaceholderAPI) para TAB, holograms, sidebar

`%vega_level%` `%vega_xp%` `%vega_xp_next%` `%vega_kills%` `%vega_deaths%` `%vega_kdr%` `%vega_streak%` `%vega_best_streak%`
`%vega_clan%` `%vega_clan_tag%` `%vega_clan_points%` `%vega_bounty_count%` `%vega_quests_done%`
`%vega_koth_active%` `%vega_airdrops_active%` `%vega_bounty_targets%`

Rankings (para FancyHolograms): `%vega_top_level_1_name%`, `%vega_top_level_1_value%`, igual con `kills`, `streak`, `best`;
clanes: `%vega_clantop_1_name%`, `%vega_clantop_1_tag%`, `%vega_clantop_1_points%`.

## Efectos de kill con permisos (LuckPerms)

Cada efecto de `config.yml` tiene su permiso, por ejemplo `vegacore.killeffect.lightning`.
Con `permission: ""` cualquiera lo puede usar. `vegacore.killeffect.*` da todos.

## Notas de compatibilidad con tus plugins

- **AxKills / DeluxeCombat:** si ya manejan rachas o premios por kill, puedes poner `modules.killstreaks: false`
  para no duplicar. Las stats de VegaCore (nivel, racha) son independientes de las de AxKills.
- **OldCombatMechanics:** los duelos usan el dano final ya calculado, asi que funciona con el.
  Probar totems y pociones en un duelo antes de abrirlo.
- **EssentialsChat:** el chat de clan (`/clan chat`) cancela el mensaje antes de que lo procese Essentials. Pruebalo.
- **ExoShopkeepers / PlayerKits2 / PhoenixCrates:** las recompensas aceptan comandos de consola, asi que puedes dar
  llaves o kits con `commands: ["crate givekey {player} koth 1"]`.
- **Nada se pierde:** si un premio no cabe en el inventario o el jugador esta offline, queda guardado y se
  reclama con `/claim`. Las apuestas de duelo quedan en deposito en disco hasta que el duelo termina.

## Datos

Se guardan en `plugins/VegaCore/` (`players.yml`, `bounties.yml`, `clans.yml`, `koth.yml`, `duels.yml`,
`airdrops.yml`, `quest-progress.yml`, `pending-items.yml`) cada 30 segundos y al apagar.

## Pendiente: Fase 2

Anticheat (fly, speed, reach, killaura, autoclicker) con alertas al staff. Ver la nota sobre falsos positivos.
