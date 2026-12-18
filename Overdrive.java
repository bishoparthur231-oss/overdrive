package overdrive;

import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.event.block.Action;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.*;

public class Overdrive extends JavaPlugin implements Listener {
    // Balance settings: change these after testing
    static final int COST = 30, HEAT_PER_HIT = 10, DRAIN = 3, HOOKS = 16;
    static final long ABILITY_CD = 15_000, CHANGE_CD = 30 * 60_000, COMBAT = 8_000;

    enum Core { HOOK, BLINK, MIRROR, BREAKER, FROST, QUAKE, PHANTOM, LEECH, ANCHOR, SWAP }

    static class State {
        int heat, leechHits;
        long abilityReady, lastCombat, mirror, breaker, frost, noAttack, anchor, burnUntil;
    }

    private final Map<UUID, State> states = new HashMap<>();
    private NamespacedKey coreKey, changeKey, crystalKey;

    @Override
    public void onEnable() {
        coreKey = new NamespacedKey(this, "core");
        changeKey = new NamespacedKey(this, "changed");
        crystalKey = new NamespacedKey(this, "crystal");
        getServer().getPluginManager().registerEvents(this, this);

        Bukkit.removeRecipe(NamespacedKey.minecraft("tripwire_hook"));
        ShapedRecipe hooks = new ShapedRecipe(new NamespacedKey(this, "hooks"),
                new ItemStack(Material.TRIPWIRE_HOOK, HOOKS));
        hooks.shape("I", "S", "P");
        hooks.setIngredient('I', Material.IRON_INGOT);
        hooks.setIngredient('S', Material.STICK);
        hooks.setIngredient('P', new RecipeChoice.MaterialChoice(Tag.PLANKS));
        Bukkit.addRecipe(hooks);

        // One craftable Core Crystal per Core: diamond + amethyst shard + a themed item
        for (Core c : Core.values()) {
            ShapelessRecipe r = new ShapelessRecipe(new NamespacedKey(this, "craft_" + c.name().toLowerCase()), crystal(c));
            r.addIngredient(Material.DIAMOND);
            r.addIngredient(Material.AMETHYST_SHARD);
            r.addIngredient(theme(c));
            Bukkit.addRecipe(r);
        }

        // Once a second: drain heat and show the bar
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            long now = System.currentTimeMillis();
            for (Player p : Bukkit.getOnlinePlayers()) {
                State s = state(p);
                if (now - s.lastCombat > COMBAT) s.heat = Math.max(0, s.heat - DRAIN);
                if (s.heat >= 50)
                    p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 30, 0));
                Core c = core(p);
                long wait = Math.max(0, (s.abilityReady - now + 999) / 1000);
                say(p, "Heat " + s.heat + "/100 | " + (c == null ? "use /core" : c.name())
                        + (wait > 0 ? " (" + wait + "s)" : ""));
            }
        }, 20, 20);
    }

    private State state(Player p) { return states.computeIfAbsent(p.getUniqueId(), k -> new State()); }

    private Core core(Player p) {
        String name = p.getPersistentDataContainer().get(coreKey, PersistentDataType.STRING);
        return name == null ? null : Core.valueOf(name);
    }

    private void say(Player p, String text) { p.sendActionBar(Component.text(text)); }

    private Material theme(Core c) {
        return switch (c) {
            case HOOK -> Material.TRIPWIRE_HOOK;
            case BLINK -> Material.ENDER_PEARL;
            case MIRROR -> Material.QUARTZ_BLOCK;
            case BREAKER -> Material.NETHERITE_SCRAP;
            case FROST -> Material.BLUE_ICE;
            case QUAKE -> Material.DRIPSTONE_BLOCK;
            case PHANTOM -> Material.PHANTOM_MEMBRANE;
            case LEECH -> Material.FERMENTED_SPIDER_EYE;
            case ANCHOR -> Material.OBSIDIAN;
            case SWAP -> Material.ENDER_EYE;
        };
    }

    private static NamedTextColor tint(Core c) {
        return switch (c) {
            case HOOK -> NamedTextColor.AQUA;
            case BLINK -> NamedTextColor.DARK_PURPLE;
            case MIRROR -> NamedTextColor.WHITE;
            case BREAKER -> NamedTextColor.GOLD;
            case FROST -> NamedTextColor.AQUA;
            case QUAKE -> NamedTextColor.YELLOW;
            case PHANTOM -> NamedTextColor.GRAY;
            case LEECH -> NamedTextColor.RED;
            case ANCHOR -> NamedTextColor.BLUE;
            case SWAP -> NamedTextColor.LIGHT_PURPLE;
        };
    }

    private ItemStack crystal(Core c) {
        ItemStack item = new ItemStack(Material.AMETHYST_SHARD);
        ItemMeta m = item.getItemMeta();
        String name = c.name().charAt(0) + c.name().substring(1).toLowerCase();
        m.displayName(Component.text(name + " Core").color(tint(c))
                .decoration(TextDecoration.ITALIC, false).decorate(TextDecoration.BOLD));
        m.lore(List.of(
                Component.text("Right-click to bind this Core.").color(NamedTextColor.GRAY)
                        .decoration(TextDecoration.ITALIC, false),
                Component.text("F = ability, Sneak + F = Overdrive").color(NamedTextColor.DARK_GRAY)
                        .decoration(TextDecoration.ITALIC, false)));
        m.setItemModel(new NamespacedKey(this, c.name().toLowerCase())); // custom texture from the pack
        m.setEnchantmentGlintOverride(true);
        m.getPersistentDataContainer().set(crystalKey, PersistentDataType.STRING, c.name());
        item.setItemMeta(m);
        return item;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        // /core give <player> <core>
        if (args.length == 3 && args[0].equalsIgnoreCase("give") && sender.hasPermission("overdrive.admin")) {
            Player t = Bukkit.getPlayerExact(args[1]);
            Core c = null;
            for (Core x : Core.values()) if (x.name().equalsIgnoreCase(args[2])) c = x;
            if (t == null || c == null) {
                sender.sendMessage("Usage: /core give <player> <" + Arrays.toString(Core.values()) + ">");
                return true;
            }
            t.getInventory().addItem(crystal(c));
            sender.sendMessage("Gave " + c + " Core to " + t.getName());
        } else sender.sendMessage("Craft Core Crystals, then right-click one to bind it.");
        return true;
    }

    @EventHandler
    public void onUseCrystal(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack item = e.getItem();
        if (item == null || !item.hasItemMeta()) return;
        String name = item.getItemMeta().getPersistentDataContainer().get(crystalKey, PersistentDataType.STRING);
        if (name == null) return;
        e.setCancelled(true);

        Player p = e.getPlayer();
        Core pick = Core.valueOf(name), old = core(p);
        if (pick == old) return;
        long now = System.currentTimeMillis();
        var data = p.getPersistentDataContainer();
        long changed = data.getOrDefault(changeKey, PersistentDataType.LONG, 0L);
        if (now - state(p).lastCombat < COMBAT) { p.sendMessage("Not during combat."); return; }
        if (old != null && now - changed < CHANGE_CD) {
            p.sendMessage("You can change Core again in " + ((CHANGE_CD - now + changed) / 60_000 + 1) + " min.");
            return;
        }
        item.setAmount(item.getAmount() - 1);
        if (old != null) p.getInventory().addItem(crystal(old)).values()
                .forEach(left -> p.getWorld().dropItem(p.getLocation(), left)); // old Core comes back
        data.set(coreKey, PersistentDataType.STRING, pick.name());
        data.set(changeKey, PersistentDataType.LONG, now);
        p.sendMessage("Core bound: " + pick + ". F = ability, Sneak + F = Overdrive.");
        p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1, 1.2f);
    }

    @EventHandler
    public void onSwapKey(PlayerSwapHandItemsEvent e) {
        Player p = e.getPlayer();
        if (core(p) == null) return;
        e.setCancelled(true);
        State s = state(p);
        long now = System.currentTimeMillis();

        if (p.isSneaking()) {
            if (s.heat < 100) return;
            s.heat = 0;
            s.burnUntil = now + 14_000; // no heat gain during Overdrive and burnout
            effect(p, PotionEffectType.STRENGTH, 8, 0);
            effect(p, PotionEffectType.SPEED, 8, 1);
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (!p.isOnline() || p.isDead()) return;
                p.removePotionEffect(PotionEffectType.SPEED);
                effect(p, PotionEffectType.SLOWNESS, 6, 0);
                effect(p, PotionEffectType.WEAKNESS, 6, 0);
            }, 160);
            return;
        }
        if (s.heat < 50 || now < s.abilityReady) return;
        if (!use(p, s, core(p), now)) return;
        s.heat -= COST;
        s.abilityReady = now + ABILITY_CD;
    }

    private void effect(LivingEntity e, PotionEffectType type, int seconds, int level) {
        e.addPotionEffect(new PotionEffect(type, seconds * 20, level));
    }

    /** Returns false if there was no valid target, so no Heat is spent. */
    private boolean use(Player p, State s, Core core, long now) {
        Entity seen = p.getTargetEntity(12, false);
        Player target = seen instanceof Player t ? t : null;
        switch (core) {
            case HOOK -> {
                if (target == null) return false;
                if (!target.isBlocking())
                    target.setVelocity(p.getLocation().toVector()
                            .subtract(target.getLocation().toVector()).normalize().multiply(1.3).setY(0.35));
            }
            case BLINK -> {
                Location to = p.getLocation();
                var step = to.getDirection().setY(0).normalize().multiply(0.5);
                for (int i = 0; i < 12; i++) {
                    Location next = to.clone().add(step);
                    if (!next.getBlock().isPassable() || !next.clone().add(0, 1, 0).getBlock().isPassable()) break;
                    to = next;
                }
                p.teleport(to);
                s.noAttack = now + 1000;
            }
            case SWAP -> {
                if (target == null) return false;
                Location mine = p.getLocation(), theirs = target.getLocation();
                p.teleport(theirs);
                target.teleport(mine);
            }
            case QUAKE -> {
                p.getWorld().playSound(p.getLocation(), Sound.ENTITY_WARDEN_SONIC_CHARGE, 1, 1.5f);
                Bukkit.getScheduler().runTaskLater(this, () -> {
                    if (!p.isOnline() || p.isDead()) return;
                    for (Entity near : p.getNearbyEntities(4, 2, 4))
                        if (near instanceof Player t) t.setVelocity(t.getVelocity().setY(0.9));
                }, 20);
            }
            case PHANTOM -> effect(p, PotionEffectType.INVISIBILITY, 4, 0);
            case MIRROR -> s.mirror = now + 3000;
            case BREAKER -> s.breaker = now + 4000;
            case FROST -> s.frost = now + 4000;
            case LEECH -> s.leechHits = 3;
            case ANCHOR -> {
                s.anchor = now + 5000;
                effect(p, PotionEffectType.SLOWNESS, 5, 0);
            }
        }
        return true;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (!(e.getDamager() instanceof Player a) || !(e.getEntity() instanceof Player v)) return;
        State as = state(a), vs = state(v);
        long now = System.currentTimeMillis();
        if (now < as.noAttack) { e.setCancelled(true); return; }
        as.lastCombat = vs.lastCombat = now;

        if (now < as.breaker) {
            as.breaker = 0;
            v.setCooldown(Material.SHIELD, 100);
            v.clearActiveItem();
        }
        if (v.isBlocking()) return;

        if (now > as.burnUntil) as.heat = Math.min(100, as.heat + HEAT_PER_HIT);
        if (now < as.frost) { as.frost = 0; effect(v, PotionEffectType.SLOWNESS, 3, 1); }
        if (as.leechHits > 0) {
            as.leechHits--;
            a.heal(2);
        }
        if (now < vs.mirror) a.damage(e.getFinalDamage() * 0.3);
    }

    @EventHandler
    public void onKnockback(io.papermc.paper.event.entity.EntityKnockbackEvent e) {
        if (e.getEntity() instanceof Player p && System.currentTimeMillis() < state(p).anchor)
            e.setCancelled(true);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) { states.remove(e.getPlayer().getUniqueId()); }

    // Unlimited villager trades
    @EventHandler
    public void onTrade(PlayerInteractEntityEvent e) {
        if (!(e.getRightClicked() instanceof AbstractVillager v)) return;
        List<MerchantRecipe> list = new ArrayList<>(v.getRecipes());
        for (MerchantRecipe r : list) {
            r.setUses(0);
            r.setMaxUses(999_999);
        }
        v.setRecipes(list);
    }
}
