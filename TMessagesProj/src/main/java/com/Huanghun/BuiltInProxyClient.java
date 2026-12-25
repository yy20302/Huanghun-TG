package com.Huanghun;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.SharedConfig;
import org.telegram.tgnet.ConnectionsManager;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Local-only proxy bookkeeping.
 *
 * The Huanghun author server client (remote config / announcement / force
 * update / server-issued "custom proxies") has been removed entirely: this
 * class no longer performs any network access. It only keeps the local
 * fingerprints of proxies the user imported through their own subscription,
 * plus a one-time purge of residue left by the removed author service.
 */
public final class BuiltInProxyClient {
    private static final String PREFS = "mainconfig";
    private static final String MANAGED_KEYS = "huanghun_builtin_proxy_keys";
    private static final String SUBSCRIPTION_KEYS = "huanghun_proxy_subscription_keys";

    private BuiltInProxyClient() {
    }

    /**
     * Remove residue of the deleted author service: cached remote config
     * keys and any server-issued proxies still in the local proxy list.
     * Proxies from the user's own subscription are kept.
     */
    public static void purgeAuthorServerResidue() {
        try {
            SharedPreferences preferences = preferences();
            SharedPreferences.Editor editor = preferences.edit();
            editor.remove("huanghun_config_revision");
            editor.remove("huanghun_latest_version");
            editor.remove("huanghun_update_url");
            editor.remove("huanghun_force_update");
            editor.remove("huanghun_announcement");
            editor.remove("huanghun_proxy_count");
            editor.remove("huanghun_proxy_revision");
            editor.apply();

            boolean removedCurrent = false;
            for (SharedConfig.ProxyInfo info : new ArrayList<>(SharedConfig.proxyList)) {
                if (isServerManagedProxy(info) && !isSubscriptionProxy(info)) {
                    if (SharedConfig.currentProxy == info) {
                        removedCurrent = true;
                    }
                    SharedConfig.deleteProxy(info);
                }
            }
            if (removedCurrent) {
                SharedConfig.currentProxy = null;
                preferences.edit()
                        .putBoolean("proxy_enabled", false)
                        .putBoolean("proxy_enabled_calls", false)
                        .apply();
                ConnectionsManager.setProxySettings(false, "", 0, "", "", "");
            }
            setManagedProxies(new ArrayList<>());
            SharedConfig.saveProxyList();
        } catch (Throwable ignored) {
            // Residue cleanup must never block startup.
        }
    }

    public static void setManagedProxies(List<SharedConfig.ProxyInfo> proxies) {
        JSONArray json = new JSONArray();
        if (proxies != null) {
            for (SharedConfig.ProxyInfo proxy : proxies) json.put(fingerprint(proxy));
        }
        preferences().edit().putString(MANAGED_KEYS, json.toString()).apply();
        synchronized (BuiltInProxyClient.class) {
            cachedManagedKeys = null;
        }
    }

    /** 机场订阅导入的节点单独记一份指纹，避免和其它列表互相覆盖。 */
    public static void setSubscriptionProxies(List<SharedConfig.ProxyInfo> proxies) {
        JSONArray json = new JSONArray();
        if (proxies != null) {
            for (SharedConfig.ProxyInfo proxy : proxies) json.put(fingerprint(proxy));
        }
        preferences().edit().putString(SUBSCRIPTION_KEYS, json.toString()).apply();
        synchronized (BuiltInProxyClient.class) {
            cachedSubscriptionKeys = null;
        }
    }

    private static Set<String> cachedManagedKeys;
    private static Set<String> cachedSubscriptionKeys;

    public static boolean isManagedProxy(SharedConfig.ProxyInfo proxy) {
        return isServerManagedProxy(proxy) || isSubscriptionProxy(proxy);
    }

    /** 只判断是否来自已删除的作者服务器下发的定制代理（用于清理残留）。 */
    public static boolean isServerManagedProxy(SharedConfig.ProxyInfo proxy) {
        if (proxy == null) return false;
        Set<String> keys;
        synchronized (BuiltInProxyClient.class) {
            if (cachedManagedKeys == null) {
                cachedManagedKeys = new HashSet<>();
                String saved = preferences().getString(MANAGED_KEYS, "[]");
                try {
                    JSONArray json = new JSONArray(saved);
                    for (int i = 0; i < json.length(); i++) cachedManagedKeys.add(json.optString(i));
                } catch (Exception ignore) {}
            }
            keys = cachedManagedKeys;
        }
        return keys.contains(fingerprint(proxy));
    }

    /** 只判断是否来自用户导入的机场订阅。 */
    public static boolean isSubscriptionProxy(SharedConfig.ProxyInfo proxy) {
        if (proxy == null) return false;
        Set<String> keys;
        synchronized (BuiltInProxyClient.class) {
            if (cachedSubscriptionKeys == null) {
                cachedSubscriptionKeys = new HashSet<>();
                String saved = preferences().getString(SUBSCRIPTION_KEYS, "[]");
                try {
                    JSONArray json = new JSONArray(saved);
                    for (int i = 0; i < json.length(); i++) cachedSubscriptionKeys.add(json.optString(i));
                } catch (Exception ignore) {}
            }
            keys = cachedSubscriptionKeys;
        }
        return keys.contains(fingerprint(proxy));
    }

    /** 当前订阅节点指纹集合的快照，用于同步后清理已下线的节点。 */
    public static Set<String> getSubscriptionFingerprints() {
        synchronized (BuiltInProxyClient.class) {
            if (cachedSubscriptionKeys == null) {
                cachedSubscriptionKeys = new HashSet<>();
                String saved = preferences().getString(SUBSCRIPTION_KEYS, "[]");
                try {
                    JSONArray json = new JSONArray(saved);
                    for (int i = 0; i < json.length(); i++) cachedSubscriptionKeys.add(json.optString(i));
                } catch (Exception ignore) {}
            }
            return new HashSet<>(cachedSubscriptionKeys);
        }
    }

    static String fingerprint(SharedConfig.ProxyInfo proxy) {
        try {
            String material = safe(proxy.address) + "\n" + proxy.port + "\n" + safe(proxy.username) + "\n"
                    + safe(proxy.password) + "\n" + safe(proxy.secret);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(material.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte b : digest) result.append(String.format(java.util.Locale.US, "%02x", b & 0xff));
            return result.toString();
        } catch (Exception ignored) {
            return safe(proxy.address) + ":" + proxy.port;
        }
    }

    private static String safe(String value) { return value == null ? "" : value; }

    private static SharedPreferences preferences() {
        return ApplicationLoader.applicationContext.getSharedPreferences(PREFS, 0);
    }
}
