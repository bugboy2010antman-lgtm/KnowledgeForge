package forge;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import io.papermc.paper.dialog.DialogResponseView;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Display;
import org.bukkit.util.Vector;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.*;
import org.bukkit.inventory.meta.trim.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.function.Consumer;

public class KnowledgeForge extends JavaPlugin implements Listener {
    static final class Draft {
        Material type = Material.ENDER_PEARL;
        int amount = 1;
        String name = "";
        String own = "";
        List<TextColor> colors = List.of();
        boolean gradient;
        String font = "default";
        final Set<TextDecoration> styles = new HashSet<>();
        TrimPattern pattern;
        TrimMaterial trim;
        final Map<Enchantment, Integer> enchants = new HashMap<>();
    }

    private static final class Pending {
        ItemStack item;
        int copies, seconds = 60;
        Location spot;
        boolean floor;
        ItemDisplay display;
        TextDisplay label;
    }

    private final List<Pending> pending = new ArrayList<>();
    private static final List<String> FONTS = List.of("default", "uniform", "alt", "illageralt");
    private final Map<UUID, Draft> drafts = new HashMap<>();
    private NamespacedKey tag;

    @Override public void onEnable() {
        tag = new NamespacedKey(this, "book");
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getCommandMap().register("knowledgeforge", new ArmourTrimCommand(this));
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 20L, 20L);
        Bukkit.getScheduler().runTaskTimer(this, this::cloak, 20L, 20L);
        Bukkit.getScheduler().runTask(this, () -> { distorted(); });
    }

    // Deliver anything still counting down, so a restart does not lose it.
    @Override public void onDisable() {
        pending.forEach(this::release);
        pending.clear();
    }

    @Override public boolean onCommand(CommandSender s, Command c, String label, String[] args) {
        if (!(s instanceof Player p)) return true;
        ItemStack book = new ItemStack(Material.KNOWLEDGE_BOOK);
        ItemMeta m = book.getItemMeta();
        m.displayName(text("The Exploit", NamedTextColor.GREEN).font(Key.key("minecraft", "alt")).decorate(TextDecoration.OBFUSCATED));
        m.getPersistentDataContainer().set(tag, PersistentDataType.BOOLEAN, true);
        book.setItemMeta(m);
        p.getInventory().addItem(book);
        return true;
    }

    @EventHandler public void use(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack i = e.getItem();
        if (i == null || !i.hasItemMeta() || !i.getItemMeta().getPersistentDataContainer().has(tag)) return;
        e.setCancelled(true);
        if (e.getPlayer().hasPermission("knowledgeforge.use")) openItem(e.getPlayer(), "");
    }

    // Hide the killer if they carry the book anywhere in their inventory or ender chest.
    @EventHandler(priority = EventPriority.HIGHEST)
    public void death(org.bukkit.event.entity.PlayerDeathEvent e) {
        Player killer = e.getEntity().getKiller();
        if (killer == null || killer.equals(e.getEntity())) return;
        if (on(killer, "no_hide") && (hasBook(killer.getInventory()) || hasBook(killer.getEnderChest())))
            e.deathMessage(Component.text(e.getEntity().getName() + " died"));
    }

    // Short effect, refreshed every second, so it wears off soon after the book is gone.
    private void cloak() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (on(p, "no_invis") && (hasBook(p.getInventory()) || hasBook(p.getEnderChest())))
                p.addPotionEffect(new org.bukkit.potion.PotionEffect(
                    org.bukkit.potion.PotionEffectType.INVISIBILITY, 60, 0, false, false, true));
        }
    }

    private boolean hasBook(Inventory inv) {
        return Arrays.stream(inv.getContents()).anyMatch(i -> i != null && i.hasItemMeta()
            && i.getItemMeta().getPersistentDataContainer().has(tag));
    }

    // The game caps protection at 80%. Levels above the normal maximum add extra reduction past that cap.
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void protect(org.bukkit.event.entity.EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        String cause = e.getCause().name();
        if (List.of("VOID", "KILL", "SUICIDE", "STARVATION", "SONIC_BOOM", "CUSTOM").contains(cause)) return;
        int points = 0;
        boolean boosted = false;
        for (ItemStack armor : p.getInventory().getArmorContents()) {
            if (armor == null) continue;
            points += armor.getEnchantmentLevel(Enchantment.PROTECTION);
            Enchantment extra = switch (cause) {
                case "FIRE", "FIRE_TICK", "LAVA", "HOT_FLOOR", "CAMPFIRE" -> Enchantment.FIRE_PROTECTION;
                case "BLOCK_EXPLOSION", "ENTITY_EXPLOSION" -> Enchantment.BLAST_PROTECTION;
                case "PROJECTILE" -> Enchantment.PROJECTILE_PROTECTION;
                case "FALL" -> Enchantment.FEATHER_FALLING;
                default -> null;
            };
            if (extra != null) points += armor.getEnchantmentLevel(extra) * (cause.equals("FALL") ? 3 : 2);
            for (Enchantment en : List.of(Enchantment.PROTECTION, Enchantment.FIRE_PROTECTION,
                    Enchantment.BLAST_PROTECTION, Enchantment.PROJECTILE_PROTECTION, Enchantment.FEATHER_FALLING))
                if (armor.getEnchantmentLevel(en) > 4) boosted = true;
        }
        if (boosted && points > 20) e.setDamage(e.getDamage() * Math.pow(0.96, points - 20));
    }

    // Very high Lure can stop fish biting at all, so set a short wait instead.
    @EventHandler(ignoreCancelled = true)
    public void fish(org.bukkit.event.player.PlayerFishEvent e) {
        if (e.getState() != org.bukkit.event.player.PlayerFishEvent.State.FISHING) return;
        var inv = e.getPlayer().getInventory();
        int lure = Math.max(inv.getItemInMainHand().getEnchantmentLevel(Enchantment.LURE),
            inv.getItemInOffHand().getEnchantmentLevel(Enchantment.LURE));
        if (lure > 5) {
            e.getHook().setApplyLure(false);
            e.getHook().setWaitTime(20, 60);
        }
    }

    private final Map<UUID, Location> returns = new HashMap<>();

    private World distorted() {
        World world = Bukkit.getWorld("distorted");
        if (world != null) return world;
        return new WorldCreator("distorted").environment(World.Environment.THE_END)
            .generator(new DistortedGenerator()).createWorld();
    }

    private void travel(Player p) {
        if (p.getWorld().getName().equals("distorted")) {
            Location back = returns.remove(p.getUniqueId());
            p.teleportAsync(back != null ? back : Bukkit.getWorlds().get(0).getSpawnLocation());
            return;
        }
        World world = distorted();
        returns.put(p.getUniqueId(), p.getLocation());
        world.getChunkAtAsync(0, 0).thenAccept(chunk -> {
            // A small safe platform above the highest ground at the arrival point.
            int y = Math.max(world.getHighestBlockYAt(0, 0), 80) + 1;
            for (int x = -2; x <= 2; x++)
                for (int z = -2; z <= 2; z++) world.getBlockAt(x, y, z).setType(Material.OBSIDIAN);
            p.teleportAsync(new Location(world, 0.5, y + 1, 0.5));
        });
    }

    // No dragon in this world.
    @EventHandler public void noDragon(org.bukkit.event.entity.CreatureSpawnEvent e) {
        if (e.getEntityType() == org.bukkit.entity.EntityType.ENDER_DRAGON
                && e.getLocation().getWorld().getName().equals("distorted")) e.setCancelled(true);
    }

    private Draft draft(Player p) { return drafts.computeIfAbsent(p.getUniqueId(), k -> new Draft()); }

    private static <T extends Keyed> List<T> all(RegistryKey<T> key) {
        return RegistryAccess.registryAccess().getRegistry(key).stream()
            .sorted(Comparator.comparing((T t) -> keyOf(key, t))).toList();
    }

    private static <T extends Keyed> String keyOf(RegistryKey<T> key, T value) {
        return value == null ? "none" : value.getKey().getKey();
    }

    private static Component text(String s, TextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    private static String pretty(String id) {
        StringBuilder out = new StringBuilder();
        for (String w : id.split("_"))
            out.append(out.isEmpty() ? "" : " ").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        return out.toString();
    }

    private ActionButton button(Component label, int width, Consumer<DialogResponseView> run) {
        return ActionButton.builder(label).width(width).action(DialogAction.customClick((response, who) -> {
            if (who instanceof Player p && p.hasPermission("knowledgeforge.use"))
                Bukkit.getScheduler().runTask(this, () -> run.accept(response));
        }, ClickCallback.Options.builder().uses(1).build())).build();
    }

    private ActionButton button(String label, Consumer<DialogResponseView> run) {
        return button(text(label, NamedTextColor.WHITE), 150, run);
    }

    private void show(Player p, String title, List<DialogBody> body, List<DialogInput> inputs,
                      List<ActionButton> buttons, ActionButton exit, int columns) {
        DialogBase base = DialogBase.builder(text(title, NamedTextColor.GREEN)).body(body).inputs(inputs).build();
        ActionButton close = exit != null ? exit : ActionButton.builder(Component.text("Close")).build();
        p.showDialog(Dialog.create(f -> f.empty().base(base)
            .type(DialogType.multiAction(buttons, close, columns))));
    }

    private static DialogBody message(String s) { return DialogBody.plainMessage(Component.text(s)); }

    private DialogBody preview(Draft d) {
        return DialogBody.item(build(d)).build();
    }

    private void openItem(Player p, String error) {
        Draft d = draft(p);
        show(p, "The Exploit", List.of(message(error.isEmpty() ? "Type the name of any item." : error)),
            List.of(DialogInput.text("item", Component.text("Item")).maxLength(64).build()),
            List.of(button("Confirm", r -> {
                String in = Objects.requireNonNullElse(r.getText("item"), "").trim().replace(' ', '_');
                Material m = Material.matchMaterial(in);
                if (m == null || !m.isItem() || m.isAir()) { openItem(p, "No item called that. Try again."); return; }
                d.type = m;
                openEnchants(p);
            }),
            toggle(p, "Invisibility", "no_invis"),
            toggle(p, "Hide kill name", "no_hide"),
            button(p.getWorld().getName().equals("distorted") ? "Leave Distorted End" : "Enter Distorted End",
                r -> travel(p))), null, 1);
    }

    // Both features are on unless the player has switched them off. The choice is saved on the player.
    private boolean on(Player p, String setting) {
        return !p.getPersistentDataContainer().has(new NamespacedKey(this, setting));
    }

    private ActionButton toggle(Player p, String label, String setting) {
        boolean on = on(p, setting);
        return button(text(label + ": " + (on ? "ON" : "OFF"), on ? NamedTextColor.GREEN : NamedTextColor.RED), 150, r -> {
            NamespacedKey key = new NamespacedKey(this, setting);
            if (on) p.getPersistentDataContainer().set(key, PersistentDataType.BOOLEAN, true);
            else p.getPersistentDataContainer().remove(key);
            var effect = p.getPotionEffect(org.bukkit.potion.PotionEffectType.INVISIBILITY);
            if (on && setting.equals("no_invis") && effect != null && !effect.hasParticles() && effect.getDuration() <= 60)
                p.removePotionEffect(org.bukkit.potion.PotionEffectType.INVISIBILITY);
            openItem(p, "");
        });
    }

    private void openEnchants(Player p) {
        Draft d = draft(p);
        List<ActionButton> buttons = new ArrayList<>();
        for (Enchantment en : all(RegistryKey.ENCHANTMENT)) {
            int level = d.enchants.getOrDefault(en, 0);
            String label = pretty(en.getKey().getKey()) + (level > 0 ? " " + level : "");
            TextColor color = level > 0 ? NamedTextColor.GREEN
                : en.getKey().getKey().endsWith("curse") ? NamedTextColor.RED : NamedTextColor.WHITE;
            buttons.add(button(text(label, color), 150, r -> openLevel(p, en)));
        }
        buttons.add(button("Confirm", r -> openStyle(p)));
        show(p, "The Exploit", List.of(preview(d), message("Pick an enchantment. You can pick as many as you want.")),
            List.of(), buttons, button("Back", r -> openItem(p, "")), 3);
    }

    private void openLevel(Player p, Enchantment en) {
        Draft d = draft(p);
        List<ActionButton> buttons = new ArrayList<>();
        for (int i = 1; i <= 7; i++) {
            int level = i;
            buttons.add(button("Level " + level, r -> { d.enchants.put(en, level); openEnchants(p); }));
        }
        buttons.add(button("Remove", r -> { d.enchants.remove(en); openEnchants(p); }));
        show(p, "The Exploit", List.of(message(pretty(en.getKey().getKey()))), List.of(), buttons,
            button("Back", r -> openEnchants(p)), 4);
    }

    private void read(Draft d, DialogResponseView r) {
        d.name = Objects.requireNonNullElse(r.getText("name"), "");
        d.own = Objects.requireNonNullElse(r.getText("own"), "");
    }

    private ActionButton style(Player p, Component label, Consumer<Draft> change) {
        return button(label, 100, r -> {
            Draft d = draft(p);
            read(d, r);
            change.accept(d);
            openStyle(p);
        });
    }

    private void openStyle(Player p) {
        Draft d = draft(p);
        List<ActionButton> buttons = new ArrayList<>();
        Map<String, TextDecoration> styles = new LinkedHashMap<>();
        styles.put("Bold", TextDecoration.BOLD);
        styles.put("Italic", TextDecoration.ITALIC);
        styles.put("Underline", TextDecoration.UNDERLINED);
        styles.put("Strike", TextDecoration.STRIKETHROUGH);
        styles.put("Magic", TextDecoration.OBFUSCATED);
        styles.forEach((label, deco) -> buttons.add(style(p,
            text(label, d.styles.contains(deco) ? NamedTextColor.GREEN : NamedTextColor.WHITE),
            x -> { if (!x.styles.remove(deco)) x.styles.add(deco); })));
        buttons.add(style(p, text("Gradient", d.gradient ? NamedTextColor.GREEN : NamedTextColor.WHITE),
            x -> x.gradient = !x.gradient));
        buttons.add(style(p, text("Use Own Colours", NamedTextColor.AQUA), x -> x.colors =
            Arrays.stream(x.own.trim().split("\\s+")).map(TextColor::fromHexString).filter(Objects::nonNull).toList()));
        buttons.add(style(p, text("Reset", NamedTextColor.RED), x -> {
            x.colors = List.of(); x.styles.clear(); x.gradient = false; x.font = "default"; x.name = "";
        }));
        for (String key : List.of("black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple",
                "gold", "gray", "dark_gray", "blue", "green", "aqua", "red", "light_purple", "yellow", "white")) {
            NamedTextColor c = NamedTextColor.NAMES.value(key);
            buttons.add(style(p, text(pretty(key), c), x -> { x.colors = List.of(c); x.gradient = false; }));
        }
        String[][] presets = {{"Fire", "#ff2200", "#ffcc00"}, {"Ocean", "#0044ff", "#00ddff"},
            {"Toxic", "#22aa22", "#aaff00"}, {"Void", "#330066", "#cc66ff"}, {"Royal", "#ffaa00", "#ffee88"},
            {"Blood", "#660000", "#ff2222"}, {"Ice", "#66ccff", "#ffffff"}, {"Knowledge", "#00aa55", "#aaffaa"}};
        for (String[] pre : presets) {
            List<TextColor> colors = List.of(TextColor.fromHexString(pre[1]), TextColor.fromHexString(pre[2]));
            buttons.add(style(p, text(pre[0], colors.get(0)), x -> { x.colors = colors; x.gradient = true; }));
        }
        buttons.add(style(p, Component.text("Font: " + d.font),
            x -> x.font = FONTS.get((FONTS.indexOf(x.font) + 1) % FONTS.size())));
        buttons.add(style(p, Component.text("Update Preview"), x -> { }));
        buttons.add(button(text("Confirm", NamedTextColor.GREEN), 100, r -> {
            read(d, r);
            if (d.type.getEquipmentSlot().isArmor()) openTrim(p); else openAmount(p, "");
        }));
        show(p, "Name & Style",
            List.of(preview(d), message("Type a name, then click a colour, a preset or the style buttons.")),
            List.of(DialogInput.text("name", Component.text("Name")).initial(d.name).maxLength(64).build(),
                DialogInput.text("own", Component.text("Own colours (optional): #ff5500 or #ff0000 #0000ff"))
                    .initial(d.own).maxLength(64).build()),
            buttons, button("Back", r -> { read(d, r); openEnchants(p); }), 4);
    }

    private void openTrim(Player p) {
        Draft d = draft(p);
        show(p, "The Exploit", List.of(preview(d), message("Pick an armour trim. Click to change.")), List.of(),
            List.of(button("Pattern: " + keyOf(RegistryKey.TRIM_PATTERN, d.pattern),
                    r -> { d.pattern = next(all(RegistryKey.TRIM_PATTERN), d.pattern); openTrim(p); }),
                button("Colour: " + keyOf(RegistryKey.TRIM_MATERIAL, d.trim),
                    r -> { d.trim = next(all(RegistryKey.TRIM_MATERIAL), d.trim); openTrim(p); }),
                button("Confirm", r -> openAmount(p, ""))),
            button("Back", r -> openStyle(p)), 2);
    }

    private void openAmount(Player p, String error) {
        Draft d = draft(p);
        show(p, "The Exploit",
            List.of(preview(d), message(error.isEmpty() ? "How many do you want? (1-64)" : error)),
            List.of(DialogInput.text("amount", Component.text("Amount")).initial("" + d.amount).maxLength(2).build()),
            List.of(button(text("Begin", NamedTextColor.GREEN), 150, r -> {
                    String in = Objects.requireNonNullElse(r.getText("amount"), "").trim();
                    int n = in.matches("\\d{1,2}") ? Integer.parseInt(in) : 0;
                    if (n < 1 || n > 64) { openAmount(p, "Type a number from 1 to 64."); return; }
                    d.amount = n;
                    begin(p, d);
                }),
                button("Back", r -> openStyle(p))), null, 2);
    }

    private ItemStack build(Draft d) {
        ItemStack item = new ItemStack(d.type);
        ItemMeta m = item.getItemMeta();
        if (!d.name.isBlank() || !d.colors.isEmpty() || !d.styles.isEmpty() || !d.font.equals("default"))
            m.displayName(styledName(d));
        d.enchants.forEach((en, level) -> {
            if (m instanceof EnchantmentStorageMeta book) book.addStoredEnchant(en, level, true);
            else m.addEnchant(en, level, true);
        });
        if (m instanceof ArmorMeta armor && d.pattern != null && d.trim != null)
            armor.setTrim(new ArmorTrim(d.trim, d.pattern));
        // Items with durability cannot legally stack, so give() hands those out one by one.
        if (d.type.getMaxDurability() == 0 && d.amount > d.type.getMaxStackSize()) m.setMaxStackSize(d.amount);
        item.setItemMeta(m);
        return item;
    }

    private Component styledName(Draft d) {
        String name = d.name.isBlank() ? pretty(d.type.getKey().getKey()) : d.name;
        Component out = Component.empty().decoration(TextDecoration.ITALIC, false)
            .font(Key.key("minecraft", d.font));
        for (TextDecoration deco : d.styles) out = out.decoration(deco, true);
        if (d.colors.isEmpty()) return out.append(Component.text(name));
        if (!d.gradient || d.colors.size() < 2)
            return out.append(Component.text(name, d.colors.get(0)));
        int length = name.length();
        for (int i = 0; i < length; i++) {
            float at = length == 1 ? 0 : (float) i / (length - 1) * (d.colors.size() - 1);
            int from = Math.min((int) at, d.colors.size() - 2);
            TextColor c = TextColor.lerp(at - from, d.colors.get(from), d.colors.get(from + 1));
            out = out.append(Component.text(String.valueOf(name.charAt(i)), c));
        }
        return out;
    }

    private void begin(Player p, Draft d) {
        Pending job = new Pending();
        ItemStack item = build(d);
        job.copies = d.type.getMaxDurability() > 0 ? d.amount : 1;
        item.setAmount(job.copies > 1 || d.type.getMaxDurability() > 0 ? 1 : d.amount);
        job.item = item;

        Vector ahead = p.getLocation().getDirection().setY(0);
        if (ahead.lengthSquared() > 0.01) ahead.normalize().multiply(1.5); else ahead = new Vector(1.5, 0, 0);
        Location from = p.getLocation().add(ahead).add(0, 1, 0);
        if (!from.getBlock().isPassable()) from = p.getLocation().add(0, 1, 0);
        var hit = p.getWorld().rayTraceBlocks(from, new Vector(0, -1, 0), 64, FluidCollisionMode.NEVER, true);
        job.floor = hit != null;
        job.spot = hit != null ? hit.getHitPosition().toLocation(p.getWorld()) : p.getLocation();

        job.spot.getChunk().addPluginChunkTicket(this);
        job.display = p.getWorld().spawn(job.spot.clone().add(0, 0.3, 0), ItemDisplay.class, e -> {
            e.setItemStack(item);
            e.setPersistent(false);
            e.setTransformation(new Transformation(new Vector3f(), new Quaternionf(),
                new Vector3f(0.5f, 0.5f, 0.5f), new Quaternionf()));
        });
        job.label = p.getWorld().spawn(job.spot.clone().add(0, 0.9, 0), TextDisplay.class, e -> {
            e.text(Component.text("60s", NamedTextColor.YELLOW));
            e.setBillboard(Display.Billboard.CENTER);
            e.setPersistent(false);
        });
        pending.add(job);
    }

    private void tick() {
        for (Iterator<Pending> it = pending.iterator(); it.hasNext(); ) {
            Pending job = it.next();
            if (--job.seconds > 0) {
                job.label.text(Component.text(job.seconds + "s", NamedTextColor.YELLOW));
                continue;
            }
            it.remove();
            release(job);
            Chunk chunk = job.spot.getChunk();
            if (pending.stream().noneMatch(o -> o.spot.getChunk().equals(chunk))) chunk.removePluginChunkTicket(this);
        }
    }

    private void release(Pending job) {
        job.display.remove();
        job.label.remove();
        for (int n = 0; n < job.copies; n++) {
            var dropped = job.spot.getWorld().dropItem(job.spot.clone().add(0, 0.1, 0), job.item.clone());
            dropped.setVelocity(new Vector());
            if (!job.floor) dropped.setGravity(false);
        }
    }

    private static <T> T next(List<T> list, T current) {
        int i = current == null ? 0 : list.indexOf(current) + 1;
        return i < list.size() ? list.get(i) : null;
    }
}
