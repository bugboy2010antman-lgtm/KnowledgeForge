package forge;

import io.papermc.paper.event.player.AsyncChatEvent;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.*;
import org.bukkit.inventory.meta.trim.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class KnowledgeForge extends JavaPlugin implements Listener {
    static final class Draft {
        Material type = Material.DIAMOND_CHESTPLATE;
        int amount = 1;
        String name;
        TextColor color;
        String font = "default";
        TrimPattern pattern;
        TrimMaterial trim;
        final Map<Enchantment, Integer> enchants = new HashMap<>();
    }

    static final class Menu implements InventoryHolder {
        final boolean enchanting;
        Inventory inv;
        Menu(boolean enchanting) { this.enchanting = enchanting; }
        public Inventory getInventory() { return inv; }
    }

    private static final List<String> FONTS = List.of("default", "uniform", "alt", "illageralt");
    private final Map<UUID, Draft> drafts = new HashMap<>();
    private final Map<UUID, String> waiting = new ConcurrentHashMap<>();
    private NamespacedKey tag;

    @Override public void onEnable() {
        tag = new NamespacedKey(this, "book");
        getServer().getPluginManager().registerEvents(this, this);
    }

    @Override public boolean onCommand(CommandSender s, Command c, String label, String[] args) {
        if (!(s instanceof Player p)) return true;
        ItemStack book = new ItemStack(Material.KNOWLEDGE_BOOK);
        ItemMeta m = book.getItemMeta();
        m.displayName(text("Knowledge Forge", NamedTextColor.GOLD));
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
        if (e.getPlayer().hasPermission("knowledgeforge.use")) openMain(e.getPlayer());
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

    private static ItemStack icon(Material type, String label) {
        ItemStack i = new ItemStack(type);
        ItemMeta m = i.getItemMeta();
        m.displayName(text(label, NamedTextColor.YELLOW));
        i.setItemMeta(m);
        return i;
    }

    private Inventory create(boolean enchanting, String title) {
        Menu menu = new Menu(enchanting);
        menu.inv = Bukkit.createInventory(menu, 54, Component.text(title));
        return menu.inv;
    }

    private void openMain(Player p) {
        Draft d = draft(p);
        Inventory inv = create(false, "Knowledge Forge");
        inv.setItem(10, icon(Material.CHEST, "Item: " + d.type.getKey().getKey()));
        inv.setItem(11, icon(Material.HOPPER, "Amount: " + d.amount));
        inv.setItem(12, icon(Material.NAME_TAG, "Name: " + (d.name == null ? "default" : d.name)));
        inv.setItem(13, icon(Material.CYAN_DYE, "Colour: " + (d.color == null ? "default" : d.color.asHexString())));
        inv.setItem(14, icon(Material.WRITABLE_BOOK, "Font: " + d.font));
        inv.setItem(15, icon(Material.ENCHANTED_BOOK, "Enchantments: " + d.enchants.size()));
        inv.setItem(21, icon(Material.SMITHING_TABLE, "Trim pattern: " + keyOf(RegistryKey.TRIM_PATTERN, d.pattern)));
        inv.setItem(23, icon(Material.AMETHYST_SHARD, "Trim colour: " + keyOf(RegistryKey.TRIM_MATERIAL, d.trim)));
        inv.setItem(31, build(d));
        inv.setItem(40, icon(Material.LIME_CONCRETE, "Create"));
        inv.setItem(44, icon(Material.BARRIER, "Reset"));
        p.openInventory(inv);
    }

    private void openEnchants(Player p) {
        Inventory inv = create(true, "Left: +1   Right: -1");
        int slot = 0;
        for (Enchantment en : all(RegistryKey.ENCHANTMENT)) {
            if (slot >= 53) break;
            int level = draft(p).enchants.getOrDefault(en, 0);
            inv.setItem(slot++, icon(level > 0 ? Material.ENCHANTED_BOOK : Material.BOOK,
                keyOf(RegistryKey.ENCHANTMENT, en) + ": " + level));
        }
        inv.setItem(53, icon(Material.ARROW, "Back"));
        p.openInventory(inv);
    }

    private ItemStack build(Draft d) {
        ItemStack item = new ItemStack(d.type);
        ItemMeta m = item.getItemMeta();
        if (d.name != null || d.color != null || !d.font.equals("default")) {
            Component n = d.name != null ? Component.text(d.name) : Component.translatable(d.type.translationKey());
            n = n.font(Key.key("minecraft", d.font)).decoration(TextDecoration.ITALIC, false);
            if (d.color != null) n = n.color(d.color);
            m.displayName(n);
        }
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

    private void give(Player p, Draft d) {
        ItemStack item = build(d);
        int copies = d.type.getMaxDurability() > 0 ? d.amount : 1;
        item.setAmount(copies > 1 ? 1 : d.amount);
        for (int n = 0; n < copies; n++)
            p.getInventory().addItem(item.clone()).values()
                .forEach(left -> p.getWorld().dropItem(p.getLocation(), left));
    }

    private static <T> T next(List<T> list, T current) {
        int i = current == null ? 0 : list.indexOf(current) + 1;
        return i < list.size() ? list.get(i) : null;
    }

    @EventHandler public void drag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    @EventHandler public void click(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Menu menu)) return;
        e.setCancelled(true);
        Player p = (Player) e.getWhoClicked();
        int slot = e.getRawSlot();
        if (slot < 0 || slot >= 54 || !p.hasPermission("knowledgeforge.use")) return;
        // Reopen on the next tick, never inside the click event.
        Bukkit.getScheduler().runTask(this, () -> handle(p, menu, slot, e.isRightClick()));
    }

    private void handle(Player p, Menu menu, int slot, boolean right) {
        Draft d = draft(p);
        if (menu.enchanting) {
            if (slot == 53) { openMain(p); return; }
            List<Enchantment> list = all(RegistryKey.ENCHANTMENT);
            if (slot >= list.size()) return;
            Enchantment en = list.get(slot);
            int level = Math.floorMod(d.enchants.getOrDefault(en, 0) + (right ? -1 : 1), 8);
            if (level == 0) d.enchants.remove(en); else d.enchants.put(en, level);
            openEnchants(p);
            return;
        }
        switch (slot) {
            case 10 -> ask(p, "item", "Type an item id, e.g. netherite_sword");
            case 11 -> ask(p, "amount", "Type an amount from 1 to 64");
            case 12 -> ask(p, "name", "Type a name, or none");
            case 13 -> ask(p, "color", "Type a colour (red, gold, #ff66cc), or none");
            case 14 -> { d.font = FONTS.get((FONTS.indexOf(d.font) + 1) % FONTS.size()); openMain(p); }
            case 15 -> openEnchants(p);
            case 21 -> { d.pattern = next(all(RegistryKey.TRIM_PATTERN), d.pattern); openMain(p); }
            case 23 -> { d.trim = next(all(RegistryKey.TRIM_MATERIAL), d.trim); openMain(p); }
            case 40 -> give(p, d);
            case 44 -> { drafts.remove(p.getUniqueId()); openMain(p); }
            default -> { }
        }
    }

    private void ask(Player p, String field, String prompt) {
        p.closeInventory();
        waiting.put(p.getUniqueId(), field);
        p.sendMessage(text(prompt, NamedTextColor.AQUA));
    }

    @EventHandler public void chat(AsyncChatEvent e) {
        String field = waiting.remove(e.getPlayer().getUniqueId());
        if (field == null) return;
        e.setCancelled(true);
        String in = PlainTextComponentSerializer.plainText().serialize(e.message()).trim();
        Bukkit.getScheduler().runTask(this, () -> answer(e.getPlayer(), field, in));
    }

    private void answer(Player p, String field, String in) {
        Draft d = draft(p);
        boolean none = in.equalsIgnoreCase("none");
        boolean ok = true;
        switch (field) {
            case "item" -> {
                Material m = Material.matchMaterial(in);
                ok = m != null && m.isItem() && !m.isAir();
                if (ok) d.type = m;
            }
            case "amount" -> {
                ok = in.matches("\\d{1,2}") && Integer.parseInt(in) >= 1 && Integer.parseInt(in) <= 64;
                if (ok) d.amount = Integer.parseInt(in);
            }
            case "name" -> d.name = none ? null : in;
            default -> {
                TextColor c = in.startsWith("#") ? TextColor.fromHexString(in)
                    : NamedTextColor.NAMES.value(in.toLowerCase(Locale.ROOT));
                ok = none || c != null;
                if (ok) d.color = c;
            }
        }
        if (!ok) p.sendMessage(text("That value isn't valid.", NamedTextColor.RED));
        openMain(p);
    }
}
