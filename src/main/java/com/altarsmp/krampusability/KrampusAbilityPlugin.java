package com.altarsmp.krampusability;

import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scoreboard.*;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class KrampusAbilityPlugin extends org.bukkit.plugin.java.JavaPlugin implements Listener, CommandExecutor {
    private NamespacedKey heartKey;
    private final Set<UUID> krampusPlayers = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Integer> hitCounts = new ConcurrentHashMap<>();
    private final Map<String, Long> cooldowns = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastSneak = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastLoreUpdate = new ConcurrentHashMap<>();
    private final Map<UUID, Long> chainedUntil = new ConcurrentHashMap<>();
    private final Map<UUID, Long> blizzardUntil = new ConcurrentHashMap<>();

    @Override
    public void onEnable() {
        heartKey = new NamespacedKey(this, "krampus_heart");
        saveDefaultConfig();
        for (String raw : getConfig().getStringList("krampus-players")) {
            try { krampusPlayers.add(UUID.fromString(raw)); } catch (IllegalArgumentException ignored) {}
        }
        Objects.requireNonNull(getCommand("krampusability")).setExecutor(this);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::tickKrampusPlayers, 1L, 5L);
        getLogger().info("KrampusAbility enabled.");
    }

    @Override
    public void onDisable() {
        for (UUID uuid : new HashSet<>(krampusPlayers)) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) clearKrampusEffects(player);
        }
        savePlayers();
    }

    private void savePlayers() {
        getConfig().set("krampus-players", krampusPlayers.stream().map(UUID::toString).toList());
        saveConfig();
    }

    private boolean isHeart(ItemStack item) {
        if (item == null || item.getType() == Material.AIR || !item.hasItemMeta()) return false;
        Byte marker = item.getItemMeta().getPersistentDataContainer().get(heartKey, PersistentDataType.BYTE);
        return marker != null && marker == (byte) 1;
    }

    private ItemStack createHeart(UUID owner) {
        ItemStack item = new ItemStack(Material.NETHER_STAR);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(ChatColor.DARK_RED + "☠ " + ChatColor.RED + "Krampus's Heart");
        meta.setLore(List.of(
                ChatColor.DARK_GRAY + "The heart of the Lord of Eternal Winter.",
                ChatColor.RED + "DIVINE ARTIFACT",
                "",
                ChatColor.DARK_RED + "✦ PASSIVE ABILITIES",
                ChatColor.RED + "Blood Frost " + ChatColor.GRAY + "— On hit",
                ChatColor.DARK_GRAY + "Adds damage, Frostbite and Slowness III.",
                ChatColor.RED + "Cursed Soul " + ChatColor.GRAY + "— Every 3 / 6 hits",
                ChatColor.DARK_GRAY + "Strength I every 3 hits; heals 2 hearts every 6.",
                "",
                ChatColor.DARK_RED + "✦ ACTIVE ABILITIES",
                ChatColor.RED + "Nightmare " + ChatColor.GRAY + "— Right-click",
                ChatColor.DARK_GRAY + "15-block nightmare zone; weakens nearby enemies.",
                ChatColor.RED + "Eternal Blizzard " + ChatColor.GRAY + "— Sneak + right-click",
                ChatColor.DARK_GRAY + "25-block blizzard for 15 seconds.",
                ChatColor.RED + "Chains of Punishment " + ChatColor.GRAY + "— Look at player + Q",
                ChatColor.DARK_GRAY + "Traps the targeted player for 4 seconds.",
                ChatColor.RED + "Krampus's Arrival " + ChatColor.GRAY + "— Double-tap SHIFT",
                ChatColor.DARK_GRAY + "Teleports forward up to 12 blocks.",
                "",
                ChatColor.AQUA + "❄ PERMANENT GIFTS",
                ChatColor.GRAY + "Body invisibility; armor and held items stay visible.",
                ChatColor.GRAY + "Red glow and a continuous cursed winter aura.",
                "",
                ChatColor.DARK_RED + "THE CURSE OF ETERNAL WINTER BEGINS."
        ));
        meta.getPersistentDataContainer().set(heartKey, PersistentDataType.BYTE, (byte) 1);
        meta.setUnbreakable(true);
        item.setItemMeta(meta);
        return item;
    }

    private boolean hasHeart(Player player) {
        for (ItemStack item : player.getInventory().getContents()) if (isHeart(item)) return true;
        return false;
    }

    private void ensureHeart(Player player) {
        if (!krampusPlayers.contains(player.getUniqueId()) || hasHeart(player)) return;
        player.getInventory().addItem(createHeart(player.getUniqueId()));
    }

    private void tickKrampusPlayers() {
        long now = System.currentTimeMillis();
        for (UUID uuid : new HashSet<>(krampusPlayers)) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) continue;
            ensureHeart(player);
            applyPermanentEffects(player);
            Location loc = player.getLocation().add(0, 0.9, 0);
            World world = player.getWorld();
            world.spawnParticle(Particle.SOUL, loc, 2, 0.35, 0.45, 0.35, 0.005);
            world.spawnParticle(Particle.SOUL_FIRE_FLAME, loc, 2, 0.3, 0.45, 0.3, 0.002);
            world.spawnParticle(Particle.SNOWFLAKE, loc, 2, 0.35, 0.5, 0.35, 0.005);
            if (now - lastLoreUpdate.getOrDefault(uuid, 0L) >= 1000L) {
                updateHeartLore(player);
                lastLoreUpdate.put(uuid, now);
            }
            if (chainedUntil.getOrDefault(uuid, 0L) > now) {
                player.setVelocity(new Vector(0, 0, 0));
                player.setFallDistance(0);
            } else chainedUntil.remove(uuid);
            if (blizzardUntil.getOrDefault(uuid, 0L) > now) {
                world.spawnParticle(Particle.SNOWFLAKE, player.getLocation(), 45, 12, 4, 12, 0.03);
                world.spawnParticle(Particle.CLOUD, player.getLocation(), 15, 10, 2, 10, 0.01);
            } else blizzardUntil.remove(uuid);
        }
    }

    private void applyPermanentEffects(Player player) {
        PotionEffect invis = player.getPotionEffect(PotionEffectType.INVISIBILITY);
        if (invis == null || invis.getDuration() < 100) {
            player.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, Integer.MAX_VALUE, 0, true, false, false));
        }
        player.setGlowing(true);
        Scoreboard board = Bukkit.getScoreboardManager().getMainScoreboard();
        String teamName = "kramp" + player.getUniqueId().toString().substring(0, 10);
        Team team = board.getTeam(teamName);
        if (team == null) team = board.registerNewTeam(teamName);
        team.setColor(ChatColor.RED);
        team.setOption(Team.Option.NAME_TAG_VISIBILITY, Team.OptionStatus.ALWAYS);
        if (!team.hasEntry(player.getName())) team.addEntry(player.getName());
    }

    private void clearKrampusEffects(Player player) {
        player.removePotionEffect(PotionEffectType.INVISIBILITY);
        player.setGlowing(false);
        Scoreboard board = Bukkit.getScoreboardManager().getMainScoreboard();
        String teamName = "kramp" + player.getUniqueId().toString().substring(0, 10);
        Team team = board.getTeam(teamName);
        if (team != null) team.unregister();
    }

    private void updateHeartLore(Player player) {
        PlayerInventory inv = player.getInventory();
        for (int slot = 0; slot < inv.getSize(); slot++) {
            ItemStack item = inv.getItem(slot);
            if (!isHeart(item)) continue;
            ItemMeta meta = item.getItemMeta();
            List<String> lore = meta.getLore();
            if (lore == null) continue;
            List<String> updated = new ArrayList<>();
            for (String line : lore) {
                updated.add(line);
                if (line.contains("Nightmare ")) updated.add(cooldownLore(player, "nightmare"));
                if (line.contains("Eternal Blizzard ")) updated.add(cooldownLore(player, "blizzard"));
                if (line.contains("Chains of Punishment ")) updated.add(cooldownLore(player, "chains"));
                if (line.contains("Krampus's Arrival ")) updated.add(cooldownLore(player, "arrival"));
            }
            meta.setLore(updated);
            item.setItemMeta(meta);
        }
    }

    private String cooldownLore(Player player, String ability) {
        long left = Math.max(0, cooldowns.getOrDefault(player.getUniqueId() + ":" + ability, 0L) - System.currentTimeMillis());
        return left > 0 ? ChatColor.RED + "Cooldown: " + ((left + 999) / 1000) + "s" : ChatColor.GREEN + "Ready";
    }

    private boolean onCooldown(Player player, String ability, int seconds) {
        String key = player.getUniqueId() + ":" + ability;
        long now = System.currentTimeMillis();
        long end = cooldowns.getOrDefault(key, 0L);
        if (end > now) {
            player.sendActionBar(ChatColor.RED + abilityName(ability) + " cooldown: " + ((end - now + 999) / 1000) + "s");
            return true;
        }
        cooldowns.put(key, now + seconds * 1000L);
        return false;
    }

    private String abilityName(String key) {
        return switch (key) {
            case "nightmare" -> "Nightmare";
            case "blizzard" -> "Eternal Blizzard";
            case "chains" -> "Chains of Punishment";
            case "arrival" -> "Krampus's Arrival";
            default -> key;
        };
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player) && args.length == 0) {
            sender.sendMessage(ChatColor.RED + "Usage: /krampusability <give|remove|list|reload> [player]");
            return true;
        }
        if (!sender.hasPermission("krampusability.admin")) {
            sender.sendMessage(ChatColor.RED + "You don't have permission.");
            return true;
        }
        if (args.length == 0) {
            sender.sendMessage(ChatColor.RED + "Usage: /krampusability <give|remove|list|reload> [player]");
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "give" -> {
                if (args.length < 2) { sender.sendMessage(ChatColor.RED + "Usage: /krampusability give <player>"); return true; }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) { sender.sendMessage(ChatColor.RED + "That player must be online."); return true; }
                if (!krampusPlayers.add(target.getUniqueId())) { sender.sendMessage(ChatColor.YELLOW + target.getName() + " already has Krampus's power."); return true; }
                savePlayers();
                target.getInventory().addItem(createHeart(target.getUniqueId()));
                awaken(target);
                sender.sendMessage(ChatColor.GREEN + "Granted Krampus's Heart to " + target.getName() + ".");
            }
            case "remove" -> {
                if (args.length < 2) { sender.sendMessage(ChatColor.RED + "Usage: /krampusability remove <player>"); return true; }
                Player target = Bukkit.getPlayerExact(args[1]);
                UUID uuid = target != null ? target.getUniqueId() : Bukkit.getOfflinePlayer(args[1]).getUniqueId();
                if (!krampusPlayers.remove(uuid)) { sender.sendMessage(ChatColor.YELLOW + "That player is not Krampus."); return true; }
                savePlayers();
                if (target != null) {
                    for (int i = 0; i < target.getInventory().getSize(); i++) if (isHeart(target.getInventory().getItem(i))) target.getInventory().setItem(i, null);
                    clearKrampusEffects(target);
                }
                sender.sendMessage(ChatColor.GREEN + "Removed Krampus's power from " + args[1] + ".");
            }
            case "list" -> {
                sender.sendMessage(ChatColor.DARK_RED + "Krampus holders:");
                if (krampusPlayers.isEmpty()) sender.sendMessage(ChatColor.GRAY + "None");
                for (UUID uuid : krampusPlayers) {
                    OfflinePlayer offline = Bukkit.getOfflinePlayer(uuid);
                    sender.sendMessage(ChatColor.RED + "- " + (offline.getName() == null ? uuid : offline.getName()));
                }
            }
            case "reload" -> {
                reloadConfig();
                sender.sendMessage(ChatColor.GREEN + "KrampusAbility configuration reloaded.");
            }
            default -> sender.sendMessage(ChatColor.RED + "Usage: /krampusability <give|remove|list|reload> [player]");
        }
        return true;
    }

    private void awaken(Player player) {
        Bukkit.broadcastMessage("");
        Bukkit.broadcastMessage(ChatColor.AQUA + "❄ " + ChatColor.BOLD + ChatColor.RED + "THE CURSE OF ETERNAL WINTER BEGINS" + ChatColor.AQUA + " ❄");
        Bukkit.broadcastMessage(ChatColor.DARK_RED + "KRAMPUS HAS AWAKENED.");
        Bukkit.broadcastMessage(ChatColor.GRAY + "A new vessel has been chosen. The world shall know eternal winter.");
        Bukkit.broadcastMessage("");
        Location center = player.getLocation().clone();
        World world = player.getWorld();
        world.playSound(center, Sound.ENTITY_WITHER_SPAWN, 1.5f, 0.65f);
        world.playSound(center, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.5f, 0.7f);
        world.spawnParticle(Particle.EXPLOSION, center, 8, 1.2, 1.2, 1.2, 0);
        world.spawnParticle(Particle.SOUL_FIRE_FLAME, center, 180, 1.5, 1.8, 1.5, 0.12);
        world.spawnParticle(Particle.SOUL, center, 150, 1.7, 1.8, 1.7, 0.08);
        world.spawnParticle(Particle.SNOWFLAKE, center, 220, 2.2, 2.0, 2.2, 0.08);
        world.spawnParticle(Particle.LARGE_SMOKE, center, 90, 1.4, 1.2, 1.4, 0.04);
        // Purely visual particles: deliberately no World#createExplosion call.
        player.addPotionEffect(new PotionEffect(PotionEffectType.LEVITATION, 50, 1, true, true, true));
        player.sendTitle(ChatColor.DARK_RED + "☠ KRAMPUS", ChatColor.AQUA + "The winter curse is yours.", 10, 60, 20);
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (player.isOnline() && krampusPlayers.contains(player.getUniqueId())) {
                player.removePotionEffect(PotionEffectType.LEVITATION);
                applyPermanentEffects(player);
            }
        }, 55L);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (krampusPlayers.contains(player.getUniqueId())) {
            Bukkit.getScheduler().runTaskLater(this, () -> { ensureHeart(player); applyPermanentEffects(player); }, 2L);
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        if (!krampusPlayers.contains(event.getPlayer().getUniqueId())) return;
        Bukkit.getScheduler().runTaskLater(this, () -> { ensureHeart(event.getPlayer()); applyPermanentEffects(event.getPlayer()); }, 2L);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (!krampusPlayers.contains(player.getUniqueId())) return;
        event.getDrops().removeIf(this::isHeart);
        for (int slot = 0; slot < player.getInventory().getSize(); slot++) {
            if (isHeart(player.getInventory().getItem(slot))) player.getInventory().setItem(slot, null);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        // Effects are reapplied on join; do not remove the persistent role.
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (isHeart(event.getCurrentItem()) || isHeart(event.getCursor())) {
            Inventory clicked = event.getClickedInventory();
            boolean clickedPlayerInventory = clicked instanceof PlayerInventory;
            if (!clickedPlayerInventory || (isHeart(event.getCursor()) && clicked == event.getView().getTopInventory())) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (!isHeart(event.getOldCursor())) return;
        int topSize = event.getView().getTopInventory().getSize();
        if (event.getRawSlots().stream().anyMatch(slot -> slot < topSize)) event.setCancelled(true);
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent event) {
        if (isHeart(event.getItemDrop().getItemStack())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(ChatColor.RED + "Krampus's Heart cannot be dropped.");
        }
        if (krampusPlayers.contains(event.getPlayer().getUniqueId()) && event.getPlayer().getInventory().getItemInMainHand().getType() == Material.NETHER_STAR) {
            // Q is used for Chains only while the actual marked heart is held.
            if (isHeart(event.getPlayer().getInventory().getItemInMainHand())) {
                event.setCancelled(true);
                activateChains(event.getPlayer());
            }
        }
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (!krampusPlayers.contains(event.getPlayer().getUniqueId())) return;
        if (!isHeart(event.getItem())) return;
        if (event.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_AIR && event.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) return;
        event.setCancelled(true);
        if (event.getPlayer().isSneaking()) activateBlizzard(event.getPlayer());
        else activateNightmare(event.getPlayer());
    }

    @EventHandler
    public void onSneak(PlayerToggleSneakEvent event) {
        if (!event.isSneaking() || !krampusPlayers.contains(event.getPlayer().getUniqueId())) return;
        Player player = event.getPlayer();
        long now = System.currentTimeMillis();
        long previous = lastSneak.getOrDefault(player.getUniqueId(), 0L);
        lastSneak.put(player.getUniqueId(), now);
        if (now - previous <= 450L) activateArrival(player);
    }

    @EventHandler
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker) || !(event.getEntity() instanceof LivingEntity victim)) return;
        if (!krampusPlayers.contains(attacker.getUniqueId())) return;
        event.setDamage(event.getDamage() + 2.0);
        victim.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 100, 2, true, true, true));
        victim.addPotionEffect(new PotionEffect(PotionEffectType.MINING_FATIGUE, 100, 1, true, true, true));
        victim.getWorld().spawnParticle(Particle.SNOWFLAKE, victim.getLocation().add(0, 1, 0), 35, 0.5, 0.8, 0.5, 0.03);
        victim.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME, victim.getLocation().add(0, 1, 0), 15, 0.4, 0.6, 0.4, 0.02);
        int hits = hitCounts.merge(attacker.getUniqueId(), 1, Integer::sum);
        if (hits % 3 == 0) {
            attacker.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 120, 0, true, true, true));
            attacker.sendActionBar(ChatColor.DARK_RED + "☠ Cursed Soul awakens! Strength I");
        }
        if (hits % 6 == 0) {
            double max = Objects.requireNonNull(attacker.getAttribute(Attribute.MAX_HEALTH)).getValue();
            attacker.setHealth(Math.min(max, attacker.getHealth() + 4.0));
            attacker.sendActionBar(ChatColor.RED + "Cursed Soul restores 2 hearts!");
        }
        if (hits % 5 == 0) victim.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 30, 9, true, true, true));
    }

    private List<Player> nearbyEnemies(Player krampus, double radius) {
        return krampus.getNearbyEntities(radius, radius, radius).stream()
                .filter(entity -> entity instanceof Player)
                .map(entity -> (Player) entity)
                .filter(player -> !player.getUniqueId().equals(krampus.getUniqueId()))
                .toList();
    }

    private void activateNightmare(Player player) {
        if (onCooldown(player, "nightmare", 30)) return;
        Location loc = player.getLocation();
        for (Player enemy : nearbyEnemies(player, 15)) {
            enemy.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 120, 0, true, true, true));
            enemy.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 140, 1, true, true, true));
            enemy.getWorld().spawnParticle(Particle.LARGE_SMOKE, enemy.getLocation().add(0, 1, 0), 35, 0.5, 0.8, 0.5, 0.03);
        }
        player.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 160, 1, true, true, true));
        player.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 160, 1, true, true, true));
        loc.getWorld().playSound(loc, Sound.ENTITY_WARDEN_HEARTBEAT, 1.5f, 0.6f);
        loc.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME, loc, 120, 4, 2, 4, 0.08);
        player.sendMessage(ChatColor.DARK_RED + "☠ THE NIGHTMARE BEGINS!");
    }

    private void activateBlizzard(Player player) {
        if (onCooldown(player, "blizzard", 90)) return;
        Location loc = player.getLocation();
        blizzardUntil.put(player.getUniqueId(), System.currentTimeMillis() + 15_000L);
        for (Player enemy : nearbyEnemies(player, 25)) {
            enemy.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 300, 2, true, true, true));
            enemy.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 300, 1, true, true, true));
        }
        player.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 300, 1, true, true, true));
        player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 300, 1, true, true, true));
        loc.getWorld().playSound(loc, Sound.WEATHER_RAIN, 2f, 0.5f);
        loc.getWorld().playSound(loc, Sound.ENTITY_WITHER_AMBIENT, 1.5f, 0.7f);
        loc.getWorld().spawnParticle(Particle.SNOWFLAKE, loc, 500, 12, 5, 12, 0.08);
        loc.getWorld().spawnParticle(Particle.CLOUD, loc, 180, 12, 3, 12, 0.03);
        loc.getWorld().strikeLightningEffect(loc.clone().add(5, 0, 5));
        player.sendMessage(ChatColor.AQUA + "❄ THE ETERNAL BLIZZARD HAS BEGUN!");
    }

    private void activateChains(Player player) {
        if (onCooldown(player, "chains", 40)) return;
        Player target = null;
        for (Entity entity : player.getNearbyEntities(15, 15, 15)) {
            if (!(entity instanceof Player candidate) || candidate.equals(player)) continue;
            if (player.hasLineOfSight(candidate) && candidate.getLocation().distanceSquared(player.getLocation()) <= 225) {
                Vector direction = candidate.getEyeLocation().toVector().subtract(player.getEyeLocation().toVector()).normalize();
                Vector facing = player.getEyeLocation().getDirection().normalize();
                if (direction.dot(facing) > 0.96) { target = candidate; break; }
            }
        }
        if (target == null) {
            player.sendMessage(ChatColor.RED + "Look directly at a player within 15 blocks.");
            cooldowns.remove(player.getUniqueId() + ":chains");
            return;
        }
        Player victim = target;
        chainedUntil.put(victim.getUniqueId(), System.currentTimeMillis() + 4_000L);
        victim.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 80, 9, true, true, true));
        victim.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, 80, 250, true, true, true));
        victim.getWorld().spawnParticle(Particle.BLOCK, victim.getLocation().add(0, 1, 0), 100, 0.6, 1, 0.6, 0.2, Bukkit.createBlockData(Material.PACKED_ICE));
        victim.getWorld().spawnParticle(Particle.SOUL, victim.getLocation().add(0, 1, 0), 60, 0.5, 1, 0.5, 0.02);
        victim.getWorld().playSound(victim.getLocation(), Sound.BLOCK_CHAIN_PLACE, 1.5f, 0.5f);
        player.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 100, 1, true, true, true));
        player.sendMessage(ChatColor.DARK_RED + "⛓ YOUR CHAINS HAVE CLAIMED " + victim.getName().toUpperCase(Locale.ROOT) + "!");
        victim.sendTitle(ChatColor.DARK_RED + "⛓ SENTENCED", ChatColor.GRAY + "Krampus has chained your soul.", 5, 50, 10);
    }

    private void activateArrival(Player player) {
        if (onCooldown(player, "arrival", 20)) return;
        Location start = player.getLocation();
        Vector direction = start.getDirection().setY(0).normalize();
        if (direction.lengthSquared() == 0) direction = new Vector(0, 0, 1);
        Location destination = null;
        for (int distance = 12; distance >= 2; distance--) {
            Location candidate = start.clone().add(direction.clone().multiply(distance));
            candidate.setY(start.getY());
            if (candidate.getBlock().isPassable() && candidate.clone().add(0, 1, 0).getBlock().isPassable()
                    && candidate.clone().subtract(0, 1, 0).getBlock().getType().isSolid()) {
                destination = candidate;
                break;
            }
        }
        if (destination == null) {
            player.sendMessage(ChatColor.RED + "There is no safe space to teleport forward.");
            cooldowns.remove(player.getUniqueId() + ":arrival");
            return;
        }
        start.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME, start, 80, 0.7, 1, 0.7, 0.06);
        start.getWorld().playSound(start, Sound.ENTITY_ENDERMAN_TELEPORT, 1.5f, 0.55f);
        player.teleport(destination);
        destination.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME, destination, 100, 0.8, 1, 0.8, 0.07);
        destination.getWorld().spawnParticle(Particle.SNOWFLAKE, destination, 70, 0.8, 1, 0.8, 0.05);
        for (Player enemy : nearbyEnemies(player, 5)) {
            enemy.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 2, true, true, true));
            enemy.damage(4.0, player);
        }
        player.sendActionBar(ChatColor.RED + "☠ KRAMPUS HAS ARRIVED.");
    }
}
