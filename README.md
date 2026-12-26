# PatPat Gateway

A fork of the [PatPat](https://github.com/LopyMine/PatPat) mod, with which you and your friends can see each other's
pats on **every** server, for example on Hypixel. The original mod needs the PatPat plugin on the Minecraft server for
this. This fork sends the pats through your own
[patpat-gateway-server](https://github.com/Spebelgenenst/patpat-gateway-server) instead.

Everything else works like in PatPat 1.3.3: sneak and right-click with an empty hand to pat players and mobs.

- Minecraft 26.2, 26.3 and 26.4
- Fabric (needs Fabric API) and NeoForge

## Setup

1. One of you hosts the [gateway](https://github.com/Spebelgenenst/patpat-gateway-server).
2. Everybody **replaces** the original PatPat mod with the jar of this fork. Both use the mod id `patpat`, so they can't be
   installed together. Get the jar from the [releases](https://github.com/Spebelgenenst/patpat-gateway/releases).
3. Everybody runs the command which the gateway prints when it starts:

   ```
   /patpat-client gateway set <address>:25580 <password>
   ```

   Address and password are also in the settings of the mod (group *Gateway*, needs YACL or Cloth Config).

The mod connects a few seconds after you join a multiplayer server, reconnects by itself and disconnects when you leave.

| Command | |
|---|---|
| `/patpat-client gateway` | Shows whether you are connected and who else is online. |
| `/patpat-client gateway set <address> [<password>]` | |
| `/patpat-client gateway reconnect` | |
| `/patpat-client gateway on`, `off` | |

## How it works

When you pat an entity, the mod sends its UUID to the gateway, which sends it to your friends. Their mods show the pat if
they see the same entity, so you have to be in the same lobby or world. The gateway doesn't get to know on which server
you are.

- If a server has the PatPat mod or plugin, it's used as usual and the gateway isn't.
- On other servers with an enabled gateway, the mod doesn't send its own packets to the Minecraft server. The original
  mod does that with every pat on Fabric. Proximity packets (ProxLib) are also not sent.
- On Fabric, the server can still see that you have PatPat installed: Fabric tells every server once at login which
  channels your mods can receive, and that includes the ones of PatPat, like with the original mod.
- The mod still swings your arm when you pat, which other players can see. That is a normal Minecraft packet, and you
  can disable it with the option for the server side hand swing.
- If you use a nickname on Hypixel, your friends don't see pats which hit *you*, unless the server uses the same entity
  ids for everybody. They still see your pats.
- The block list and the option *Pat Me* also apply to pats from the gateway.

Mods are always at your own risk on Hypixel, see their
[allowed modifications](https://support.hypixel.net/hc/en-us/articles/6472550754962).

## Build

You need JDK 25.

```bash
./gradlew :fabric-26.4:build
```

The jar is in `versions/fabric-26.4/build/libs`. The other projects are `fabric-26.2`, `fabric-26.3`, `neoforge-26.2`,
`neoforge-26.3` and `neoforge-26.4`.

The gateway code is in [client/gateway](src/main/java/net/lopymine/patpat/client/gateway), and the protocol is described
in the [server repository](https://github.com/Spebelgenenst/patpat-gateway-server/blob/main/PROTOCOL.md).

## License

PatPat is made by LopyMine and nikita51 and licensed under the [LGPL-3.0](COPYING.LESSER), its translations are
[GPL-3.0](patpat-languages-files/LICENSE). This fork as a whole is licensed under the [GPL-3.0](LICENSE).

It's not affiliated with the authors of PatPat, so please don't report problems of the fork to them.
