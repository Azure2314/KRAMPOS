package com.altarsmp.krampusability;

import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.*;
import org.bukkit.inventory.meta.trim.ArmorTrim;
import org.bukkit.inventory.meta.trim.TrimMaterial;
import org.bukkit.inventory.meta.trim.TrimPattern;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scoreboard.*;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class KrampusAbilityPlugin extends org.bukkit.plugin.java.JavaPlugin
        implements Listener, CommandExecutor {

    private NamespacedKey heartKey;
    private NamespacedKey compassKey;
    private NamespacedKey trackerTargetKey;

    private final Set<UUID> krampusPlayers = ConcurrentHashMap.newKeySet();

    private final Map<UUID, Integer> hitCounts = new ConcurrentHashMap<>();
    private final Map<String, Long> cooldowns = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastSneak = new ConcurrentHashMap<>();
    private final Map<UUID, Long> chainedUntil = new ConcurrentHashMap<>();
    private final Map<UUID, Long> blizzardUntil = new ConcurrentHashMap<>();

    // Auto-Crit tracking
    private final Set<UUID> autoCritActive = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Integer> swingIds = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> hitSwingIds = new ConcurrentHashMap<>();

    // Player tracker
    private final Map<UUID, UUID> selectedTargets = new ConcurrentHashMap<>();
    private final Set<UUID> offlineNotified = ConcurrentHashMap.newKeySet();

    private static final String TRACKER_TITLE = ChatColor.DARK_RED + "Player Tracker";

    @Override
    public void onEnable() {
        heartKey = new NamespacedKey(this, "krampus_heart");
        compassKey = new NamespacedKey(this, "player_tracker");
        trackerTargetKey = new NamespacedKey(this, "tracker_target");

        saveDefaultConfig();

        for (String raw : getConfig().getStringList("krampus-players")) {
            try {
                krampusPlayers.add(UUID.fromString(raw));
            } catch (IllegalArgumentException ignored) {}
        }

        Objects.requireNonNull(getCommand("krampusability")).setExecutor(this);
        Objects.requireNonNull(getCommand("compass")).setExecutor(this);

        getServer().getPluginManager().registerEvents(this, this);

        getServer().getScheduler().runTaskTimer(
                this, this::tickKrampusPlayers, 1L, 5L);

        getServer().getScheduler().runTaskTimer(
                this, this::updateTrackers, 10L, 10L);

        getLogger().info("KrampusAbility enabled.");
    }

    @Override
    public void onDisable() {
        savePlayers();
    }

    private void savePlayers() {
        getConfig().set("krampus-players",
                krampusPlayers.stream().map(UUID::toString).toList());
        saveConfig();
    }

    private boolean isKrampus(Player player) {
        return krampusPlayers.contains(player.getUniqueId());
    }

    // --------------------------------------------------
    // KRAMPUS HEART
    // --------------------------------------------------

    private boolean isHeart(ItemStack item) {
        if (item == null || item.getType() == Material.AIR
                || !item.hasItemMeta()) return false;

        Byte marker = item.getItemMeta().getPersistentDataContainer()
                .get(heartKey, PersistentDataType.BYTE);

        return marker != null && marker == (byte) 1;
    }

    private ItemStack createHeart() {
        ItemStack item = new ItemStack(Material.NETHER_STAR);
        ItemMeta meta = item.getItemMeta();

        meta.setDisplayName(ChatColor.DARK_RED + "☠ "
                + ChatColor.RED + "Krampus's Heart");

        meta.setLore(List.of(
                ChatColor.DARK_GRAY + "The heart of the Lord of Eternal Winter.",
                ChatColor.RED + "DIVINE ARTIFACT",
                "",
                ChatColor.DARK_RED + "✦ PASSIVE ABILITIES",
                ChatColor.RED + "Blood Frost " + ChatColor.GRAY + "— On hit",
                ChatColor.DARK_GRAY + "Bonus damage, Slowness III and Frostbite.",
                ChatColor.RED + "Auto-Crit " + ChatColor.GRAY + "— Passive",
                ChatColor.DARK_GRAY + "Critical hits continue until you miss a swing.",
                "",
                ChatColor.DARK_RED + "✦ ACTIVE ABILITIES",
                ChatColor.RED + "Nightmare " + ChatColor.GRAY + "— Right-click",
                ChatColor.DARK_GRAY + "15-block nightmare zone.",
                ChatColor.RED + "Eternal Blizzard " + ChatColor.GRAY + "— Sneak + right-click",
                ChatColor.DARK_GRAY + "25-block blizzard for 15 seconds.",
                ChatColor.RED + "Chains of Punishment " + ChatColor.GRAY + "— SHIFT + left-click",
                ChatColor.DARK_GRAY + "Freeze a targeted player for 4 seconds.",
                ChatColor.RED + "Krampus's Arrival " + ChatColor.GRAY + "— Double-tap SHIFT",
                ChatColor.DARK_GRAY + "Teleport to your crosshair up to 15 blocks.",
                "",
                ChatColor.AQUA + "❄ PERMANENT GIFTS",
                ChatColor.GRAY + "Maximum health increased to 20 hearts (40 HP).",
                ChatColor.GRAY + "Permanent Speed II.",
                ChatColor.GRAY + "Invisibility and cursed winter aura.",
                ChatColor.GRAY + "Bright red eye particles.",
                ChatColor.GRAY + "Krampus Netherite armor trims.",
                "",
                ChatColor.DARK_RED + "THE CURSE OF ETERNAL WINTER BEGINS."
        ));

        meta.getPersistentDataContainer().set(
                heartKey, PersistentDataType.BYTE, (byte) 1);

        meta.setUnbreakable(true);
        item.setItemMeta(meta);

        return item;
    }

    private boolean hasHeart(Player player) {
        for (ItemStack item : player.getInventory().getContents()) {
            if (isHeart(item)) return true;
        }
        return false;
    }

    private void ensureHeart(Player player) {
        if (!isKrampus(player) || hasHeart(player)) return;
        player.getInventory().addItem(createHeart());
    }

    // --------------------------------------------------
    // KRAMPUS ARMOR TRIMS
    // --------------------------------------------------

    private void applyKrampusTrim(ItemStack item, TrimPattern pattern) {
        if (item == null || item.getType() == Material.AIR) return;
        if (!item.getType().name().startsWith("NETHERITE_")) return;

        if (!(item.getItemMeta() instanceof ArmorMeta meta)) return;

        meta.setTrim(new ArmorTrim(TrimMaterial.REDSTONE, pattern));
        item.setItemMeta(meta);
    }

    private void applyKrampusArmor(Player player) {
        PlayerInventory inv = player.getInventory();

        ItemStack[] armor = inv.getArmorContents();

        // Armor order: boots, leggings, chestplate, helmet
        applyKrampusTrim(armor[0], TrimPattern.SPIRE);
        applyKrampusTrim(armor[1], TrimPattern.SNOUT);
        applyKrampusTrim(armor[2], TrimPattern.RIB);
        applyKrampusTrim(armor[3], TrimPattern.SILENCE);

        inv.setArmorContents(armor);
    }

    // --------------------------------------------------
    // PERMANENT EFFECTS
    // --------------------------------------------------

    private void applyPermanentEffects(Player player) {
        if (!isKrampus(player)) return;

        applyKrampusHealth(player);

        player.addPotionEffect(new PotionEffect(
                PotionEffectType.SPEED,
                Integer.MAX_VALUE, 1, true, false, false));

        player.addPotionEffect(new PotionEffect(
                PotionEffectType.INVISIBILITY,
                Integer.MAX_VALUE, 0, true, false, false));

        player.setGlowing(true);

        Scoreboard board = Bukkit.getScoreboardManager().getMainScoreboard();

        String teamName = "kramp"
                + player.getUniqueId().toString().substring(0, 10);

        Team team = board.getTeam(teamName);

        if (team == null) {
            team = board.registerNewTeam(teamName);
        }

        team.setColor(ChatColor.RED);
        team.setOption(
                Team.Option.NAME_TAG_VISIBILITY,
                Team.OptionStatus.ALWAYS);

        if (!team.hasEntry(player.getName())) {
            team.addEntry(player.getName());
        }
    }

    private void applyKrampusHealth(Player player) {
        var attribute = player.getAttribute(Attribute.MAX_HEALTH);
        if (attribute == null) return;
        attribute.setBaseValue(40.0);
    }

    private void removeKrampusHealth(Player player) {
        var attribute = player.getAttribute(Attribute.MAX_HEALTH);
        if (attribute == null) return;
        attribute.setBaseValue(20.0);

        if (player.getHealth() > 20.0) {
            player.setHealth(20.0);
        }
    }

    private void clearKrampusEffects(Player player) {
        player.removePotionEffect(PotionEffectType.SPEED);
        player.removePotionEffect(PotionEffectType.INVISIBILITY);
        player.setGlowing(false);

        Scoreboard board = Bukkit.getScoreboardManager().getMainScoreboard();

        String teamName = "kramp"
                + player.getUniqueId().toString().substring(0, 10);

        Team team = board.getTeam(teamName);

        if (team != null) team.unregister();
    }

    // --------------------------------------------------
    // PARTICLES AND KRAMPUS TICK
    // --------------------------------------------------

    private void tickKrampusPlayers() {
        long now = System.currentTimeMillis();

        for (UUID uuid : new HashSet<>(krampusPlayers)) {
            Player player = Bukkit.getPlayer(uuid);

            if (player == null || !player.isOnline()) continue;

            ensureHeart(player);
            applyPermanentEffects(player);

            Location loc = player.getLocation();
            World world = player.getWorld();

            world.spawnParticle(
                    Particle.SOUL,
                    loc.clone().add(0, 0.9, 0),
                    2, 0.35, 0.45, 0.35, 0.005);

            world.spawnParticle(
                    Particle.SOUL_FIRE_FLAME,
                    loc.clone().add(0, 0.9, 0),
                    2, 0.3, 0.45, 0.3, 0.002);

            world.spawnParticle(
                    Particle.SNOWFLAKE,
                    loc.clone().add(0, 0.9, 0),
                    2, 0.35, 0.5, 0.35, 0.005);

            // Brighter red eye particles, including while standing still.
            Location eye = player.getEyeLocation();
            Vector direction = eye.getDirection().normalize();

            Vector right = direction.clone()
                    .crossProduct(new Vector(0, 1, 0))
                    .normalize()
                    .multiply(0.11);

            Location eyeCenter = eye.clone().add(direction.clone().multiply(0.16));

            Location leftEye = eyeCenter.clone().add(right);
            Location rightEye = eyeCenter.clone().subtract(right);

            Particle.DustOptions red =
                    new Particle.DustOptions(Color.fromRGB(255, 0, 0), 2.5f);

            world.spawnParticle(
                    Particle.DUST, leftEye, 5,
                    0.01, 0.01, 0.01, red);

            world.spawnParticle(
                    Particle.DUST, rightEye, 5,
                    0.01, 0.01, 0.01, red);

            if (chainedUntil.getOrDefault(uuid, 0L) > now) {
                player.setVelocity(new Vector(0, 0, 0));
                player.setFallDistance(0);
            } else {
                chainedUntil.remove(uuid);
            }

            if (blizzardUntil.getOrDefault(uuid, 0L) > now) {
                world.spawnParticle(
                        Particle.SNOWFLAKE, loc,
                        45, 12, 4, 12, 0.03);

                world.spawnParticle(
                        Particle.CLOUD, loc,
                        15, 10, 2, 10, 0.01);
            } else {
                blizzardUntil.remove(uuid);
            }
        }
    }

    // --------------------------------------------------
    // COOLDOWNS
    // --------------------------------------------------

    private boolean onCooldown(Player player, String ability, int seconds) {
        String key = player.getUniqueId() + ":" + ability;

        long now = System.currentTimeMillis();
        long end = cooldowns.getOrDefault(key, 0L);

        if (end > now) {
            player.sendActionBar(ChatColor.RED + ability
                    + " cooldown: " + ((end - now + 999) / 1000) + "s");
            return true;
        }

        cooldowns.put(key, now + seconds * 1000L);
        return false;
    }

    // --------------------------------------------------
    // AWAKENING
    // --------------------------------------------------

    private void awaken(Player player) {
        applyKrampusHealth(player);
        player.setHealth(40.0);

        Bukkit.broadcastMessage("");
        Bukkit.broadcastMessage(ChatColor.AQUA + "❄ "
                + ChatColor.BOLD + ChatColor.RED
                + "THE CURSE OF ETERNAL WINTER BEGINS");

        Bukkit.broadcastMessage(
                ChatColor.DARK_RED + "KRAMPUS HAS AWAKENED.");

        Bukkit.broadcastMessage("");

        Location loc = player.getLocation();
        World world = player.getWorld();

        world.playSound(
                loc, Sound.ENTITY_WITHER_SPAWN, 1.5f, 0.65f);

        world.playSound(
                loc, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.5f, 0.7f);

        world.spawnParticle(
                Particle.SOUL_FIRE_FLAME,
                loc, 180, 1.5, 1.8, 1.5, 0.12);

        world.spawnParticle(
                Particle.SOUL,
                loc, 150, 1.7, 1.8, 1.7, 0.08);

        world.spawnParticle(
                Particle.SNOWFLAKE,
                loc, 220, 2.2, 2.0, 2.2, 0.08);

        world.spawnParticle(
                Particle.LARGE_SMOKE,
                loc, 90, 1.4, 1.2, 1.4, 0.04);

        player.addPotionEffect(new PotionEffect(
                PotionEffectType.LEVITATION,
                50, 1, true, true, true));

        player.sendTitle(
                ChatColor.DARK_RED + "☠ KRAMPUS",
                ChatColor.AQUA + "The winter curse is yours.",
                10, 60, 20);

        applyKrampusArmor(player);

        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (player.isOnline() && isKrampus(player)) {
                player.removePotionEffect(PotionEffectType.LEVITATION);
                applyPermanentEffects(player);
                applyKrampusArmor(player);
            }
        }, 55L);
    }

    // --------------------------------------------------
    // REMOVE KRAMPUS
    // --------------------------------------------------

    private void removeKrampus(Player player, String message) {
        UUID uuid = player.getUniqueId();

        krampusPlayers.remove(uuid);
        removeKrampusHealth(player);
        hitCounts.remove(uuid);
        lastSneak.remove(uuid);
        chainedUntil.remove(uuid);
        blizzardUntil.remove(uuid);

        autoCritActive.remove(uuid);
        swingIds.remove(uuid);
        hitSwingIds.remove(uuid);

        cooldowns.keySet().removeIf(
                key -> key.startsWith(uuid + ":"));

        PlayerInventory inv = player.getInventory();

        for (int i = 0; i < inv.getSize(); i++) {
            if (isHeart(inv.getItem(i))) {
                inv.setItem(i, null);
            }
        }

        clearKrampusEffects(player);
        savePlayers();

        player.sendMessage(ChatColor.RED + message);

        Location loc = player.getLocation();

        loc.getWorld().playSound(
                loc, Sound.ENTITY_WITHER_DEATH, 1.5f, 0.7f);

        loc.getWorld().spawnParticle(
                Particle.SOUL, loc, 100, 1, 1, 1, 0.08);

        loc.getWorld().spawnParticle(
                Particle.SNOWFLAKE, loc, 120, 1, 1, 1, 0.08);
    }

    // --------------------------------------------------
    // COMMANDS
    // --------------------------------------------------

    @Override
    public boolean onCommand(
            CommandSender sender,
            Command command,
            String label,
            String[] args) {

        // PLAYER TRACKER COMMAND
        if (command.getName().equalsIgnoreCase("compass")) {

            if (!sender.hasPermission("krampusability.admin")) {
                sender.sendMessage(
                        ChatColor.RED + "You don't have permission.");
                return true;
            }

            if (args.length != 2
                    || !args[0].equalsIgnoreCase("give")) {

                sender.sendMessage(
                        ChatColor.RED + "Usage: /compass give <player>");
                return true;
            }

            Player target = Bukkit.getPlayerExact(args[1]);

            if (target == null) {
                sender.sendMessage(
                        ChatColor.RED + "That player must be online.");
                return true;
            }

            target.getInventory().addItem(createTrackerCompass());

            sender.sendMessage(
                    ChatColor.GREEN + "Gave a Player Tracker to "
                            + target.getName() + ".");

            return true;
        }

        // KRAMPUS COMMANDS
        if (args.length == 0) {
            sender.sendMessage(ChatColor.RED
                    + "Usage: /krampusability <give|remove|list|reload> [player]");
            return true;
        }

        if (!sender.hasPermission("krampusability.admin")) {
            sender.sendMessage(
                    ChatColor.RED + "You don't have permission.");
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {

            case "give" -> {
                if (args.length < 2) {
                    sender.sendMessage(
                            ChatColor.RED + "Usage: /krampusability give <player>");
                    return true;
                }

                Player target = Bukkit.getPlayerExact(args[1]);

                if (target == null) {
                    sender.sendMessage(
                            ChatColor.RED + "That player must be online.");
                    return true;
                }

                if (!krampusPlayers.add(target.getUniqueId())) {
                    sender.sendMessage(ChatColor.YELLOW
                            + target.getName()
                            + " already has Krampus's power.");
                    return true;
                }

                savePlayers();
                target.getInventory().addItem(createHeart());

                awaken(target);

                sender.sendMessage(ChatColor.GREEN
                        + "Granted Krampus's Heart to "
                        + target.getName() + ".");
            }

            case "remove" -> {
                if (args.length < 2) {
                    sender.sendMessage(
                            ChatColor.RED + "Usage: /krampusability remove <player>");
                    return true;
                }

                Player target = Bukkit.getPlayerExact(args[1]);

                if (target == null) {
                    sender.sendMessage(
                            ChatColor.RED + "That player must be online.");
                    return true;
                }

                removeKrampus(
                        target, "An admin removed your Krampus powers.");

                sender.sendMessage(ChatColor.GREEN
                        + "Removed Krampus's power from "
                        + target.getName() + ".");
            }

            case "list" -> {
                sender.sendMessage(
                        ChatColor.DARK_RED + "Krampus holders:");

                if (krampusPlayers.isEmpty()) {
                    sender.sendMessage(ChatColor.GRAY + "None");
                }

                for (UUID uuid : krampusPlayers) {
                    OfflinePlayer offline = Bukkit.getOfflinePlayer(uuid);

                    sender.sendMessage(ChatColor.RED + "- "
                            + (offline.getName() == null
                            ? uuid : offline.getName()));
                }
            }

            case "reload" -> {
                reloadConfig();

                sender.sendMessage(
                        ChatColor.GREEN
                                + "KrampusAbility configuration reloaded.");
            }

            default -> sender.sendMessage(ChatColor.RED
                    + "Usage: /krampusability <give|remove|list|reload> [player]");
        }

        return true;
    }

    // --------------------------------------------------
    // PLAYER TRACKER COMPASS
    // --------------------------------------------------

    private ItemStack createTrackerCompass() {
        ItemStack item = new ItemStack(Material.COMPASS);
        ItemMeta meta = item.getItemMeta();

        meta.setDisplayName(
                ChatColor.DARK_RED + "Player Tracker");

        meta.setLore(List.of(
                ChatColor.GRAY + "Right-click to open the player list.",
                ChatColor.RED + "Select a player's head to track them."
        ));

        meta.getPersistentDataContainer().set(
                compassKey, PersistentDataType.BYTE, (byte) 1);

        item.setItemMeta(meta);

        return item;
    }

    private boolean isTrackerCompass(ItemStack item) {
        if (item == null || item.getType() != Material.COMPASS
                || !item.hasItemMeta()) return false;

        Byte marker = item.getItemMeta()
                .getPersistentDataContainer()
                .get(compassKey, PersistentDataType.BYTE);

        return marker != null && marker == (byte) 1;
    }

    private ItemStack findTrackerCompass(Player player) {
        ItemStack main = player.getInventory().getItemInMainHand();

        if (isTrackerCompass(main)) return main;

        ItemStack off = player.getInventory().getItemInOffHand();

        if (isTrackerCompass(off)) return off;

        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (isTrackerCompass(item)) return item;
        }

        return null;
    }

    private void openTrackerMenu(Player player) {
        TrackerMenuHolder holder = new TrackerMenuHolder();

        Inventory menu = Bukkit.createInventory(
                holder, 54, TRACKER_TITLE);

        holder.inventory = menu;

        int slot = 0;

        for (Player online : Bukkit.getOnlinePlayers()) {
            if (online.equals(player)) continue;
            if (slot >= 45) break;

            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta meta = (SkullMeta) head.getItemMeta();

            meta.setOwningPlayer(online);
            meta.setDisplayName(
                    ChatColor.RED + online.getName());

            meta.setLore(List.of(
                    ChatColor.GRAY + "Click to track this player.",
                    ChatColor.DARK_GRAY + online.getUniqueId()
                            .toString()
            ));

            meta.getPersistentDataContainer().set(
                    trackerTargetKey,
                    PersistentDataType.STRING,
                    online.getUniqueId().toString());

            head.setItemMeta(meta);
            menu.setItem(slot++, head);
        }

        if (slot == 0) {
            ItemStack empty = new ItemStack(Material.BARRIER);
            ItemMeta meta = empty.getItemMeta();

            meta.setDisplayName(
                    ChatColor.RED + "No other players online");

            empty.setItemMeta(meta);
            menu.setItem(22, empty);
        }

        player.openInventory(menu);
    }

    private void selectTrackerTarget(Player player, UUID targetId) {
        Player target = Bukkit.getPlayer(targetId);

        if (target == null || !target.isOnline()) {
            player.sendMessage(
                    ChatColor.RED + "That player is no longer online.");
            return;
        }

        ItemStack compass = findTrackerCompass(player);

        if (compass == null) {
            player.sendMessage(
                    ChatColor.RED + "You need your Player Tracker compass.");
            return;
        }

        ItemMeta meta = compass.getItemMeta();

        meta.getPersistentDataContainer().set(
                trackerTargetKey,
                PersistentDataType.STRING,
                targetId.toString());

        meta.setDisplayName(
                ChatColor.DARK_RED + "Tracking: "
                        + ChatColor.RED + target.getName());

        meta.setLore(List.of(
                ChatColor.GRAY + "Currently tracking "
                        + target.getName() + ".",
                ChatColor.YELLOW + "Right-click to select another player."
        ));

        compass.setItemMeta(meta);

        selectedTargets.put(player.getUniqueId(), targetId);
        offlineNotified.remove(player.getUniqueId());

        player.sendMessage(
                ChatColor.GREEN + "Now tracking "
                        + target.getName() + ".");
    }

    private void updateTrackers() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            ItemStack compass = findTrackerCompass(player);

            if (compass == null) continue;

            ItemMeta meta = compass.getItemMeta();

            String rawTarget = meta.getPersistentDataContainer().get(
                    trackerTargetKey,
                    PersistentDataType.STRING);

            if (rawTarget == null) continue;

            UUID targetId;

            try {
                targetId = UUID.fromString(rawTarget);
            } catch (IllegalArgumentException ignored) {
                continue;
            }

            Player target = Bukkit.getPlayer(targetId);

            if (target == null || !target.isOnline()) {
                if (offlineNotified.add(player.getUniqueId())) {
                    player.sendMessage(
                            ChatColor.RED + "Your tracked player has left the server.");
                }
                continue;
            }

            offlineNotified.remove(player.getUniqueId());

            if (!player.getWorld().equals(target.getWorld())) {
                player.sendActionBar(
                        ChatColor.RED + "Your target is in another world.");
                continue;
            }

            if (!(meta instanceof CompassMeta compassMeta)) continue;

            compassMeta.setLodestone(target.getLocation());
            compassMeta.setLodestoneTracked(false);

            compass.setItemMeta(compassMeta);
        }
    }

    private static class TrackerMenuHolder implements InventoryHolder {
        private Inventory inventory;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    // --------------------------------------------------
    // JOIN / RESPAWN / DEATH
    // --------------------------------------------------

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();

        if (isKrampus(player)) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (!player.isOnline() || !isKrampus(player)) return;

                ensureHeart(player);
                applyPermanentEffects(player);
                applyKrampusArmor(player);
            }, 2L);
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        // Krampus powers are not restored after death.
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();

        if (!isKrampus(player)) return;

        event.getDrops().removeIf(this::isHeart);

        removeKrampus(
                player, "You have lost the curse of Krampus forever.");

        Bukkit.broadcastMessage(ChatColor.DARK_RED
                + "☠ " + player.getName()
                + " HAS LOST THE CURSE OF KRAMPUS.");
    }

    // --------------------------------------------------
    // PLAYER INTERACTIONS
    // --------------------------------------------------

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        Action action = event.getAction();

        // PLAYER TRACKER COMPASS
        if (isTrackerCompass(event.getItem())) {

            event.setCancelled(true);
            event.setUseItemInHand(Event.Result.DENY);
            event.setUseInteractedBlock(Event.Result.DENY);

            if (action == Action.RIGHT_CLICK_AIR
                    || action == Action.RIGHT_CLICK_BLOCK) {
                openTrackerMenu(player);
            }

            return;
        }

        // KRAMPUS HEART
        if (!isKrampus(player)) return;
        if (!isHeart(event.getItem())) return;

        if (action == Action.RIGHT_CLICK_AIR
                || action == Action.RIGHT_CLICK_BLOCK) {

            event.setCancelled(true);

            if (player.isSneaking()) {
                activateBlizzard(player);
            } else {
                activateNightmare(player);
            }
        }

        if (action == Action.LEFT_CLICK_AIR
                || action == Action.LEFT_CLICK_BLOCK) {

            if (player.isSneaking()) {
                event.setCancelled(true);
                activateChains(player);
            }
        }
    }

    // --------------------------------------------------
    // TRACKER GUI CLICK
    // --------------------------------------------------

    @EventHandler
    public void onTrackerMenuClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder()
                instanceof TrackerMenuHolder)) return;

        event.setCancelled(true);

        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (event.getClickedInventory() != event.getView().getTopInventory()) return;

        ItemStack clicked = event.getCurrentItem();

        if (clicked == null || !clicked.hasItemMeta()) return;

        String rawTarget = clicked.getItemMeta()
                .getPersistentDataContainer()
                .get(trackerTargetKey, PersistentDataType.STRING);

        if (rawTarget == null) return;

        try {
            UUID targetId = UUID.fromString(rawTarget);
            selectTrackerTarget(player, targetId);
            player.closeInventory();
        } catch (IllegalArgumentException ignored) {}
    }

    @EventHandler
    public void onTrackerMenuDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder()
                instanceof TrackerMenuHolder) {
            event.setCancelled(true);
        }
    }

    // --------------------------------------------------
    // AUTO-CRIT
    // --------------------------------------------------

    @EventHandler
    public void onArmSwing(PlayerAnimationEvent event) {
        Player player = event.getPlayer();

        if (!isKrampus(player)) return;
        if (event.getAnimationType()
                != PlayerAnimationType.ARM_SWING) return;

        UUID uuid = player.getUniqueId();

        int swingId = swingIds.merge(uuid, 1, Integer::sum);

        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (!player.isOnline() || !isKrampus(player)) return;

            int latestSwing = swingIds.getOrDefault(uuid, 0);
            int latestHit = hitSwingIds.getOrDefault(uuid, -1);

            if (latestSwing == swingId && latestHit != swingId) {
                if (autoCritActive.remove(uuid)) {
                    player.sendActionBar(
                            ChatColor.RED + "Auto-Crit ended! You missed.");
                }
            }
        }, 1L);
    }

    // --------------------------------------------------
    // SNEAK ABILITY
    // --------------------------------------------------

    @EventHandler
    public void onSneak(PlayerToggleSneakEvent event) {
        if (!event.isSneaking()) return;

        Player player = event.getPlayer();

        if (!isKrampus(player)) return;

        long now = System.currentTimeMillis();
        long previous = lastSneak.getOrDefault(
                player.getUniqueId(), 0L);

        lastSneak.put(player.getUniqueId(), now);

        if (now - previous <= 450L) {
            activateArrival(player);
        }
    }

    // --------------------------------------------------
    // DAMAGE / BLOOD FROST / AUTO-CRIT
    // --------------------------------------------------

    @EventHandler
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker)) return;
        if (!(event.getEntity() instanceof LivingEntity victim)) return;
        if (!isKrampus(attacker)) return;

        UUID uuid = attacker.getUniqueId();

        hitSwingIds.put(uuid, swingIds.getOrDefault(uuid, 0));

        if (!autoCritActive.contains(uuid)) {
            autoCritActive.add(uuid);
            attacker.sendActionBar(
                    ChatColor.RED + "☠ AUTO-CRIT ACTIVATED!");
        } else {
            event.setDamage(event.getDamage() * 1.5);

            Location hitLocation = victim.getLocation().add(0, 1, 0);
            victim.getWorld().spawnParticle(
                    Particle.CRIT,
                    hitLocation,
                    18, 0.35, 0.45, 0.35, 0.12);

            victim.getWorld().playSound(
                    victim.getLocation(),
                    Sound.ENTITY_PLAYER_ATTACK_CRIT,
                    1.0f, 1.0f);
        }

        // Blood Frost bonus damage remains separate.
        event.setDamage(event.getDamage() + 2.0);

        victim.addPotionEffect(new PotionEffect(
                PotionEffectType.SLOWNESS,
                100, 2, true, true, true));

        victim.addPotionEffect(new PotionEffect(
                PotionEffectType.MINING_FATIGUE,
                100, 1, true, true, true));

        victim.getWorld().spawnParticle(
                Particle.SNOWFLAKE,
                victim.getLocation().add(0, 1, 0),
                35, 0.5, 0.8, 0.5, 0.03);

        victim.getWorld().spawnParticle(
                Particle.SOUL_FIRE_FLAME,
                victim.getLocation().add(0, 1, 0),
                15, 0.4, 0.6, 0.4, 0.02);

        int hits = hitCounts.merge(uuid, 1, Integer::sum);

        if (hits % 5 == 0) {
            victim.addPotionEffect(new PotionEffect(
                    PotionEffectType.SLOWNESS,
                    30, 9, true, true, true));
        }
    }

    // --------------------------------------------------
    // NEARBY ENEMIES
    // --------------------------------------------------

    private List<Player> nearbyEnemies(Player krampus, double radius) {
        return krampus.getNearbyEntities(radius, radius, radius).stream()
                .filter(entity -> entity instanceof Player)
                .map(entity -> (Player) entity)
                .filter(player -> !player.equals(krampus))
                .filter(player -> player.getLocation().distanceSquared(
                        krampus.getLocation()) <= radius * radius)
                .toList();
    }

    // --------------------------------------------------
    // NIGHTMARE
    // --------------------------------------------------

    private void activateNightmare(Player player) {
        if (onCooldown(player, "Nightmare", 30)) return;

        Location loc = player.getLocation();

        for (Player enemy : nearbyEnemies(player, 15)) {
            enemy.addPotionEffect(new PotionEffect(
                    PotionEffectType.DARKNESS,
                    120, 0, true, true, true));

            enemy.addPotionEffect(new PotionEffect(
                    PotionEffectType.SLOWNESS,
                    140, 1, true, true, true));

            enemy.getWorld().spawnParticle(
                    Particle.LARGE_SMOKE,
                    enemy.getLocation().add(0, 1, 0),
                    35, 0.5, 0.8, 0.5, 0.03);
        }

        player.addPotionEffect(new PotionEffect(
                PotionEffectType.STRENGTH,
                160, 1, true, true, true));

        player.addPotionEffect(new PotionEffect(
                PotionEffectType.SPEED,
                160, 1, true, true, true));

        loc.getWorld().playSound(
                loc, Sound.ENTITY_WARDEN_HEARTBEAT, 1.5f, 0.6f);

        loc.getWorld().spawnParticle(
                Particle.SOUL_FIRE_FLAME,
                loc, 120, 4, 2, 4, 0.08);

        player.sendMessage(
                ChatColor.DARK_RED + "☠ THE NIGHTMARE BEGINS!");
    }

    // --------------------------------------------------
    // ETERNAL BLIZZARD
    // --------------------------------------------------

    private void activateBlizzard(Player player) {
        if (onCooldown(player, "Eternal Blizzard", 90)) return;

        Location loc = player.getLocation();

        blizzardUntil.put(
                player.getUniqueId(),
                System.currentTimeMillis() + 15_000L);

        for (Player enemy : nearbyEnemies(player, 25)) {
            enemy.addPotionEffect(new PotionEffect(
                    PotionEffectType.SLOWNESS,
                    300, 2, true, true, true));

            enemy.addPotionEffect(new PotionEffect(
                    PotionEffectType.WEAKNESS,
                    300, 1, true, true, true));
        }

        player.addPotionEffect(new PotionEffect(
                PotionEffectType.STRENGTH,
                300, 1, true, true, true));

        player.addPotionEffect(new PotionEffect(
                PotionEffectType.RESISTANCE,
                300, 1, true, true, true));

        loc.getWorld().playSound(
                loc, Sound.WEATHER_RAIN, 2f, 0.5f);

        loc.getWorld().playSound(
                loc, Sound.ENTITY_WITHER_AMBIENT, 1.5f, 0.7f);

        loc.getWorld().spawnParticle(
                Particle.SNOWFLAKE,
                loc, 500, 12, 5, 12, 0.08);

        loc.getWorld().spawnParticle(
                Particle.CLOUD,
                loc, 180, 12, 3, 12, 0.03);

        loc.getWorld().strikeLightningEffect(
                loc.clone().add(5, 0, 5));

        player.sendMessage(
                ChatColor.AQUA + "❄ THE ETERNAL BLIZZARD HAS BEGUN!");
    }

    // --------------------------------------------------
    // CHAINS OF PUNISHMENT
    // --------------------------------------------------

    private void activateChains(Player player) {
        if (onCooldown(player, "Chains of Punishment", 40)) return;

        Player target = null;

        for (Entity entity : player.getNearbyEntities(15, 15, 15)) {
            if (!(entity instanceof Player candidate)
                    || candidate.equals(player)) continue;

            if (!player.hasLineOfSight(candidate)) continue;

            if (candidate.getLocation().distanceSquared(
                    player.getLocation()) > 225) continue;

            Vector direction = candidate.getEyeLocation().toVector()
                    .subtract(player.getEyeLocation().toVector())
                    .normalize();

            Vector facing = player.getEyeLocation()
                    .getDirection().normalize();

            if (direction.dot(facing) > 0.96) {
                target = candidate;
                break;
            }
        }

        if (target == null) {
            player.sendMessage(ChatColor.RED
                    + "Look directly at a player within 15 blocks.");

            cooldowns.remove(
                    player.getUniqueId() + ":Chains of Punishment");

            return;
        }

        Player victim = target;

        chainedUntil.put(
                victim.getUniqueId(),
                System.currentTimeMillis() + 4_000L);

        victim.addPotionEffect(new PotionEffect(
                PotionEffectType.SLOWNESS,
                80, 9, true, true, true));

        victim.addPotionEffect(new PotionEffect(
                PotionEffectType.JUMP_BOOST,
                80, 250, true, true, true));

        victim.getWorld().spawnParticle(
                Particle.BLOCK,
                victim.getLocation().add(0, 1, 0),
                100, 0.6, 1, 0.6, 0.2,
                Bukkit.createBlockData(Material.PACKED_ICE));

        victim.getWorld().spawnParticle(
                Particle.SOUL,
                victim.getLocation().add(0, 1, 0),
                60, 0.5, 1, 0.5, 0.02);

        victim.getWorld().playSound(
                victim.getLocation(),
                Sound.BLOCK_CHAIN_PLACE, 1.5f, 0.5f);

        player.addPotionEffect(new PotionEffect(
                PotionEffectType.SPEED,
                100, 1, true, true, true));

        player.sendMessage(ChatColor.DARK_RED
                + "⛓ YOUR CHAINS HAVE CLAIMED "
                + victim.getName().toUpperCase(Locale.ROOT) + "!");

        victim.sendTitle(
                ChatColor.DARK_RED + "⛓ SENTENCED",
                ChatColor.GRAY + "Krampus has chained your soul.",
                5, 50, 10);
    }

    // --------------------------------------------------
    // KRAMPUS'S ARRIVAL / BLINK
    // --------------------------------------------------

    private void activateArrival(Player player) {
        if (onCooldown(player, "Krampus's Arrival", 20)) return;

        Location start = player.getLocation();
        org.bukkit.util.RayTraceResult trace = player.rayTraceBlocks(15.0);

        if (trace == null || trace.getHitBlock() == null
                || trace.getHitBlockFace() == null) {
            player.sendMessage(ChatColor.RED
                    + "No block found within 15 blocks of your crosshair.");
            cooldowns.remove(
                    player.getUniqueId() + ":Krampus's Arrival");
            return;
        }

        Vector hit = trace.getHitPosition();
        Vector face = trace.getHitBlockFace().getDirection();

        Location surface = new Location(
                start.getWorld(),
                hit.getX() + face.getX() * 0.8,
                hit.getY() + face.getY() * 0.8,
                hit.getZ() + face.getZ() * 0.8,
                start.getYaw(), start.getPitch());

        Location destination = null;

        for (int yOffset = 2; yOffset >= -3; yOffset--) {
            Location candidate = surface.clone();
            candidate.setY(Math.floor(hit.getY()) + yOffset);

            if (!candidate.getBlock().isPassable()) continue;
            if (!candidate.clone().add(0, 1, 0).getBlock().isPassable()) continue;
            if (!candidate.clone().subtract(0, 1, 0).getBlock()
                    .getType().isSolid()) continue;

            destination = candidate;
            break;
        }

        if (destination == null) {
            player.sendMessage(ChatColor.RED
                    + "There is no safe standing spot beside that location.");
            cooldowns.remove(
                    player.getUniqueId() + ":Krampus's Arrival");
            return;
        }

        start.getWorld().spawnParticle(
                Particle.SOUL_FIRE_FLAME,
                start, 80, 0.7, 1, 0.7, 0.06);

        start.getWorld().playSound(
                start, Sound.ENTITY_ENDERMAN_TELEPORT, 1.5f, 0.55f);

        player.teleport(destination);

        destination.getWorld().spawnParticle(
                Particle.SOUL_FIRE_FLAME,
                destination, 100, 0.8, 1, 0.8, 0.07);

        destination.getWorld().spawnParticle(
                Particle.SNOWFLAKE,
                destination, 70, 0.8, 1, 0.8, 0.05);

        for (Player enemy : nearbyEnemies(player, 5)) {
            enemy.addPotionEffect(new PotionEffect(
                    PotionEffectType.SLOWNESS,
                    60, 2, true, true, true));

            enemy.damage(4.0, player);
        }

        player.sendActionBar(
                ChatColor.RED + "☠ KRAMPUS HAS ARRIVED.");
    }

    // --------------------------------------------------
    // ITEM PROTECTION
    // --------------------------------------------------

    @EventHandler
    public void onDrop(PlayerDropItemEvent event) {
        if (isHeart(event.getItemDrop().getItemStack())) {
            event.setCancelled(true);

            event.getPlayer().sendMessage(
                    ChatColor.RED + "Krampus's Heart cannot be dropped.");
        }
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (isHeart(event.getCurrentItem())
                || isHeart(event.getCursor())) {

            Inventory clicked = event.getClickedInventory();

            if (!(clicked instanceof PlayerInventory)
                    || (isHeart(event.getCursor())
                    && clicked == event.getView().getTopInventory())) {

                event.setCancelled(true);
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (!isHeart(event.getOldCursor())) return;

        int topSize = event.getView().getTopInventory().getSize();

        if (event.getRawSlots().stream()
                .anyMatch(slot -> slot < topSize)) {
            event.setCancelled(true);
        }
    }
}
