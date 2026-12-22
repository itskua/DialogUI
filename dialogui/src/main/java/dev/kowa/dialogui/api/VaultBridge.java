package dev.kowa.dialogui.api;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.lang.reflect.Method;
import java.util.Locale;

/**
 * Optional, zero-compile-dependency reflection bridge to Vault Economy.
 * Mirrors {@link PlaceholderApiBridge} so the universal JAR never requires Vault at compile or runtime.
 */
public final class VaultBridge {

    /** Deterministic economy provider for unit tests without a running Vault server. */
    public interface EconomyProvider {
        double getBalance(Player player);
        boolean has(Player player, double amount);
        boolean withdraw(Player player, double amount);
        boolean deposit(Player player, double amount);
        default String format(double amount) {
            return formatDefault(amount);
        }
    }

    private static volatile EconomyProvider testProvider;
    private static volatile Object cachedEconomy;
    private static volatile Class<?> cachedEconomyClass;

    private VaultBridge() {}

    /** Installs (or clears, when {@code null}) a deterministic economy provider for tests. */
    public static void setTestProvider(EconomyProvider provider) {
        testProvider = provider;
    }

    /** Returns {@code true} when a test provider is installed or Vault Economy is registered on Bukkit. */
    public static boolean isAvailable() {
        if (testProvider != null) return true;
        return resolveEconomy() != null;
    }

    public static double balance(Player player) {
        if (player == null) return 0.0d;
        EconomyProvider test = testProvider;
        if (test != null) return test.getBalance(player);
        Object eco = resolveEconomy();
        if (eco == null) return 0.0d;
        try {
            Method m = findPlayerMethod(cachedEconomyClass, "getBalance");
            Object res = m.invoke(eco, player);
            return res instanceof Number n ? n.doubleValue() : 0.0d;
        } catch (Throwable ignored) {
            return 0.0d;
        }
    }

    public static boolean has(Player player, double amount) {
        if (player == null || !Double.isFinite(amount) || amount < 0.0d) return false;
        if (amount == 0.0d) return true;
        EconomyProvider test = testProvider;
        if (test != null) return test.has(player, amount);
        Object eco = resolveEconomy();
        if (eco == null) return false;
        try {
            Method m = findPlayerAmountMethod(cachedEconomyClass, "has");
            Object res = m.invoke(eco, player, amount);
            return Boolean.TRUE.equals(res);
        } catch (Throwable ignored) {
            return balance(player) >= amount;
        }
    }

    public static boolean withdraw(Player player, double amount) {
        if (player == null || !Double.isFinite(amount) || amount < 0.0d) return false;
        if (amount == 0.0d) return true;
        EconomyProvider test = testProvider;
        if (test != null) return test.withdraw(player, amount);
        Object eco = resolveEconomy();
        if (eco == null) return false;
        try {
            Method m = findPlayerAmountMethod(cachedEconomyClass, "withdrawPlayer");
            Object resp = m.invoke(eco, player, amount);
            return transactionSuccess(resp);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean deposit(Player player, double amount) {
        if (player == null || !Double.isFinite(amount) || amount < 0.0d) return false;
        if (amount == 0.0d) return true;
        EconomyProvider test = testProvider;
        if (test != null) return test.deposit(player, amount);
        Object eco = resolveEconomy();
        if (eco == null) return false;
        try {
            Method m = findPlayerAmountMethod(cachedEconomyClass, "depositPlayer");
            Object resp = m.invoke(eco, player, amount);
            return transactionSuccess(resp);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static String format(double amount) {
        EconomyProvider test = testProvider;
        if (test != null) return test.format(amount);
        Object eco = resolveEconomy();
        if (eco != null) {
            try {
                Method m = cachedEconomyClass.getMethod("format", double.class);
                Object res = m.invoke(eco, amount);
                if (res instanceof String s && !s.isBlank()) return s;
            } catch (Throwable ignored) {}
        }
        return formatDefault(amount);
    }

    public static String formatDefault(double amount) {
        if (!Double.isFinite(amount)) return "0";
        if (Math.abs(amount - Math.rint(amount)) < 1e-6 && Math.abs(amount) < 1e15) {
            return String.format(Locale.US, "%,d", Math.round(amount));
        }
        return String.format(Locale.US, "%,.2f", amount);
    }

    private static Object resolveEconomy() {
        Object cached = cachedEconomy;
        if (cached != null) return cached;
        try {
            if (Bukkit.getServer() == null || !Bukkit.getPluginManager().isPluginEnabled("Vault")) return null;
            Class<?> ecoClass = Class.forName("net.milkbowl.vault.economy.Economy");
            @SuppressWarnings({"unchecked", "rawtypes"})
            RegisteredServiceProvider<?> rsp = Bukkit.getServicesManager().getRegistration((Class) ecoClass);
            if (rsp == null || rsp.getProvider() == null) return null;
            cachedEconomyClass = ecoClass;
            cachedEconomy = rsp.getProvider();
            return cachedEconomy;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Method findPlayerMethod(Class<?> ecoClass, String name) throws NoSuchMethodException {
        try { return ecoClass.getMethod(name, OfflinePlayer.class); }
        catch (NoSuchMethodException ex) { return ecoClass.getMethod(name, Player.class); }
    }

    private static Method findPlayerAmountMethod(Class<?> ecoClass, String name) throws NoSuchMethodException {
        try { return ecoClass.getMethod(name, OfflinePlayer.class, double.class); }
        catch (NoSuchMethodException ex) { return ecoClass.getMethod(name, Player.class, double.class); }
    }

    private static boolean transactionSuccess(Object response) {
        if (response == null) return false;
        try {
            Method m = response.getClass().getMethod("transactionSuccess");
            return Boolean.TRUE.equals(m.invoke(response));
        } catch (Throwable ignored) {
            return false;
        }
    }
}
