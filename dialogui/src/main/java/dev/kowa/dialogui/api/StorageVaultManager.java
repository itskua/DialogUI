package dev.kowa.dialogui.api;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import dev.kowa.dialogui.menu.widget.WidgetSupport;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Persistent interactive item vault storage ({@code plugins/DialogUI/storage/*.json}) supporting
 * per-player vaults ({@code storage:<vault_id>}) and shared server-wide vaults
 * ({@code storage:global:<vault_id>}).
 * <p>
 * Serializes real Paper {@link ItemStack}s via {@code serializeAsBytes()} (Base64) so modern 1.21+
 * data components, CustomModelData, enchants, and lore survive server restarts losslessly, with a
 * clean headless JSON fallback for unit tests.
 */
public final class StorageVaultManager {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public static final int DEFAULT_VAULT_SIZE = 27;
    public static final int MAX_VAULT_SIZE = 108;

    public record VaultKey(boolean global, String vaultId, String fileKey) {}

    private static final class SerializedSlot {
        String bytesBase64;
        String customId;
        String material;
        int amount;
        String name;
        List<String> lore;
    }

    private final Path storageDir;
    private final Logger logger;
    private final Map<String, Map<Integer, ItemStack>> vaultCache = new ConcurrentHashMap<>();

    public StorageVaultManager(Path dataDir, Logger logger) {
        this.storageDir = dataDir.resolve("storage");
        this.logger = logger != null ? logger : Logger.getLogger("DialogUI");
    }

    /** Parses a vault spec ({@code "bank"} or {@code "global:guild_bank"}) for {@code player}. */
    public static VaultKey parseVaultKey(Player player, String vaultSpec) {
        String raw = vaultSpec == null ? "" : vaultSpec.trim();
        if (raw.regionMatches(true, 0, "storage:", 0, 8)) raw = raw.substring(8).trim();
        boolean global = false;
        if (raw.regionMatches(true, 0, "global:", 0, 7)) {
            global = true;
            raw = raw.substring(7).trim();
        }
        String cleanId = sanitizeId(raw.isEmpty() ? "default" : raw);
        String fileKey;
        if (global) {
            fileKey = "global_" + cleanId;
        } else {
            String owner = "shared";
            if (player != null) {
                try {
                    UUID uid = player.getUniqueId();
                    if (uid != null) owner = uid.toString().replace("-", "");
                } catch (Throwable ignored) {}
            }
            fileKey = "player_" + owner + "_" + cleanId;
        }
        return new VaultKey(global, cleanId, fileKey);
    }

    private static String sanitizeId(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        String lower = raw.toLowerCase(Locale.ROOT);
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-') sb.append(c);
            else sb.append('_');
        }
        String res = sb.toString();
        return res.isEmpty() ? "default" : res;
    }

    /** Returns an array of {@code size} slots for the given vault (empty slots are {@code null}). */
    public ItemStack[] getSlots(Player player, String vaultSpec, int size) {
        int clamped = Math.clamp(size <= 0 ? DEFAULT_VAULT_SIZE : size, 1, MAX_VAULT_SIZE);
        VaultKey key = parseVaultKey(player, vaultSpec);
        Map<Integer, ItemStack> slots = loadVault(key);
        ItemStack[] out = new ItemStack[clamped];
        synchronized (slots) {
            for (int i = 0; i < clamped; i++) {
                ItemStack s = slots.get(i);
                out[i] = isEmpty(s) ? null : safeClone(s);
            }
        }
        return out;
    }

    /** Returns the item in {@code slot} of the given vault, or {@code null}. */
    public ItemStack getSlot(Player player, String vaultSpec, int slot) {
        if (slot < 0 || slot >= MAX_VAULT_SIZE) return null;
        VaultKey key = parseVaultKey(player, vaultSpec);
        Map<Integer, ItemStack> slots = loadVault(key);
        synchronized (slots) {
            ItemStack s = slots.get(slot);
            return isEmpty(s) ? null : safeClone(s);
        }
    }

    /** Sets {@code slot} in the given vault and saves atomically to disk. */
    public void setSlot(Player player, String vaultSpec, int slot, ItemStack item) {
        if (slot < 0 || slot >= MAX_VAULT_SIZE) return;
        VaultKey key = parseVaultKey(player, vaultSpec);
        Map<Integer, ItemStack> slots = loadVault(key);
        synchronized (slots) {
            if (isEmpty(item)) slots.remove(slot);
            else slots.put(slot, safeClone(item));
            saveVault(key, slots);
        }
    }

    /** Clears every item from the given vault and persists the empty state. */
    public void clearVault(Player player, String vaultSpec) {
        VaultKey key = parseVaultKey(player, vaultSpec);
        Map<Integer, ItemStack> slots = loadVault(key);
        synchronized (slots) {
            slots.clear();
            saveVault(key, slots);
        }
    }

    /**
     * Executes an interactive slot transfer ({@code take}, {@code put}, {@code swap}) against a
     * {@code storage:<vault>}, {@code ender_chest}, or {@code player_inventory} target.
     *
     * @return {@code true} if an item actually moved/changed
     */
    public boolean interact(Player player, String targetSpec, int slotIndex, String mode,
                            boolean quickMove, String acceptSpec, String denySpec) {
        if (player == null || slotIndex < 0) return false;
        String normMode = mode == null ? "display" : mode.trim().toLowerCase(Locale.ROOT);
        if ("display".equals(normMode) || normMode.isEmpty()) return false;
        String target = targetSpec == null ? "" : targetSpec.trim();

        PlayerInventory playerInv;
        try { playerInv = player.getInventory(); }
        catch (Throwable ignored) { return false; }
        if (playerInv == null) return false;

        if ("player_inventory".equalsIgnoreCase(target)) {
            return interactPlayerInventory(playerInv, slotIndex, normMode, acceptSpec, denySpec);
        }

        boolean isEnder = "ender_chest".equalsIgnoreCase(target);
        ItemStack slotItem = isEnder ? readEnderSlot(player, slotIndex) : getSlot(player, target, slotIndex);

        if ("take".equals(normMode)) {
            if (isEmpty(slotItem)) return false;
            if (!CustomItemBridge.matchesFilter(slotItem, acceptSpec, denySpec)) return false;
            if (isEnder) writeEnderSlot(player, slotIndex, null);
            else setSlot(player, target, slotIndex, null);
            giveToPlayer(player, playerInv, slotItem);
            return true;
        }

        if ("put".equals(normMode)) {
            if (!isEmpty(slotItem)) return false;
            ItemStack hand = safeMainHand(playerInv);
            int donorSlot = -1;
            ItemStack donor = null;
            if (!isEmpty(hand) && CustomItemBridge.matchesFilter(hand, acceptSpec, denySpec)) {
                donor = safeClone(hand);
                donorSlot = -2; // mainhand sentinel
            } else if (quickMove) {
                ItemStack[] contents = playerInv.getContents();
                if (contents != null) {
                    for (int i = 0; i < Math.min(36, contents.length); i++) {
                        if (!isEmpty(contents[i]) && CustomItemBridge.matchesFilter(contents[i], acceptSpec, denySpec)) {
                            donor = safeClone(contents[i]);
                            donorSlot = i;
                            break;
                        }
                    }
                }
            }
            if (donor == null) return false;
            if (donorSlot == -2) playerInv.setItemInMainHand(null);
            else playerInv.setItem(donorSlot, null);
            if (isEnder) writeEnderSlot(player, slotIndex, donor);
            else setSlot(player, target, slotIndex, donor);
            return true;
        }

        if ("swap".equals(normMode)) {
            ItemStack hand = safeMainHand(playerInv);
            boolean handEmpty = isEmpty(hand);
            boolean slotEmpty = isEmpty(slotItem);
            if (handEmpty && slotEmpty) return false;
            if (!handEmpty && !CustomItemBridge.matchesFilter(hand, acceptSpec, denySpec)) return false;
            if (slotEmpty) {
                // Deposit hand into empty slot
                playerInv.setItemInMainHand(null);
                if (isEnder) writeEnderSlot(player, slotIndex, safeClone(hand));
                else setSlot(player, target, slotIndex, safeClone(hand));
                return true;
            }
            if (handEmpty) {
                // Withdraw slot into empty hand (or quick-move into inventory)
                if (isEnder) writeEnderSlot(player, slotIndex, null);
                else setSlot(player, target, slotIndex, null);
                if (quickMove) giveToPlayer(player, playerInv, slotItem);
                else playerInv.setItemInMainHand(safeClone(slotItem));
                return true;
            }
            // Swap both
            ItemStack prevHand = safeClone(hand);
            playerInv.setItemInMainHand(safeClone(slotItem));
            if (isEnder) writeEnderSlot(player, slotIndex, prevHand);
            else setSlot(player, target, slotIndex, prevHand);
            return true;
        }
        return false;
    }

    private boolean interactPlayerInventory(PlayerInventory inv, int slotIndex, String mode,
                                            String acceptSpec, String denySpec) {
        if (slotIndex < 0 || slotIndex > 35) return false;
        ItemStack slotItem = inv.getItem(slotIndex);
        ItemStack hand = safeMainHand(inv);
        if ("swap".equals(mode)) {
            if (isEmpty(slotItem) && isEmpty(hand)) return false;
            if (!isEmpty(slotItem) && !CustomItemBridge.matchesFilter(slotItem, acceptSpec, denySpec)) return false;
            if (!isEmpty(hand) && !CustomItemBridge.matchesFilter(hand, acceptSpec, denySpec)) return false;
            inv.setItem(slotIndex, isEmpty(hand) ? null : safeClone(hand));
            inv.setItemInMainHand(isEmpty(slotItem) ? null : safeClone(slotItem));
            return true;
        }
        if ("take".equals(mode) && !isEmpty(slotItem)) {
            if (!CustomItemBridge.matchesFilter(slotItem, acceptSpec, denySpec)) return false;
            inv.setItem(slotIndex, isEmpty(hand) ? null : safeClone(hand));
            inv.setItemInMainHand(safeClone(slotItem));
            return true;
        }
        return false;
    }

    private static ItemStack safeMainHand(PlayerInventory inv) {
        try { return inv.getItemInMainHand(); }
        catch (Throwable ignored) { return null; }
    }

    private static ItemStack readEnderSlot(Player player, int slot) {
        try {
            Inventory ec = player.getEnderChest();
            if (ec == null || slot < 0 || slot >= ec.getSize()) return null;
            return ec.getItem(slot);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void writeEnderSlot(Player player, int slot, ItemStack item) {
        try {
            Inventory ec = player.getEnderChest();
            if (ec == null || slot < 0 || slot >= ec.getSize()) return;
            ec.setItem(slot, item);
        } catch (Throwable ignored) {}
    }

    private static void giveToPlayer(Player player, PlayerInventory inv, ItemStack item) {
        try {
            Map<Integer, ItemStack> overflow = inv.addItem(safeClone(item));
            if (overflow != null && !overflow.isEmpty() && player.getWorld() != null) {
                for (ItemStack drop : overflow.values()) {
                    if (!isEmpty(drop)) player.getWorld().dropItemNaturally(player.getLocation(), drop);
                }
            }
        } catch (Throwable ignored) {}
    }

    private Map<Integer, ItemStack> loadVault(VaultKey key) {
        return vaultCache.computeIfAbsent(key.fileKey(), fk -> {
            Map<Integer, ItemStack> map = new LinkedHashMap<>();
            Path file = storageDir.resolve(fk + ".json");
            if (!Files.isRegularFile(file)) return map;
            try {
                String json = Files.readString(file, StandardCharsets.UTF_8);
                if (json == null || json.isBlank()) return map;
                Map<String, SerializedSlot> raw = GSON.fromJson(json,
                    new TypeToken<Map<String, SerializedSlot>>() {}.getType());
                if (raw != null) {
                    for (Map.Entry<String, SerializedSlot> e : raw.entrySet()) {
                        try {
                            int idx = Integer.parseInt(e.getKey());
                            ItemStack restored = deserializeSlot(e.getValue());
                            if (idx >= 0 && idx < MAX_VAULT_SIZE && !isEmpty(restored)) {
                                map.put(idx, restored);
                            }
                        } catch (Exception ignored) {}
                    }
                }
            } catch (Exception ex) {
                logger.warning("[DialogUI] Failed loading storage vault '" + fk + "': " + ex.getMessage());
            }
            return map;
        });
    }

    private void saveVault(VaultKey key, Map<Integer, ItemStack> slots) {
        try {
            Files.createDirectories(storageDir);
            Map<String, SerializedSlot> out = new LinkedHashMap<>();
            for (Map.Entry<Integer, ItemStack> e : slots.entrySet()) {
                if (e.getKey() == null || isEmpty(e.getValue())) continue;
                out.put(String.valueOf(e.getKey()), serializeSlot(e.getValue()));
            }
            Path dest = storageDir.resolve(key.fileKey() + ".json");
            Path tmp = storageDir.resolve(key.fileKey() + ".json.tmp");
            Files.writeString(tmp, GSON.toJson(out), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicEx) {
                Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            logger.warning("[DialogUI] Failed saving storage vault '" + key.fileKey() + "': " + ex.getMessage());
        }
    }

    private static SerializedSlot serializeSlot(ItemStack stack) {
        SerializedSlot s = new SerializedSlot();
        s.material = stack.getType().getKey().getKey();
        s.amount = Math.max(1, stack.getAmount());
        s.customId = CustomItemBridge.identify(stack);
        try {
            if (Bukkit.getServer() != null) {
                Method m = ItemStack.class.getMethod("serializeAsBytes");
                Object rawBytes = m.invoke(stack);
                if (rawBytes instanceof byte[] bytes && bytes.length > 0) {
                    s.bytesBase64 = Base64.getEncoder().encodeToString(bytes);
                }
            }
        } catch (Throwable ignored) {}
        try {
            ItemMeta meta = stack.getItemMeta();
            if (meta != null) {
                if (meta.hasDisplayName() && meta.displayName() != null) {
                    s.name = PlainTextComponentSerializer.plainText().serialize(meta.displayName());
                }
                if (meta.hasLore() && meta.lore() != null) {
                    List<String> lines = new ArrayList<>();
                    for (Component c : meta.lore()) {
                        if (c != null) lines.add(PlainTextComponentSerializer.plainText().serialize(c));
                    }
                    if (!lines.isEmpty()) s.lore = lines;
                }
            }
        } catch (Throwable ignored) {}
        return s;
    }

    private static ItemStack deserializeSlot(SerializedSlot s) {
        if (s == null) return null;
        if (s.bytesBase64 != null && !s.bytesBase64.isBlank()) {
            try {
                if (Bukkit.getServer() != null) {
                    byte[] bytes = Base64.getDecoder().decode(s.bytesBase64);
                    Method m = ItemStack.class.getMethod("deserializeBytes", byte[].class);
                    Object restored = m.invoke(null, (Object) bytes);
                    if (restored instanceof ItemStack is && !isEmpty(is)) return is;
                }
            } catch (Throwable ignored) {}
        }
        int amt = Math.max(1, s.amount);
        if (s.customId != null && !s.customId.isBlank()) {
            ItemStack custom = CustomItemBridge.resolveCustomItem(s.customId, amt);
            if (!isEmpty(custom)) return custom;
        }
        if (s.material == null || s.material.isBlank()) return null;
        Material mat = Material.matchMaterial(s.material);
        if (mat == null || mat == Material.AIR) return null;
        return WidgetSupport.buildItemStack(mat, amt, s.name, s.lore);
    }

    private static boolean isEmpty(ItemStack s) {
        return s == null || s.getType() == Material.AIR || s.getAmount() <= 0;
    }

    private static ItemStack safeClone(ItemStack s) {
        try {
            ItemStack c = s.clone();
            return c != null ? c : s;
        } catch (Throwable ignored) {
            return s;
        }
    }
}
