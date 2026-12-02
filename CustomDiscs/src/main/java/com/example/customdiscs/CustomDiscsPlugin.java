package com.example.customdiscs;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.Jukebox;
import org.bukkit.block.TileState;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.*;
import java.nio.file.*;
import java.text.Normalizer;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

public final class CustomDiscsPlugin extends JavaPlugin implements Listener, TabExecutor {
    private final Map<String, Disc> discs = new LinkedHashMap<>();
    private final Map<String, BukkitTask> active = new ConcurrentHashMap<>();
    private final Map<String, Long> plays = new HashMap<>();
    private NamespacedKey discIdKey, jukeboxIdKey;
    private File musicDir, textureRandomDir, textureSpecificDir, packDir;
    private File statsFile, registryFile;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        discIdKey = new NamespacedKey(this, "disc_id");
        jukeboxIdKey = new NamespacedKey(this, "jukebox_disc_id");

        File base = getDataFolder();
        musicDir = new File(base, "music");
        textureRandomDir = new File(base, "textures/random");
        textureSpecificDir = new File(base, "textures/specific");
        packDir = new File(base, "resourcepack");

        musicDir.mkdirs();
        textureRandomDir.mkdirs();
        textureSpecificDir.mkdirs();
        packDir.mkdirs();

        statsFile = new File(base, "statistics.yml");
        registryFile = new File(base, "discs.yml");

        loadStats();
        scan();

        Objects.requireNonNull(getCommand("disc")).setExecutor(this);
        Objects.requireNonNull(getCommand("disc")).setTabCompleter(this);

        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("CustomDiscs enabled. Found " + discs.size() + " custom disc(s).");
    }

    @Override
    public void onDisable() {
        for (BukkitTask task : active.values()) task.cancel();
        active.clear();
        saveStats();
    }

    private void scan() {
        discs.clear();

        File[] files = musicDir.listFiles((d, n) ->
                n.toLowerCase(Locale.ROOT).endsWith(".mp3")
                        || n.toLowerCase(Locale.ROOT).endsWith(".ogg"));

        if (files == null) files = new File[0];

        Arrays.sort(files, Comparator.comparing(
                File::getName, String.CASE_INSENSITIVE_ORDER));

        List<String> randomTextures = Optional.ofNullable(
                textureRandomDir.listFiles((d, n) -> n.toLowerCase().endsWith(".png")))
                .map(a -> Arrays.stream(a).map(File::getName).toList())
                .orElse(List.of());

        Map<String, String> oldTexture = loadTextureAssignments();
        Random random = new Random();

        for (File f : files) {
            String base = f.getName().replaceFirst("(?i)\\.(mp3|ogg)$", "");
            String id = slug(base);
            String specific = id + ".png";

            String texture = new File(textureSpecificDir, specific).isFile()
                    ? specific
                    : oldTexture.getOrDefault(
                            id,
                            randomTextures.isEmpty()
                                    ? ""
                                    : randomTextures.get(random.nextInt(randomTextures.size()))
                    );

            long duration = probeDuration(f);

            File ogg = new File(new File(getDataFolder(), "converted"), id + ".ogg");

            if (f.getName().toLowerCase(Locale.ROOT).endsWith(".ogg")) {
                ogg = f;
            } else if (getConfig().getBoolean("audio-conversion", true)) {
                convertToOgg(f, ogg);
            }

            Disc disc = new Disc(id, title(base), f, ogg, texture, duration);
            discs.put(id, disc);
        }

        saveRegistry();

        if (getConfig().getBoolean("generate-resource-pack", true)) {
            generatePack();
        }
    }

    private String slug(String input) {
        String s = Normalizer.normalize(input, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");

        s = s.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "_")
                .replaceAll("^_+|_+$", "");

        return s.isBlank() ? "custom_disc" : s;
    }

    private String title(String s) {
        String[] parts = s.replace('_', ' ')
                .replace('-', ' ')
                .split("\\s+");

        return Arrays.stream(parts)
                .filter(p -> !p.isBlank())
                .map(p -> p.substring(0, 1).toUpperCase(Locale.ROOT) + p.substring(1))
                .collect(Collectors.joining(" "));
    }

    private long probeDuration(File f) {
        try {
            Process p = new ProcessBuilder(
                    "ffprobe",
                    "-v", "error",
                    "-show_entries", "format=duration",
                    "-of", "default=noprint_wrappers=1:nokey=1",
                    f.getAbsolutePath()
            ).redirectErrorStream(true).start();

            String out = new String(p.getInputStream().readAllBytes()).trim();
            p.waitFor();

            return (long) Double.parseDouble(out);
        } catch (Exception ignored) {
            return 0L;
        }
    }

    private void convertToOgg(File input, File output) {
        if (!getConfig().getBoolean("audio-conversion", true) || output.isFile()) {
            return;
        }

        output.getParentFile().mkdirs();

        String command = getConfig().getString("ffmpeg-command", "ffmpeg");

        try {
            Process p = new ProcessBuilder(
                    command,
                    "-y", "-i", input.getAbsolutePath(),
                    "-c:a", "libvorbis",
                    "-q:a", "5",
                    output.getAbsolutePath()
            ).redirectErrorStream(true).start();

            p.getInputStream().transferTo(OutputStream.nullOutputStream());

            if (p.waitFor() != 0) {
                getLogger().warning("FFmpeg could not convert " + input.getName());
            }
        } catch (Exception ex) {
            getLogger().warning(
                    "Could not run FFmpeg for " + input.getName() + ": " + ex.getMessage());
        }
    }

    private Map<String, String> loadTextureAssignments() {
        Map<String, String> result = new HashMap<>();

        if (!registryFile.isFile()) return result;

        var y = org.bukkit.configuration.file.YamlConfiguration
                .loadConfiguration(registryFile);

        var section = y.getConfigurationSection("discs");

        if (section != null) {
            for (String id : section.getKeys(false)) {
                result.put(id, section.getString(id + ".texture", ""));
            }
        }

        return result;
    }

    private void saveRegistry() {
        var y = new org.bukkit.configuration.file.YamlConfiguration();

        for (Disc d : discs.values()) {
            y.set("discs." + d.id + ".name", d.name);
            y.set("discs." + d.id + ".texture", d.texture);
            y.set("discs." + d.id + ".duration-seconds", d.duration);
            y.set("discs." + d.id + ".source", d.source.getName());
        }

        try {
            y.save(registryFile);
        } catch (IOException e) {
            getLogger().warning("Could not save discs.yml: " + e.getMessage());
        }
    }

    private void loadStats() {
        var y = org.bukkit.configuration.file.YamlConfiguration
                .loadConfiguration(statsFile);

        var s = y.getConfigurationSection("plays");

        if (s != null) {
            for (String id : s.getKeys(false)) {
                plays.put(id, s.getLong(id));
            }
        }
    }

    private void saveStats() {
        var y = new org.bukkit.configuration.file.YamlConfiguration();

        plays.forEach((id, count) -> y.set("plays." + id, count));

        try {
            y.save(statsFile);
        } catch (IOException e) {
            getLogger().warning("Could not save statistics.yml: " + e.getMessage());
        }
    }

    private void generatePack() {
        try {
            File out = new File(packDir, "CustomDiscs-resourcepack.zip");
            File work = new File(packDir, "build");

            deleteTree(work);
            work.mkdirs();

            Path assets = new File(work, "assets/customdiscs").toPath();

            Files.createDirectories(assets.resolve("sounds"));
            Files.createDirectories(assets.resolve("items/discs"));
            Files.createDirectories(assets.resolve("textures/item/discs"));

            StringBuilder sounds = new StringBuilder("{\n");
            int i = 0;

            for (Disc d : discs.values()) {
                if (!d.ogg.isFile()) continue;

                Files.copy(
                        d.ogg.toPath(),
                        assets.resolve("sounds/" + d.id + ".ogg"),
                        StandardCopyOption.REPLACE_EXISTING
                );

                if (i++ > 0) sounds.append(",\n");

                sounds.append("  \"disc.")
                        .append(d.id)
                        .append("\": {\"sounds\":[{\"name\":\"customdiscs:")
                        .append(d.id)
                        .append("\",\"stream\":true}]}");

                File tex = d.texture.isBlank()
                        ? null
                        : new File(new File(getDataFolder(), "textures"),
                                "random/" + d.texture);

                if (d.texture.endsWith(".png")) {
                    File specific = new File(textureSpecificDir, d.texture);

                    if (specific.isFile()) {
                        tex = specific;
                    } else if (tex == null || !tex.isFile()) {
                        tex = new File(textureRandomDir, d.texture);
                    }
                }

                Path texturePath = assets.resolve(
                        "textures/item/discs/" + d.id + ".png");

                if (tex != null && tex.isFile()) {
                    Files.copy(
                            tex.toPath(),
                            texturePath,
                            StandardCopyOption.REPLACE_EXISTING
                    );
                } else {
                    writePlaceholder(texturePath);
                }

                String model =
                        "{\"parent\":\"minecraft:item/generated\",\"textures\":{\"layer0\":\"customdiscs:item/discs/"
                                + d.id + "\"}}";

                Files.writeString(
                        assets.resolve("items/discs/" + d.id + ".json"),
                        model
                );
            }

            sounds.append("\n}\n");
            Files.writeString(assets.resolve("sounds.json"), sounds);

            Files.writeString(
                    work.toPath().resolve("pack.mcmeta"),
                    "{\"pack\":{\"pack_format\":"
                            + getConfig().getInt("resource-pack-format", 88)
                            + ",\"description\":\"CustomDiscs generated pack\"}}"
            );

            try (var zos = new java.util.zip.ZipOutputStream(
                    new FileOutputStream(out))) {

                try (var paths = Files.walk(work.toPath())) {
                    for (Path p : paths.filter(Files::isRegularFile).toList()) {
                        String name = work.toPath()
                                .relativize(p)
                                .toString()
                                .replace(File.separatorChar, '/');

                        zos.putNextEntry(new java.util.zip.ZipEntry(name));
                        Files.copy(p, zos);
                        zos.closeEntry();
                    }
                }
            }

            getLogger().info("Generated resource pack: " + out.getAbsolutePath());

        } catch (Exception e) {
            getLogger().warning(
                    "Resource pack generation failed: " + e.getMessage());
        }
    }

    private void writePlaceholder(Path path) throws IOException {
        // Minimal 1x1 PNG placeholder; replace with your own disc PNGs for a proper look.
        byte[] png = Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+j2ioAAAAASUVORK5CYII="
        );

        Files.write(path, png);
    }

    private void deleteTree(File f) throws IOException {
        if (!f.exists()) return;

        try (var walk = Files.walk(f.toPath())) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    private ItemStack makeDisc(Disc d) {
        ItemStack item = new ItemStack(Material.MUSIC_DISC_13);
        ItemMeta meta = item.getItemMeta();

        meta.setDisplayName(ChatColor.GOLD + d.name);
        meta.getPersistentDataContainer().set(
                discIdKey, PersistentDataType.STRING, d.id);

        meta.setItemModel(new NamespacedKey("customdiscs", "discs/" + d.id));
        item.setItemMeta(meta);

        return item;
    }

    private Disc fromItem(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;

        String id = item.getItemMeta().getPersistentDataContainer()
                .get(discIdKey, PersistentDataType.STRING);

        return id == null ? null : discs.get(id);
    }

    private String format(long seconds) {
        return seconds <= 0
                ? "Unknown"
                : String.format("%d:%02d", seconds / 60, seconds % 60);
    }

    @EventHandler(ignoreCancelled = true)
    public void onJukeboxInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK
                || e.getClickedBlock() == null
                || e.getClickedBlock().getType() != Material.JUKEBOX) {
            return;
        }

        Block block = e.getClickedBlock();
        Player player = e.getPlayer();
        Jukebox jb = (Jukebox) block.getState();
        ItemStack held = e.getItem();

        Disc heldDisc = fromItem(held);
        TileState tile = (TileState) block.getState();

        String playing = tile.getPersistentDataContainer()
                .get(jukeboxIdKey, PersistentDataType.STRING);

        if (playing != null) {
            e.setCancelled(true);
            stopAt(block.getLocation(), playing);
            jb.eject();

            tile = (TileState) block.getState();
            tile.getPersistentDataContainer().remove(jukeboxIdKey);
            tile.update(true, false);

            player.playSound(
                    player.getLocation(),
                    Sound.BLOCK_NOTE_BLOCK_BASS,
                    0.5f,
                    0.7f
            );

            return;
        }

        if (heldDisc == null) return;

        e.setCancelled(true);

        if (held == null) return;

        ItemStack one = held.clone();
        one.setAmount(1);

        jb.setRecord(one);
        jb.update(true, false);

        tile = (TileState) block.getState();
        tile.getPersistentDataContainer().set(
                jukeboxIdKey,
                PersistentDataType.STRING,
                heldDisc.id
        );
        tile.update(true, false);

        if (held.getAmount() == 1) {
            player.getInventory().setItemInMainHand(null);
        } else {
            held.setAmount(held.getAmount() - 1);
        }

        startAt(block.getLocation(), heldDisc);

        if (getConfig().getBoolean("track-statistics", true)) {
            plays.merge(heldDisc.id, 1L, Long::sum);
            saveStats();
        }
    }

    private String soundKey(Disc d) {
        return "customdiscs:disc." + d.id;
    }

    private void startAt(Location loc, Disc d) {
        stopAt(loc, d.id);

        loc.getWorld().playSound(
                loc,
                soundKey(d),
                (float) getConfig().getDouble("jukebox-volume", 1.0),
                (float) getConfig().getDouble("jukebox-pitch", 1.0)
        );

        BukkitTask task = Bukkit.getScheduler().runTaskLater(this, () -> {
            loc.getWorld().stopSound(
    net.kyori.adventure.sound.SoundStop.named(
        net.kyori.adventure.key.Key.key(soundKey(d))
    )
);
            active.remove(locKey(loc));

            Block b = loc.getBlock();

            if (b.getType() == Material.JUKEBOX) {
                Jukebox j = (Jukebox) b.getState();
                j.eject();

                TileState t = (TileState) b.getState();
                t.getPersistentDataContainer().remove(jukeboxIdKey);
                t.update(true, false);
            }
        }, Math.max(20L, d.duration * 20L));

        active.put(locKey(loc), task);
    }

    private void stopAt(Location loc, String id) {
        BukkitTask task = active.remove(locKey(loc));

        if (task != null) task.cancel();

        Disc d = discs.get(id);

        if (d != null) {
            loc.getWorld().stopSound(
    net.kyori.adventure.sound.SoundStop.named(
        net.kyori.adventure.key.Key.key(soundKey(d))
    )
);
        }
    }

    private String locKey(Location l) {
        return l.getWorld().getUID() + ":"
                + l.getBlockX() + ":"
                + l.getBlockY() + ":"
                + l.getBlockZ();
    }

    @Override
    public boolean onCommand(
            CommandSender sender,
            Command command,
            String label,
            String[] args
    ) {
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            sender.sendMessage(ChatColor.GOLD + "CustomDiscs commands:");
            sender.sendMessage("/disc get <name> [player] — get a custom disc");
            sender.sendMessage("/disc list — list available discs");
            sender.sendMessage("/disc info <name> — track details and plays");
            sender.sendMessage("/disc top — most played discs");
            sender.sendMessage("/disc stats — server totals");
            sender.sendMessage("/disc pack — resource-pack location");
            sender.sendMessage("/disc stop — stop your current custom jukebox sound");

            if (sender.hasPermission("customdiscs.admin")) {
                sender.sendMessage(
                        "/disc reload — rescan files and rebuild pack");
            }

            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "get" -> {
                if (args.length < 2) {
                    sender.sendMessage(
                            ChatColor.RED + "Usage: /disc get <name> [player]");
                    return true;
                }

                Player target = sender instanceof Player p ? p : null;
                String name = args[1];

                if (args.length >= 3) {
                    if (!sender.hasPermission("customdiscs.give")) {
                        sender.sendMessage(ChatColor.RED + "No permission.");
                        return true;
                    }

                    target = Bukkit.getPlayerExact(args[args.length - 1]);

                    if (target == null) {
                        sender.sendMessage(ChatColor.RED + "Player not found.");
                        return true;
                    }
                } else if (!getConfig().getBoolean("public-disc-get", true)
                        && !sender.hasPermission("customdiscs.admin")) {
                    sender.sendMessage(
                            ChatColor.RED + "Disc getting is disabled.");
                    return true;
                }

                if (target == null) {
                    sender.sendMessage(
                            ChatColor.RED + "Only players can receive discs.");
                    return true;
                }

                Disc d = find(name);

                if (d == null) {
                    sender.sendMessage(
                            ChatColor.RED + "Disc not found. Use /disc list.");
                    return true;
                }

                target.getInventory().addItem(makeDisc(d));
                sender.sendMessage(
                        ChatColor.GREEN + "Gave " + d.name + " to "
                                + target.getName() + ".");
            }

            case "list" -> {
                if (discs.isEmpty()) {
                    sender.sendMessage(
                            ChatColor.YELLOW
                                    + "No music found. Add MP3/OGG files to plugins/CustomDiscs/music/.");
                } else {
                    discs.values().forEach(d ->
                            sender.sendMessage(
                                    ChatColor.GOLD + d.name
                                            + ChatColor.GRAY + " (" + d.id + ")"));
                }
            }

            case "info" -> {
                if (args.length < 2) {
                    sender.sendMessage(
                            ChatColor.RED + "Usage: /disc info <name>");
                    return true;
                }

                Disc d = find(args[1]);

                if (d == null) {
                    sender.sendMessage(ChatColor.RED + "Disc not found.");
                    return true;
                }

                sender.sendMessage(
                        ChatColor.GOLD + d.name + " "
                                + ChatColor.GRAY + "[" + d.id + "]");
                sender.sendMessage("Duration: " + format(d.duration));
                sender.sendMessage(
                        "Texture: " + (d.texture.isBlank() ? "default" : d.texture));
                sender.sendMessage(
                        "Format: " + (d.ogg.isFile()
                                ? "OGG (resource pack)" : "Not converted"));
                sender.sendMessage(
                        "Plays: " + plays.getOrDefault(d.id, 0L));
            }

            case "top" -> {
                sender.sendMessage(
                        ChatColor.GOLD + "CustomDiscs — Most Played");

                plays.entrySet().stream()
                        .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                        .limit(10)
                        .forEach(e -> {
                            Disc d = discs.get(e.getKey());

                            if (d != null) {
                                sender.sendMessage(
                                        ChatColor.YELLOW + "• " + d.name
                                                + " — " + e.getValue() + " plays");
                            }
                        });
            }

            case "stats" -> {
                long total = plays.values().stream()
                        .mapToLong(Long::longValue).sum();

                sender.sendMessage(
                        ChatColor.GOLD + "CustomDiscs statistics");
                sender.sendMessage("Registered discs: " + discs.size());
                sender.sendMessage("Total jukebox plays: " + total);
            }

            case "pack" -> sender.sendMessage(
                    ChatColor.YELLOW + "Generated pack: "
                            + new File(packDir, "CustomDiscs-resourcepack.zip")
                                    .getAbsolutePath()
                            + ". Host it and configure your server resource-pack URL.");

            case "stop" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage("Players only.");
                    return true;
                }

                for (var entry : new ArrayList<>(active.entrySet())) {
                    if (entry.getKey().startsWith(
                            p.getWorld().getUID().toString() + ":")) {

                        // Stop command is local to the player's world in this first test build.
                        String[] xyz = entry.getKey().split(":");

                        try {
                            Location l = new Location(
                                    p.getWorld(),
                                    Integer.parseInt(xyz[1]),
                                    Integer.parseInt(xyz[2]),
                                    Integer.parseInt(xyz[3])
                            );

                            stopAt(l, "");
                        } catch (Exception ignored) {
                        }
                    }
                }

                sender.sendMessage(
                        ChatColor.GREEN
                                + "Stopped tracked custom jukebox playback in your world.");
            }

            case "reload" -> {
                if (!sender.hasPermission("customdiscs.admin")) {
                    sender.sendMessage(ChatColor.RED + "No permission.");
                    return true;
                }

                reloadConfig();
                scan();

                sender.sendMessage(
                        ChatColor.GREEN + "Scanned " + discs.size()
                                + " disc(s) and regenerated the resource pack.");
            }

            default -> sender.sendMessage(
                    ChatColor.RED + "Unknown command. Use /disc help.");
        }

        return true;
    }

    private Disc find(String query) {
        String q = slug(query);

        Disc d = discs.get(q);
        if (d != null) return d;

        return discs.values().stream()
                .filter(x -> x.name.equalsIgnoreCase(query))
                .findFirst()
                .orElse(null);
    }

    @Override
    public List<String> onTabComplete(
            CommandSender s,
            Command c,
            String a,
            String[] args
    ) {
        if (args.length == 1) {
            return Arrays.asList(
                            "help", "get", "list", "info",
                            "top", "stats", "pack", "stop", "reload")
                    .stream()
                    .filter(x -> x.startsWith(args[0].toLowerCase()))
                    .toList();
        }

        if (args.length == 2
                && (args[0].equalsIgnoreCase("get")
                || args[0].equalsIgnoreCase("info"))) {
            return discs.values().stream()
                    .map(d -> d.name)
                    .filter(n -> n.toLowerCase()
                            .startsWith(args[1].toLowerCase()))
                    .toList();
        }

        return List.of();
    }

    private record Disc(
            String id,
            String name,
            File source,
            File ogg,
            String texture,
            long duration
    ) {}
}
