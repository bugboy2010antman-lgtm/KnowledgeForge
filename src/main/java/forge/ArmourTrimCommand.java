package forge;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.trim.ArmorTrim;
import org.bukkit.inventory.meta.trim.TrimMaterial;
import org.bukkit.inventory.meta.trim.TrimPattern;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

import java.util.List;
import java.util.Map;

// /armourtrim spawns a grid of armour stands. /armourtrim clear removes the ones nearby.
public class ArmourTrimCommand extends Command {
    private final NamespacedKey tag;

    public ArmourTrimCommand(JavaPlugin plugin) {
        super("armourtrim");
        tag = new NamespacedKey(plugin, "trimstand");
    }

    @Override public boolean execute(CommandSender sender, String label, String[] args) {
        if (!(sender instanceof Player p) || !p.isOp()) {
            sender.sendMessage("Only operators can use this, in game.");
            return true;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("clear")) {
            p.getNearbyEntities(100, 50, 100).stream()
                .filter(e -> e.getPersistentDataContainer().has(tag)).forEach(e -> e.remove());
            p.sendMessage("Nearby trim stands removed.");
            return true;
        }
        List<TrimPattern> patterns = RegistryAccess.registryAccess().getRegistry(RegistryKey.TRIM_PATTERN).stream().toList();
        List<TrimMaterial> colours = RegistryAccess.registryAccess().getRegistry(RegistryKey.TRIM_MATERIAL).stream().toList();

        // Rows go away from the player, one per pattern. Each column is a colour.
        float yaw = Math.round(p.getLocation().getYaw() / 90f) * 90f;
        Location start = p.getLocation().getBlock().getLocation().add(0.5, 0, 0.5);
        double r = Math.toRadians(yaw);
        Vector forward = new Vector(-Math.sin(r), 0, Math.cos(r));
        Vector right = new Vector(-Math.cos(r), 0, -Math.sin(r));

        for (int row = 0; row < patterns.size(); row++) {
            for (int col = 0; col < colours.size(); col++) {
                Location spot = start.clone()
                    .add(forward.clone().multiply(3 + row * 2))
                    .add(right.clone().multiply((col - colours.size() / 2) * 2));
                spot.setYaw(yaw + 180);
                ArmorTrim trim = new ArmorTrim(colours.get(col), patterns.get(row));
                p.getWorld().spawn(spot, ArmorStand.class, stand -> {
                    stand.setGravity(false);
                    stand.setArms(true);
                    stand.getPersistentDataContainer().set(tag, PersistentDataType.BOOLEAN, true);
                    stand.getEquipment().setHelmet(piece(Material.NETHERITE_HELMET, trim,
                        Map.of(Enchantment.RESPIRATION, 3, Enchantment.AQUA_AFFINITY, 1)));
                    stand.getEquipment().setChestplate(piece(Material.NETHERITE_CHESTPLATE, trim,
                        Map.of(Enchantment.THORNS, 3)));
                    stand.getEquipment().setLeggings(piece(Material.NETHERITE_LEGGINGS, trim,
                        Map.of(Enchantment.SWIFT_SNEAK, 3)));
                    stand.getEquipment().setBoots(piece(Material.NETHERITE_BOOTS, trim,
                        Map.of(Enchantment.FEATHER_FALLING, 4, Enchantment.DEPTH_STRIDER, 3, Enchantment.SOUL_SPEED, 3)));
                });
            }
        }
        p.sendMessage("Spawned " + patterns.size() * colours.size() + " armour stands.");
        return true;
    }

    private static ItemStack piece(Material type, ArmorTrim trim, Map<Enchantment, Integer> extra) {
        ItemStack item = new ItemStack(type);
        ArmorMeta meta = (ArmorMeta) item.getItemMeta();
        meta.setTrim(trim);
        meta.addEnchant(Enchantment.PROTECTION, 4, true);
        meta.addEnchant(Enchantment.UNBREAKING, 3, true);
        meta.addEnchant(Enchantment.MENDING, 1, true);
        extra.forEach((enchant, level) -> meta.addEnchant(enchant, level, true));
        item.setItemMeta(meta);
        return item;
    }
}
