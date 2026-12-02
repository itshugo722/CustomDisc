# CustomDiscs 0.1.0 — Paper 26.2 project

This is the first **experimental source build** of the plugin, not a precompiled JAR.
It targets Java 25 and Paper 26.2. Build it with Gradle on a machine with Java 25
and internet access:

```bash
gradle build
```

The JAR will be at `build/libs/CustomDiscs-0.1.0.jar`. Put that JAR in the server's
`plugins/` folder and restart.

## Add music

1. Start the server once to create `plugins/CustomDiscs/`.
2. Put `.mp3` files in `plugins/CustomDiscs/music/`.
3. Install FFmpeg on the server host and make sure the configured command works.
4. Run `/disc reload` or restart. The plugin converts tracks to OGG and generates
   `resourcepack/CustomDiscs-resourcepack.zip`.

Track filename becomes the display name. Example: `ocean drive.mp3` becomes
`Ocean Drive`; command: `/disc get "Ocean Drive"`.

## Textures

- `textures/specific/<track-id>.png` always wins. Track ID is lowercase with
  spaces/punctuation replaced by underscores, e.g. `ocean_drive.png`.
- Otherwise a PNG is chosen randomly from `textures/random/`.
- The chosen random texture is persisted in `discs.yml`, so it remains stable.
- If no PNG exists, the pack uses a generated default placeholder texture.

PNG files should be square (ideally 128x128 or 256x256).

## Commands

- `/disc help` — show commands.
- `/disc get <name>` — give yourself a disc.
- `/disc get <name> <player>` — give another player a disc (permission `customdiscs.give`).
- `/disc list` — list registered tracks.
- `/disc info <name>` — show track details and play count.
- `/disc top` — most played tracks.
- `/disc stats` — overall counts.
- `/disc pack` — show the generated resource-pack path and reminder to host/install it.
- `/disc stop` — stop your currently tracked custom jukebox sound.
- `/disc reload` — rescan music/textures and regenerate the pack (admin).

## Important experimental limitations

- This is an initial implementation intended for you to test, not a verified production
  plugin. The plugin creates custom-looking disc items using a vanilla music-disc
  material plus persistent custom ID and an item-model override. Minecraft still
  uses vanilla item types internally.
- The generated resource pack must be hosted at a URL and configured as your server
  resource pack for players to hear/see custom content. This project creates the ZIP
  but does not upload or host it.
- MP3 conversion and duration probing require FFmpeg/ffprobe on the server.
- Jukebox playback is implemented through plugin-managed sound playback around
  jukebox interactions. Please test insertion/ejection, chunk unload/reload and
  redstone/hopper behavior on a test world before using it on a live server.
- A real server-side test against Paper 26.2 has not been performed here.
