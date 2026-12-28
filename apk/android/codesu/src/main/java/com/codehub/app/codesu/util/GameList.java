package com.codehub.app.codesu.util;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lista de juegos reconocidos y protegidos por las tareas de CodeSu.
 *
 * <p>Combina el catálogo global editable por el usuario con la categoría oficial
 * de Android ({@code android:appCategory="game"} / {@code CATEGORY_GAME}), que es
 * además el requisito que exige Game Mode ({@code cmd game}). Los juegos nunca se
 * cierran en la preparación de otro juego.</p>
 */
public final class GameList {

    public static final String PREFS = "settings";
    public static final String PREF_GAMES = "codeEngineGames";
    public static final String PREF_SEEDED = "codeEngineGamesSeeded";
    private static final String PREF_CATALOG_VERSION = "codeEngineGamesCatalogVersion";
    private static final String PREF_REMOVED_DEFAULTS = "codeEngineGamesRemovedDefaults";
    private static final int CATALOG_VERSION = 2;

    /** Juegos semilla: paquetes globales verificados en Google Play y variantes regionales conocidas. */
    private static final String[] DEFAULT_GAMES = {
            // Supervivencia y battle royale
            "com.dts.freefireth",
            "com.dts.freefiremax",
            "com.dts.freefire",
            "com.tencent.ig",
            "com.pubg.imobile",
            "com.tencent.tmgp.pubgmhd",
            "com.pubg.krmobile",
            "com.vng.pubgmobile",
            "com.rekoo.pubgm",
            "com.pubg.newstate",
            "com.proximabeta.mf.uamo",
            "com.garena.game.df",
            // Shooter táctico / competitivo
            "com.activision.callofduty.shooter",
            "com.garena.game.codm",
            // MOBA
            "com.tencent.tmgp.sgame",
            "com.tencent.lolm",
            "com.tencent.KiHan",
            "com.riotgames.league.wildrift",
            "com.mobile.legends",
            "com.garena.game.kgtw",
            // RPG / acción / mundo abierto (globales y CN)
            "com.miHoYo.GenshinImpact",
            "com.miHoYo.Yuanshen",
            "com.HoYoverse.hkrpgoversea",
            "com.HoYoverse.Nap",
            "com.miHoYo.bh3global",
            "com.miHoYo.bh3.bilibili",
            "com.miHoYo.ys.bilibili",
            "com.miHoYo.enterprise.NGHSoD",
            "com.kurogame.wutheringwaves.global",
            "com.proximabeta.nikke",
            "com.YoStarEN.Arknights",
            "com.nexon.bluearchive",
            "com.gryphline.endfield.gp",
            "com.blizzard.diablo.immortal",
            // Deportes y carreras
            "jp.konami.pesam",
            "com.ea.gp.fifamobile",
            "com.tencent.tmgp.speedmobile",
            // Estrategia, sandbox y masivos globales
            "com.supercell.brawlstars",
            "com.supercell.clashofclans",
            "com.supercell.clashroyale",
            "com.riotgames.league.teamfighttactics",
            "com.roblox.client",
            "com.mojang.minecraftpe",
            "com.epicgames.fortnite",
            "com.nianticlabs.pokemongo",
            "com.innersloth.spacemafia",
            "com.kiloo.subwaysurf",
            "com.rockstargames.gtasa",
            // Otros ya reconocidos por CodeSu
            "com.netease.wotb",
            "fi.twomenandadog.zombiecatchers"
    };

    private static final Map<String, Boolean> SYSTEM_GAME_CACHE = new ConcurrentHashMap<>();

    private GameList() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Siembra una vez y fusiona ampliaciones del catálogo sin reponer lo que el usuario quitó. */
    public static Set<String> games(Context context) {
        if (context == null) return Collections.emptySet();
        SharedPreferences prefs = prefs(context);
        synchronized (GameList.class) {
            if (!prefs.getBoolean(PREF_SEEDED, false)) {
                Set<String> seed = new LinkedHashSet<>(Arrays.asList(DEFAULT_GAMES));
                prefs.edit().putStringSet(PREF_GAMES, seed).putBoolean(PREF_SEEDED, true)
                        .putInt(PREF_CATALOG_VERSION, CATALOG_VERSION).apply();
                return new LinkedHashSet<>(seed);
            }
            Set<String> stored = prefs.getStringSet(PREF_GAMES, null);
            Set<String> current = stored == null
                    ? new LinkedHashSet<>() : new LinkedHashSet<>(stored);
            int catalogVersion = prefs.getInt(PREF_CATALOG_VERSION, 1);
            if (catalogVersion < CATALOG_VERSION) {
                Set<String> removedDefaults = prefs.getStringSet(PREF_REMOVED_DEFAULTS,
                        Collections.<String>emptySet());
                for (String pkg : DEFAULT_GAMES) {
                    if (removedDefaults == null || !removedDefaults.contains(pkg)) current.add(pkg);
                }
                prefs.edit().putStringSet(PREF_GAMES, current)
                        .putInt(PREF_CATALOG_VERSION, CATALOG_VERSION).apply();
            }
            return current;
        }
    }

    /** Categoría oficial del sistema (la misma que valida `cmd game` desde Android 12). */
    public static boolean hasSystemGameCategory(Context context, String packageName) {
        if (context == null || packageName == null || packageName.isEmpty()) return false;
        Boolean cached = SYSTEM_GAME_CACHE.get(packageName);
        if (cached != null) return cached;
        boolean result = false;
        try {
            PackageManager pm = context.getPackageManager();
            ApplicationInfo info = pm.getApplicationInfo(packageName, 0);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                result = info.category == ApplicationInfo.CATEGORY_GAME;
            } else {
                result = hasLegacyGameFlag(info);
            }
        } catch (Exception ignored) {
            result = false;
        }
        SYSTEM_GAME_CACHE.put(packageName, result);
        return result;
    }

    public static boolean isGame(Context context, String packageName) {
        if (context == null || packageName == null || packageName.isEmpty()) return false;
        if (games(context).contains(packageName)) return true;
        return hasSystemGameCategory(context, packageName);
    }

    public static boolean add(Context context, String packageName) {
        if (context == null || !validPackage(packageName)) return false;
        String clean = packageName.trim();
        Set<String> current = new LinkedHashSet<>(games(context));
        boolean changed = current.add(clean);
        SharedPreferences prefs = prefs(context);
        Set<String> removed = new LinkedHashSet<>(prefs.getStringSet(PREF_REMOVED_DEFAULTS,
                Collections.<String>emptySet()));
        removed.remove(clean);
        prefs.edit().putStringSet(PREF_GAMES, current)
                .putStringSet(PREF_REMOVED_DEFAULTS, removed)
                .putBoolean(PREF_SEEDED, true)
                .putInt(PREF_CATALOG_VERSION, CATALOG_VERSION).apply();
        return changed;
    }

    public static boolean remove(Context context, String packageName) {
        if (context == null || packageName == null) return false;
        String clean = packageName.trim();
        Set<String> current = new LinkedHashSet<>(games(context));
        boolean changed = current.remove(clean);
        SharedPreferences prefs = prefs(context);
        Set<String> removed = new LinkedHashSet<>(prefs.getStringSet(PREF_REMOVED_DEFAULTS,
                Collections.<String>emptySet()));
        if (Arrays.asList(DEFAULT_GAMES).contains(clean)) removed.add(clean);
        prefs.edit().putStringSet(PREF_GAMES, current)
                .putStringSet(PREF_REMOVED_DEFAULTS, removed)
                .putBoolean(PREF_SEEDED, true)
                .putInt(PREF_CATALOG_VERSION, CATALOG_VERSION).apply();
        return changed;
    }

    public static void reset(Context context) {
        if (context == null) return;
        Set<String> seed = new LinkedHashSet<>(Arrays.asList(DEFAULT_GAMES));
        prefs(context).edit().putStringSet(PREF_GAMES, seed)
                .putStringSet(PREF_REMOVED_DEFAULTS, new LinkedHashSet<String>())
                .putBoolean(PREF_SEEDED, true)
                .putInt(PREF_CATALOG_VERSION, CATALOG_VERSION).apply();
    }

    public static List<String> sorted(Context context) {
        List<String> list = new ArrayList<>(games(context));
        Collections.sort(list);
        return list;
    }

    /**
     * Juegos instalados y lanzables: unión de la lista guardada y los que Android
     * marca como juegos en el manifiesto. Pensado para el selector y protección.
     */
    public static List<String> installedRecognizedGames(Context context) {
        List<String> result = new ArrayList<>();
        if (context == null) return result;
        PackageManager pm = context.getPackageManager();
        Set<String> candidates = new LinkedHashSet<>(games(context));
        try {
            for (ApplicationInfo info : pm.getInstalledApplications(0)) {
                if (info == null || info.packageName == null) continue;
                boolean systemGame = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        ? info.category == ApplicationInfo.CATEGORY_GAME
                        : hasLegacyGameFlag(info);
                if (systemGame) {
                    SYSTEM_GAME_CACHE.put(info.packageName, true);
                    candidates.add(info.packageName);
                }
            }
        } catch (RuntimeException ignored) { }

        List<String> withLabel = new ArrayList<>();
        Map<String, String> labels = new ConcurrentHashMap<>();
        for (String pkg : candidates) {
            try {
                Intent launch = pm.getLaunchIntentForPackage(pkg);
                if (launch == null) continue;
                ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
                CharSequence label = pm.getApplicationLabel(info);
                labels.put(pkg, label == null ? pkg : label.toString());
                withLabel.add(pkg);
            } catch (Exception ignored) { }
        }
        Collections.sort(withLabel, (a, b) -> {
            String la = labels.get(a);
            String lb = labels.get(b);
            int cmp = (la == null ? a : la).compareToIgnoreCase(lb == null ? b : lb);
            return cmp != 0 ? cmp : a.compareTo(b);
        });
        result.addAll(withLabel);
        return result;
    }

    @SuppressWarnings("deprecation")
    private static boolean hasLegacyGameFlag(ApplicationInfo info) {
        return (info.flags & ApplicationInfo.FLAG_IS_GAME) != 0;
    }

    public static boolean validPackage(String packageName) {
        if (packageName == null) return false;
        String clean = packageName.trim();
        return clean.length() >= 4 && clean.matches("[A-Za-z0-9._]+")
                && clean.contains(".") && clean.indexOf('.') > 0
                && !clean.endsWith(".");
    }
}
