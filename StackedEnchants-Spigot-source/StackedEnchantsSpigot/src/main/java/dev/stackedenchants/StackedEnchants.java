package dev.stackedenchants;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.inventory.AnvilInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public class StackedEnchants extends JavaPlugin implements Listener {

    // Looked up by key so this works across Spigot versions (enchant constants were renamed in 1.21).
    private final Set<Enchantment> protection = new HashSet<>();
    private final Set<Enchantment> damage = new HashSet<>();

    private static final int MAX_COST = 39; // stays under "Too Expensive!"

    @Override
    public void onEnable() {
        for (String k : new String[]{"protection", "fire_protection", "blast_protection", "projectile_protection"})
            addTo(protection, k);
        for (String k : new String[]{"sharpness", "smite", "bane_of_arthropods"})
            addTo(damage, k);
        getServer().getPluginManager().registerEvents(this, this);
    }

    private void addTo(Set<Enchantment> set, String key) {
        Enchantment e = Enchantment.getByKey(NamespacedKey.minecraft(key));
        if (e != null) set.add(e);
        else getLogger().warning("Enchantment not found: " + key);
    }

    /** True if a and b are enchants from the same allowed-to-stack group. */
    private boolean sameGroup(Enchantment a, Enchantment b) {
        return (protection.contains(a) && protection.contains(b))
                || (damage.contains(a) && damage.contains(b));
    }

    private static boolean isBook(ItemStack i) {
        return i.getType() == Material.ENCHANTED_BOOK || i.getType() == Material.BOOK;
    }

    private static Map<Enchantment, Integer> read(ItemStack i) {
        ItemMeta meta = i.getItemMeta();
        if (meta instanceof EnchantmentStorageMeta esm) return new HashMap<>(esm.getStoredEnchants());
        return new HashMap<>(i.getEnchantments());
    }

    /** Only step in when vanilla would block the combination. */
    private boolean hasStackableConflict(Map<Enchantment, Integer> a, Map<Enchantment, Integer> b) {
        for (Enchantment x : a.keySet())
            for (Enchantment y : b.keySet())
                if (!x.equals(y) && sameGroup(x, y)) return true;
        return false;
    }

    @SuppressWarnings("deprecation")
    @EventHandler
    public void onAnvil(PrepareAnvilEvent e) {
        AnvilInventory inv = e.getInventory();
        ItemStack first = inv.getItem(0);
        ItemStack second = inv.getItem(1);
        if (first == null || second == null) return;

        boolean firstBook = isBook(first);
        if (firstBook != isBook(second)) {
            // item + book is fine; book + item is not
            if (firstBook) return;
        } else if (!firstBook && second.getType() != first.getType()) {
            return; // two non-book items must be the same type
        }

        Map<Enchantment, Integer> have = read(first);
        Map<Enchantment, Integer> adding = read(second);
        if (adding.isEmpty() || !hasStackableConflict(have, adding)) return; // vanilla handles it

        ItemStack result = e.getResult() != null ? e.getResult().clone() : first.clone();
        if (result.getType() == Material.BOOK) result = new ItemStack(Material.ENCHANTED_BOOK);

        Map<Enchantment, Integer> merged = new HashMap<>(have);
        int cost = 1;

        for (Map.Entry<Enchantment, Integer> add : adding.entrySet()) {
            Enchantment ench = add.getKey();
            int lvl = add.getValue();

            // Must be valid for this item (books accept anything).
            if (!firstBook && !ench.canEnchantItem(result)) continue;

            // Skip if it conflicts with something that isn't in our stackable groups.
            boolean blocked = false;
            for (Enchantment existing : merged.keySet()) {
                if (!existing.equals(ench) && ench.conflictsWith(existing) && !sameGroup(ench, existing)) {
                    blocked = true;
                    break;
                }
            }
            if (blocked) continue;

            Integer cur = merged.get(ench);
            int newLvl;
            if (cur == null) newLvl = lvl;
            else if (cur == lvl) newLvl = Math.min(lvl + 1, ench.getMaxLevel());
            else newLvl = Math.max(cur, lvl);

            if (cur == null || newLvl != cur) {
                merged.put(ench, newLvl);
                cost += Math.max(1, newLvl);
            }
        }

        // Write the merged enchants onto the result.
        ItemMeta meta = result.getItemMeta();
        if (meta instanceof EnchantmentStorageMeta esm) {
            for (Enchantment en : new ArrayList<>(esm.getStoredEnchants().keySet())) esm.removeStoredEnchant(en);
            merged.forEach((en, l) -> esm.addStoredEnchant(en, l, true));
            result.setItemMeta(esm);
        } else {
            for (Enchantment en : new ArrayList<>(result.getEnchantments().keySet())) result.removeEnchantment(en);
            merged.forEach(result::addUnsafeEnchantment);
        }

        // Keep rename text if the player typed one.
        String rename = inv.getRenameText();
        if (rename != null && !rename.isBlank()) {
            ItemMeta m = result.getItemMeta();
            m.setDisplayName(rename);
            result.setItemMeta(m);
        }

        e.setResult(result);
        inv.setRepairCost(Math.min(cost, MAX_COST));
    }
}
