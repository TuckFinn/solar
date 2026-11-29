package com.solar.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;

import com.solar.launcher.podcast.PodcastLibrary;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Enumeration;
import java.util.Locale;

/**
 * ponytail: online vs local-network checks + home shortcut visibility rules.
 * Hybrid offline/online: passive network work must gate on {@link #allowPassiveOnlineWork}.
 */
public final class ConnectivityHelper {
    private ConnectivityHelper() {}

    /**
     * True only when the device is already online — passive features (geo soft-default,
     * background NTP, diag scans, impact pings) must no-op when false so offline play stays snappy.
     * Never wakes Wi‑Fi. User-initiated actions (Sync now, Report Issue) may still opt into wake.
     */
    public static boolean allowPassiveOnlineWork(Context context) {
        return isOnline(context);
    }

    /** Any connected network (Wi‑Fi, mobile, Ethernet). */
    public static boolean isOnline(Context context) {
        if (context == null) return false;
        Context app = context.getApplicationContext();
        try {
            ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                NetworkInfo active = cm.getActiveNetworkInfo();
                if (active != null && active.isConnected()) return true;
                // ponytail: Y1 / API 17 often leaves active null while Wi‑Fi works — scan all interfaces
                NetworkInfo[] all = cm.getAllNetworkInfo();
                if (all != null) {
                    for (NetworkInfo ni : all) {
                        if (ni != null && ni.isConnected() && isInternetCapableType(ni.getType())) {
                            return true;
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return isWifiAssociated(app);
    }

    /** LAN / Wi‑Fi — PC Upload does not need internet. */
    public static boolean hasLocalNetwork(Context context) {
        if (context == null) return false;
        if (localIpv4(context) != null) return true;
        return isWifiAssociated(context.getApplicationContext());
    }

    public static String localIpv4(Context context) {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface ni = interfaces.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (isUsableIpv4(addr)) return addr.getHostAddress();
                }
            }
            if (context != null) {
                WifiManager wm = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                if (wm != null) {
                    int ip = wm.getConnectionInfo().getIpAddress();
                    if (ip != 0) {
                        return String.format(Locale.US, "%d.%d.%d.%d",
                                ip & 0xff, (ip >> 8) & 0xff, (ip >> 16) & 0xff, (ip >> 24) & 0xff);
                    }
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    /** Needs routable internet before showing a home shortcut (Reach / YouTube Audio; Themes offline OK). */
    public static boolean itemNeedsInternetForDiscovery(String id) {
        if (id == null) return false;
        id = HomeMenuConfig.migrateIdStatic(id);
        // 2026-07-15 — YouTube Audio mirrors Get Music: hide offline.
        return HomeMenuConfig.ID_SOULSEEK.equals(id)
                || HomeMenuConfig.ID_YOUTUBE_AUDIO.equals(id);
    }

    /** Set by MainActivity when Reach login fails on an online network. */
    private static volatile boolean reachLoginOk = true;
    private static volatile boolean reachEnabled = true;
    /** False when NAT-PMP cannot map listen port — peer transfers gated. */
    private static volatile boolean reachPeerOk = true;
    private static volatile boolean deezerEnabled = true;
    private static volatile boolean deezerLoginOk = false;

    public static void setDeezerEnabled(boolean enabled) {
        deezerEnabled = enabled;
    }

    public static void setDeezerLoginOk(boolean ok) {
        deezerLoginOk = ok;
    }

    public static boolean isDeezerEnabled() {
        return deezerEnabled;
    }

    public static boolean isDeezerLoginOk() {
        return deezerLoginOk;
    }

    public static void setReachLoginOk(boolean ok) {
        reachLoginOk = ok;
    }

    public static void setReachEnabled(boolean enabled) {
        reachEnabled = enabled;
    }

    public static void setReachPeerOk(boolean ok) {
        reachPeerOk = ok;
    }

    public static boolean isReachEnabled() {
        return reachEnabled;
    }

    public static boolean isReachLoginOk() {
        return reachLoginOk;
    }

    public static boolean isReachPeerOk() {
        return reachPeerOk;
    }

    /**
     * Get Music home shortcut: Deezer and/or Reach when configured and reachable.
     * 2026-07-19 — Null prefs: Soulseek treated OFF (hard opt-in); Deezer from runtime flags only.
     * Was: also (reachEnabled && login && peer). Reversal: restore that OR branch.
     */
    public static boolean isGetMusicShortcutAvailable(SharedPreferences prefs) {
        if (prefs != null) {
            return GetMusicSources.anyAvailable(prefs,
                    ReachPolicy.isSoulseekActive(prefs),
                    ReachPolicy.isDeezerActive(prefs));
        }
        // No prefs snapshot — do not unlock via Soulseek runtime flags alone.
        return deezerEnabled && deezerLoginOk;
    }

    /** Active route is cellular — Soulseek peer TCP is usually blocked (CG-NAT). */
    public static boolean isMobileActive(Context context) {
        if (context == null) return false;
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getApplicationContext()
                    .getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            NetworkInfo active = cm.getActiveNetworkInfo();
            if (active != null && active.isConnected()
                    && active.getType() == ConnectivityManager.TYPE_MOBILE) {
                return true;
            }
            NetworkInfo[] all = cm.getAllNetworkInfo();
            if (all != null) {
                boolean mobile = false;
                boolean wifi = false;
                for (NetworkInfo ni : all) {
                    if (ni == null || !ni.isConnected()) continue;
                    if (ni.getType() == ConnectivityManager.TYPE_MOBILE) mobile = true;
                    if (ni.getType() == ConnectivityManager.TYPE_WIFI) wifi = true;
                }
                return mobile && !wifi;
            }
        } catch (Exception ignored) {}
        return false;
    }

    /** Needs routable internet before starting an online-only action. */
    public static boolean itemNeedsInternet(String id) {
        return itemNeedsInternetForDiscovery(id);
    }

    /** Needs local IP only (PC Upload web server on LAN). */
    public static boolean itemNeedsLocalNetwork(String id) {
        return id != null && HomeMenuConfig.ID_PC_UPLOAD.equals(HomeMenuConfig.migrateIdStatic(id));
    }

    /** @deprecated use {@link #itemNeedsInternet} or {@link #itemNeedsLocalNetwork} */
    public static boolean itemNeedsOnline(String id) {
        return itemNeedsInternet(id) || itemNeedsLocalNetwork(id);
    }

    public static boolean shouldShowHomeShortcut(Context context, String id) {
        if (context == null) return shouldShowHomeShortcut(id, false, false, false);
        SharedPreferences prefs = PrefsWriteAudit.get(context, "SOLAR_SETTINGS");
        return shouldShowHomeShortcut(id,
                isOnline(context),
                hasLocalNetwork(context),
                PodcastLibrary.hasSavedContent(),
                prefs);
    }

    static boolean shouldShowHomeShortcut(String id, boolean internetAvailable,
            boolean localNetworkAvailable, boolean podcastsSaved) {
        return shouldShowHomeShortcut(id, internetAvailable, localNetworkAvailable, podcastsSaved, null);
    }

    /**
     * 2026-07-19 — Get Music shortcut uses prefs when present (Soulseek hard opt-in).
     * Was: isGetMusicShortcutAvailable(null) always. Reversal: null-only path.
     */
    static boolean shouldShowHomeShortcut(String id, boolean internetAvailable,
            boolean localNetworkAvailable, boolean podcastsSaved, SharedPreferences prefs) {
        if (id == null) return false;
        id = HomeMenuConfig.migrateIdStatic(id);
        if (HomeMenuConfig.ID_MORE.equals(id)) return true;
        if (HomeMenuConfig.ID_SOULSEEK.equals(id)) {
            return internetAvailable && isGetMusicShortcutAvailable(prefs);
        }
        // 2026-09-14 — Navidrome home shortcut: any network (LAN or tailnet/internet) and a
        // configured server; otherwise the row would only lead to the setup screen.
        if (HomeMenuConfig.ID_NAVIDROME.equals(id)) {
            return (internetAvailable || localNetworkAvailable)
                    && prefs != null && com.solar.launcher.navidrome.NavidromePrefs.isConfigured(prefs);
        }
        // Discovery lists come from nookTunes (the same server as Navidrome) and
        // the songs come from Deezer, so it needs a reachable network, that
        // server configured, and a usable Deezer -- any one missing and the row
        // would only lead to an error.
        if (HomeMenuConfig.ID_DISCOVERY.equals(id)) {
            if ((internetAvailable || localNetworkAvailable) && prefs != null
                    && com.solar.launcher.navidrome.NavidromePrefs.isConfigured(prefs)
                    && com.solar.launcher.deezer.DeezerAccount.hasUsableDeezer(prefs)) return true;
            // 2026-11-29 — offline with packed lists: the row stays, and Discovery opens
            // on its Packed folder (Tucker's photo: Discovery gone from home off Wi-Fi,
            // though the screen itself had played packs offline since 2026-11-10).
            return hasPackedSongs();
        }
        if (itemNeedsInternetForDiscovery(id)) return internetAvailable;
        if (itemNeedsLocalNetwork(id)) return localNetworkAvailable;
        if (HomeMenuConfig.ID_PODCASTS.equals(id)) return internetAvailable || podcastsSaved;
        return true;
    }

    /** Any Discovery list packed on this Y1 with at least one song. */
    static boolean hasPackedSongs() {
        try {
            for (com.solar.launcher.discovery.PackStore.Pack pk
                    : com.solar.launcher.discovery.PackStore.all()) {
                if (pk != null && pk.have() > 0) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    public static boolean shouldShowMenuItem(Context context, String id) {
        return shouldShowHomeShortcut(context, id);
    }

    /** Wi‑Fi associated (networkId set) — reliable on Y1 when ConnectivityManager lies. */
    static boolean isWifiAssociated(Context context) {
        try {
            WifiManager wm = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
            if (wm == null || !wm.isWifiEnabled()) return false;
            WifiInfo info = wm.getConnectionInfo();
            return info != null && info.getNetworkId() != -1;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isInternetCapableType(int type) {
        return type == ConnectivityManager.TYPE_WIFI
                || type == ConnectivityManager.TYPE_MOBILE
                || type == ConnectivityManager.TYPE_ETHERNET;
    }

    private static boolean isUsableIpv4(InetAddress addr) {
        if (!(addr instanceof Inet4Address) || addr.isLoopbackAddress()) return false;
        String ip = addr.getHostAddress();
        return ip != null && !"0.0.0.0".equals(ip);
    }
}
