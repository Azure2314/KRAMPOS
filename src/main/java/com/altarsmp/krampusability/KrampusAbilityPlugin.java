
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
import org.bukkit.inventory.meta.ItemMeta;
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

    private final Set<UUID> krampusPlayers = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Integer> hitCounts = new ConcurrentHashMap<>();
    private final Map<String, Long> cooldowns = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastSneak = new ConcurrentHashMap<>();
    private final Map<UUID, Long> chainedUntil = new ConcurrentHashMap<>();
    private final Map<UUID, Long> blizzardUntil = new ConcurrentHashMap<>();

    @Override
    public void onEnable() {
        heartKey = new NamespacedKey(this, "krampus_heart");
        saveDefaultConfig();

        for (String raw : getConfig().getStringList("krampus-players")) {
            try {
                krampusPlayers.add(UUID.fromString(raw));
            } catch (IllegalArgumentException ignored) {}
        }

        Objects.requireNonNull(getCommand("krampusability")).setExecutor(this);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::tickKrampusPlayers, 1L, 5L);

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

    private boolean isHeart(ItemStack item) {
        if (item == null || item.getType() == Material.AIR || !item.hasItemMeta()) return false;

        Byte marker = item.getItemMeta().getPersistentDataContainer()
                .get(heartKey, PersistentDataType.BYTE);

        return marker != null && marker == (byte) 1;
    }

    private ItemStack createHeart() {
        ItemStack item = new ItemStack(Material.NETHER_STAR);
        ItemMeta meta = item.getItemMeta();

        meta.setDisplayName(ChatColor.DARK_RED + "☠ " +
                ChatColor.RED + "Krampus's Heart");

        meta.setLore(List.of(
                ChatColor.DARK_GRAY + "The heart of the Lord of Eternal Winter.",
                ChatColor.RED + "DIVINE ARTIFACT",
                "",
                ChatColor.DARK_RED + "✦ PASSIVE ABILITIES",
                ChatColor.RED + "Blood Frost " + ChatColor.GRAY + "— On hit",
                ChatColor.DARK_GRAY + "Bonus damage, Slowness III and Frostbite.",
                ChatColor.RED + "Cursed Soul " + ChatColor.GRAY + "— Every 3 / 6 hits",
                ChatColor.DARK_GRAY + "Strength I every 3 hits; heals 2 hearts every 6.",
                "",
                ChatColor.DARK_RED + "✦ ACTIVE ABILITIES",
                ChatColor.RED + "Nightmare " + ChatColor.GRAY + "— Right-click",
                ChatColor.DARK_GRAY + "15-block nightmare zone.",
                ChatColor.RED + "Eternal Blizzard " + ChatColor.GRAY + "— Sneak + right-click",
                ChatColor.DARK_GRAY + "25-block blizzard for 15 seconds.",
                ChatColor.RED + "Chains of Punishment " + ChatColor.GRAY + "— SHIFT + left-click",
                ChatColor.DARK_GRAY + "Freeze a targeted player for 4 seconds.",
                ChatColor.RED + "Krampus's Arrival " + ChatColor.GRAY + "— Double-tap SHIFT",
                ChatColor.DARK_GRAY + "Teleport forward up to 12 blocks.",
                "",
                ChatColor.AQUA + "❄ PERMANENT GIFTS",
                ChatColor.GRAY + "Permanent Speed II.",
                ChatColor.GRAY + "Invisibility, red glow and cursed winter aura.",
                ChatColor.GRAY + "Red eye particles.",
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

    private void applyPermanentEffects(Player player) {
        if (!isKrampus(player)) return;

        player.addPotionEffect(new PotionEffect(
                PotionEffectType.SPEED, Integer.MAX_VALUE, 1, true, false, false));

        player.addPotionEffect(new PotionEffect(
                PotionEffectType.INVISIBILITY, Integer.MAX_VALUE, 0, true, false, false));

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
        player.removePotionEffect(PotionEffectType.SPEED);
        player.removePotionEffect(PotionEffectType.INVISIBILITY);
        player.setGlowing(false);

        Scoreboard board = Bukkit.getScoreboardManager().getMainScoreboard();
        String teamName = "kramp" + player.getUniqueId().toString().substring(0, 10);
        Team team = board.getTeam(teamName);

        if (team != null) team.unregister();
    }

    private void tickKrampusPlayers() {
        long now = System.currentTimeMillis();

        for (UUID uuid : new HashSet<>(krampusPlayers)) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) continue;

            ensureHeart(player);
            applyPermanentEffects(player);

            Location loc = player.getLocation();
            World world = player.getWorld();

            world.spawnParticle(Particle.SOUL, loc.clone().add(0, 0.9, 0),
                    2, 0.35, 0.45, 0.35, 0.005);

            world.spawnParticle(Particle.SOUL_FIRE_FLAME, loc.clone().add(0, 0.9, 0),
                    2, 0.3, 0.45, 0.3, 0.002);

            world.spawnParticle(Particle.SNOWFLAKE, loc.clone().add(0, 0.9, 0),
                    2, 0.35, 0.5, 0.35, 0.005);

            Location eye = player.getEyeLocation();
            Vector right = eye.getDirection().clone()
                    .crossProduct(new Vector(0, 1, 0))
                    .normalize().multiply(0.13);

            Location leftEye = eye.clone().add(right)
                    .add(eye.getDirection().clone().multiply(0.12));

            Location rightEye = eye.clone().subtract(right)
                    .add(eye.getDirection().clone().multiply(0.12));

            Particle.DustOptions red = new Particle.DustOptions(Color.RED, 1.5f);

            world.spawnParticle(Particle.DUST, leftEye, 2,
                    0.015, 0.015, 0.015, red);

            world.spawnParticle(Particle.DUST, rightEye, 2,
                    0.015, 0.015, 0.015, red);

            if (chainedUntil.getOrDefault(uuid, 0L) > now) {
                player.setVelocity(new Vector(0, 0, 0));
                player.setFallDistance(0);
            } else {
                chainedUntil.remove(uuid);
            }

            if (blizzardUntil.getOrDefault(uuid, 0L) > now) {
                world.spawnParticle(Particle.SNOWFLAKE, loc,
                        45, 12, 4, 12, 0.03);
                world.spawnParticle(Particle.CLOUD, loc,
                        15, 10, 2, 10, 0.01);
            } else {
                blizzardUntil.remove(uuid);
            }
        }
    }

    private boolean onCooldown(Player player, String ability, int seconds) {
        String key = player.getUniqueId() + ":" + ability;
        long now = System.currentTimeMillis();
        long end = cooldowns.getOrDefault(key, 0L);

        if (end > now) {
            player.sendActionBar(ChatColor.RED + ability +
                    " cooldown: " + ((end - now + 999) / 1000) + "s");
            return true;
        }

        cooldowns.put(key, now + seconds * 1000L);
        return false;
    }

    private void awaken(Player player) {
        Bukkit.broadcastMessage("");
        Bukkit.broadcastMessage(ChatColor.AQUA + "❄ " +
                ChatColor.BOLD + ChatColor.RED +
                "THE CURSE OF ETERNAL WINTER BEGINS");
        Bukkit.broadcastMessage(ChatColor.DARK_RED + "KRAMPUS HAS AWAKENED.");
        Bukkit.broadcastMessage("");

        Location loc = player.getLocation();
        World world = player.getWorld();

        world.playSound(loc, Sound.ENTITY_WITHER_SPAWN, 1.5f, 0.65f);
        world.playSound(loc, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.5f, 0.7f);
        world.spawnParticle(Particle.SOUL_FIRE_FLAME, loc, 180, 1.5, 1.8, 1.5, 0.12);
        world.spawnParticle(Particle.SOUL, loc, 150, 1.7, 1.8, 1.7, 0.08);
        world.spawnParticle(Particle.SNOWFLAKE, loc, 220, 2.2, 2.0, 2.2, 0.08);
        world.spawnParticle(Particle.LARGE_SMOKE, loc, 90, 1.4, 1.2, 1.4, 0.04);

        player.addPotionEffect(new PotionEffect(
                PotionEffectType.LEVITATION, 50, 1, true, true, true));

        player.sendTitle(ChatColor.DARK_RED + "☠ KRAMPUS",
                ChatColor.AQUA + "The winter curse is yours.", 10, 60, 20);

        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (player.isOnline() && isKrampus(player)) {
                player.removePotionEffect(PotionEffectType.LEVITATION);
                applyPermanentEffects(player);
            }
        }, 55L);
    }

    private void removeKrampus(Player player, String message) {
        UUID uuid = player.getUniqueId();

        krampusPlayers.remove(uuid);
        hitCounts.remove(uuid);
        lastSneak.remove(uuid);
        chainedUntil.remove(uuid);
        blizzardUntil.remove(uuid);
        cooldowns.keySet().removeIf(key -> key.startsWith(uuid + ":"));

        PlayerInventory inv = player.getInventory();

        for (int i = 0; i < inv.getSize(); i++) {
            if (isHeart(inv.getItem(i))) inv.setItem(i, null);
        }

        clearKrampusEffects(player);
        savePlayers();

        player.sendMessage(ChatColor.RED + message);

        Location loc = player.getLocation();
        loc.getWorld().playSound(loc, Sound.ENTITY_WITHER_DEATH, 1.5f, 0.7f);
        loc.getWorld().spawnParticle(Particle.SOUL, loc, 100, 1, 1, 1, 0.08);
        loc.getWorld().spawnParticle(Particle.SNOWFLAKE, loc, 120, 1, 1, 1, 0.08);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command,
                             String label, String[] args) {

        if (args.length == 0) {
            sender.sendMessage(ChatColor.RED +
                    "Usage: /krampusability <give|remove|list|reload> [player]");
            return true;
        }

        if (!sender.hasPermission("krampusability.admin")) {
            sender.sendMessage(ChatColor.RED + "You don't have permission.");
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "give" -> {
                if (args.length < 2) {
                    sender.sendMessage(ChatColor.RED +
                            "Usage: /krampusability give <player>");
                    return true;
                }

                Player target = Bukkit.getPlayerExact(args[1]);

                if (target == null) {
                    sender.sendMessage(ChatColor.RED + "That player must be online.");
                    return true;
                }

                if (!krampusPlayers.add(target.getUniqueId())) {
                    sender.sendMessage(ChatColor.YELLOW +
                            target.getName() + " already has Krampus's power.");
                    return true;
                }

                savePlayers();
                target.getInventory().addItem(createHeart());
                awaken(target);

                sender.sendMessage(ChatColor.GREEN +
                        "Granted Krampus's Heart to " + target.getName() + ".");
            }

            case "remove" -> {
                if (args.length < 2) {
                    sender.sendMessage(ChatColor.RED +
                            "Usage: /krampusability remove <player>");
                    return true;
                }

                Player target = Bukkit.getPlayerExact(args[1]);

                if (target == null) {
                    sender.sendMessage(ChatColor.RED +
                            "That player must be online.");
                    return true;
                }

                removeKrampus(target, "An admin removed your Krampus powers.");
                sender.sendMessage(ChatColor.GREEN +
                        "Removed Krampus's power from " + target.getName() + ".");
            }

            case "list" -> {
                sender.sendMessage(ChatColor.DARK_RED + "Krampus holders:");

                if (krampusPlayers.isEmpty()) {
                    sender.sendMessage(ChatColor.GRAY + "None");
                }

                for (UUID uuid : krampusPlayers) {
                    OfflinePlayer offline = Bukkit.getOfflinePlayer(uuid);
                    sender.sendMessage(ChatColor.RED + "- " +
                            (offline.getName() == null ? uuid : offline.getName()));
                }
            }

            case "reload" -> {
                reloadConfig();
                sender.sendMessage(ChatColor.GREEN +
                        "KrampusAbility configuration reloaded.");
            }

            default -> sender.sendMessage(ChatColor.RED +
                    "Usage: /krampusability <give|remove|list|reload> [player]");
        }

        return true;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();

        if (isKrampus(player)) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                ensureHeart(player);
                applyPermanentEffects(player);
            }, 2L);
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        // Krampus powers are NOT restored after death.
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();

        if (!isKrampus(player)) return;

        event.getDrops().removeIf(this::isHeart);
        removeKrampus(player, "You have lost the curse of Krampus forever.");
        Bukkit.broadcastMessage(ChatColor.DARK_RED +
                "☠ " + player.getName() + " HAS LOST THE CURSE OF KRAMPUS.");
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();

        if (!isKrampus(player)) return;
        if (!isHeart(event.getItem())) return;

        if (event.getAction() == Action.RIGHT_CLICK_AIR ||
                event.getAction() == Action.RIGHT_CLICK_BLOCK) {

            event.setCancelled(true);

            if (player.isSneaking()) activateBlizzard(player);
            else activateNightmare(player);
        }

        if (event.getAction() == Action.LEFT_CLICK_AIR ||
                event.getAction() == Action.LEFT_CLICK_BLOCK) {

            if (player.isSneaking()) {
                event.setCancelled(true);
                activateChains(player);
            }
        }
    }

    @EventHandler
    public void onSneak(PlayerToggleSneakEvent event) {
        if (!event.isSneaking()) return;

        Player player = event.getPlayer();
        if (!isKrampus(player)) return;

        long now = System.currentTimeMillis();
        long previous = lastSneak.getOrDefault(player.getUniqueId(), 0L);

        lastSneak.put(player.getUniqueId(), now);

        if (now - previous <= 450L) activateArrival(player);
    }

    @EventHandler
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker)) return;
        if (!(event.getEntity() instanceof LivingEntity victim)) return;
        if (!isKrampus(attacker)) return;

        event.setDamage(event.getDamage() + 2.0);

        victim.addPotionEffect(new PotionEffect(
                PotionEffectType.SLOWNESS, 100, 2, true, true, true));

        victim.addPotionEffect(new PotionEffect(
                PotionEffectType.MINING_FATIGUE, 100, 1, true, true, true));

        victim.getWorld().spawnParticle(Particle.SNOWFLAKE,
                victim.getLocation().add(0, 1, 0),
                35, 0.5, 0.8, 0.5, 0.03);

        victim.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME,
                victim.getLocation().add(0, 1, 0),
                15, 0.4, 0.6, 0.4, 0.02);

        int hits = hitCounts.merge(attacker.getUniqueId(), 1, Integer::sum);

        if (hits % 3 == 0) {
            attacker.addPotionEffect(new PotionEffect(
                    PotionEffectType.STRENGTH, 120, 0, true, true, true));

            attacker.sendActionBar(ChatColor.DARK_RED +
                    "☠ Cursed Soul awakens! Strength I");
        }

        if (hits % 6 == 0) {
            double max = Objects.requireNonNull(
                    attacker.getAttribute(Attribute.MAX_HEALTH)).getValue();

            attacker.setHealth(Math.min(max, attacker.getHealth() + 4.0));
            attacker.sendActionBar(ChatColor.RED +
                    "Cursed Soul restores 2 hearts!");
        }

        if (hits % 5 == 0) {
            victim.addPotionEffect(new PotionEffect(
                    PotionEffectType.SLOWNESS, 30, 9, true, true, true));
        }
    }

    private List<Player> nearbyEnemies(Player krampus, double radius) {
        return krampus.getNearbyEntities(radius, radius, radius).stream()
                .filter(entity -> entity instanceof Player)
                .map(entity -> (Player) entity)
                .filter(player -> !player.equals(krampus))
                .filter(player -> player.getLocation().distanceSquared(
                        krampus.getLocation()) <= radius * radius)
                .toList();
    }

    private void activateNightmare(Player player) {
        if (onCooldown(player, "Nightmare", 30)) return;

        Location loc = player.getLocation();

        for (Player enemy : nearbyEnemies(player, 15)) {
            enemy.addPotionEffect(new PotionEffect(
                    PotionEffectType.DARKNESS, 120, 0, true, true, true));

            enemy.addPotionEffect(new PotionEffect(
                    PotionEffectType.SLOWNESS, 140, 1, true, true, true));

            enemy.getWorld().spawnParticle(Particle.LARGE_SMOKE,
                    enemy.getLocation().add(0, 1, 0),
                    35, 0.5, 0.8, 0.5, 0.03);
        }

        player.addPotionEffect(new PotionEffect(
                PotionEffectType.STRENGTH, 160, 1, true, true, true));

        player.addPotionEffect(new PotionEffect(
                PotionEffectType.SPEED, 160, 1, true, true, true));

        loc.getWorld().playSound(loc, Sound.ENTITY_WARDEN_HEARTBEAT, 1.5f, 0.6f);
        loc.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME,
                loc, 120, 4, 2, 4, 0.08);

        player.sendMessage(ChatColor.DARK_RED + "☠ THE NIGHTMARE BEGINS!");
    }

    private void activateBlizzard(Player player) {
        if (onCooldown(player, "Eternal Blizzard", 90)) return;

        Location loc = player.getLocation();

        blizzardUntil.put(player.getUniqueId(),
                System.currentTimeMillis() + 15_000L);

        for (Player enemy : nearbyEnemies(player, 25)) {
            enemy.addPotionEffect(new PotionEffect(
                    PotionEffectType.SLOWNESS, 300, 2, true, true, true));

            enemy.addPotionEffect(new PotionEffect(
                    PotionEffectType.WEAKNESS, 300, 1, true, true, true));
        }

        player.addPotionEffect(new PotionEffect(
                PotionEffectType.STRENGTH, 300, 1, true, true, true));

        player.addPotionEffect(new PotionEffect(
                PotionEffectType.RESISTANCE, 300, 1, true, true, true));

        loc.getWorld().playSound(loc, Sound.WEATHER_RAIN, 2f, 0.5f);
        loc.getWorld().playSound(loc, Sound.ENTITY_WITHER_AMBIENT, 1.5f, 0.7f);

        loc.getWorld().spawnParticle(Particle.SNOWFLAKE,
                loc, 500, 12, 5, 12, 0.08);

        loc.getWorld().spawnParticle(Particle.CLOUD,
                loc, 180, 12, 3, 12, 0.03);

        loc.getWorld().strikeLightningEffect(loc.clone().add(5, 0, 5));

        player.sendMessage(ChatColor.AQUA +
                "❄ THE ETERNAL BLIZZARD HAS BEGUN!");
    }

    private void activateChains(Player player) {
        if (onCooldown(player, "Chains of Punishment", 40)) return;

        Player target = null;

        for (Entity entity : player.getNearbyEntities(15, 15, 15)) {
            if (!(entity instanceof Player candidate) || candidate.equals(player)) continue;
            if (!player.hasLineOfSight(candidate)) continue;

            if (candidate.getLocation().distanceSquared(
                    player.getLocation()) > 225) continue;

            Vector direction = candidate.getEyeLocation().toVector()
                    .subtract(player.getEyeLocation().toVector()).normalize();

            Vector facing = player.getEyeLocation().getDirection().normalize();

            if (direction.dot(facing) > 0.96) {
                target = candidate;
                break;
            }
        }

        if (target == null) {
            player.sendMessage(ChatColor.RED +
                    "Look directly at a player within 15 blocks.");

            cooldowns.remove(player.getUniqueId() +
                    ":Chains of Punishment");
            return;
        }

        Player victim = target;

        chainedUntil.put(victim.getUniqueId(),
                System.currentTimeMillis() + 4_000L);

        victim.addPotionEffect(new PotionEffect(
                PotionEffectType.SLOWNESS, 80, 9, true, true, true));

        victim.addPotionEffect(new PotionEffect(
                PotionEffectType.JUMP_BOOST, 80, 250, true, true, true));

        victim.getWorld().spawnParticle(Particle.BLOCK,
                victim.getLocation().add(0, 1, 0),
                100, 0.6, 1, 0.6, 0.2,
                Bukkit.createBlockData(Material.PACKED_ICE));

        victim.getWorld().spawnParticle(Particle.SOUL,
                victim.getLocation().add(0, 1, 0),
                60, 0.5, 1, 0.5, 0.02);

        victim.getWorld().playSound(
                victim.getLocation(), Sound.BLOCK_CHAIN_PLACE, 1.5f, 0.5f);

        player.addPotionEffect(new PotionEffect(
                PotionEffectType.SPEED, 100, 1, true, true, true));

        player.sendMessage(ChatColor.DARK_RED +
                "⛓ YOUR CHAINS HAVE CLAIMED " +
                victim.getName().toUpperCase(Locale.ROOT) + "!");

        victim.sendTitle(
                ChatColor.DARK_RED + "⛓ SENTENCED",
                ChatColor.GRAY + "Krampus has chained your soul.",
                5, 50, 10);
    }

    private void activateArrival(Player player) {
        if (onCooldown(player, "Krampus's Arrival", 20)) return;

        Location start = player.getLocation();
        Vector direction = start.getDirection().setY(0).normalize();

        if (direction.lengthSquared() == 0) {
            direction = new Vector(0, 0, 1);
        }

        Location destination = null;

        for (int distance = 12; distance >= 2; distance--) {
            Location candidate = start.clone()
                    .add(direction.clone().multiply(distance));

            candidate.setY(start.getY());

            if (candidate.getBlock().isPassable()
                    && candidate.clone().add(0, 1, 0).getBlock().isPassable()
                    && candidate.clone().subtract(0, 1, 0)
                    .getBlock().getType().isSolid()) {

                destination = candidate;
                break;
            }
        }

        if (destination == null) {
            player.sendMessage(ChatColor.RED +
                    "There is no safe space to teleport forward.");

            cooldowns.remove(player.getUniqueId() +
                    ":Krampus's Arrival");
            return;
        }

        start.getWorld().spawnParticle(
                Particle.SOUL_FIRE_FLAME, start, 80, 0.7, 1, 0.7, 0.06);

        start.getWorld().playSound(
                start, Sound.ENTITY_ENDERMAN_TELEPORT, 1.5f, 0.55f);

        player.teleport(destination);

        destination.getWorld().spawnParticle(
                Particle.SOUL_FIRE_FLAME, destination, 100, 0.8, 1, 0.8, 0.07);

        destination.getWorld().spawnParticle(
                Particle.SNOWFLAKE, destination, 70, 0.8, 1, 0.8, 0.05);

        for (Player enemy : nearbyEnemies(player, 5)) {
            enemy.addPotionEffect(new PotionEffect(
                    PotionEffectType.SLOWNESS, 60, 2, true, true, true));

            enemy.damage(4.0, player);
        }

        player.sendActionBar(ChatColor.RED +
                "☠ KRAMPUS HAS ARRIVED.");
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent event) {
        if (isHeart(event.getItemDrop().getItemStack())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(ChatColor.RED +
                    "Krampus's Heart cannot be dropped.");
        }
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (isHeart(event.getCurrentItem()) || isHeart(event.getCursor())) {
            Inventory clicked = event.getClickedInventory();

            if (!(clicked instanceof PlayerInventory) ||
                    (isHeart(event.getCursor()) &&
                            clicked == event.getView().getTopInventory())) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (!isHeart(event.getOldCursor())) return;

        int topSize = event.getView().getTopInventory().getSize();

        if (event.getRawSlots().stream().anyMatch(slot -> slot < topSize)) {
            event.setCancelled(true);
        }
    }
}
