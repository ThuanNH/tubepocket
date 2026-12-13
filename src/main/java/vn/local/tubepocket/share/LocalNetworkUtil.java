package vn.local.tubepocket.share;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class LocalNetworkUtil {
    private static final class ScoredIp {
        final int score;
        final String ip;

        ScoredIp(int score, String ip) {
            this.score = score;
            this.ip = ip;
        }
    }

    private LocalNetworkUtil() {}

    @NonNull
    public static ServerSocket openServerSocket(int preferredPort) throws IOException {
        try {
            return new ServerSocket(preferredPort);
        } catch (IOException busy) {
            return new ServerSocket(0);
        }
    }

    @Nullable
    public static String getBestLocalIpv4Address() {
        List<String> all = getAllLocalIpv4Addresses();
        return all.isEmpty() ? null : all.get(0);
    }

    @NonNull
    public static List<String> getAllLocalIpv4Addresses() {
        List<ScoredIp> candidates = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            if (ifaces == null) return List.of();
            for (NetworkInterface nif : Collections.list(ifaces)) {
                if (nif == null || !nif.isUp() || nif.isLoopback()) continue;
                String name = nif.getName() != null
                        ? nif.getName().toLowerCase(Locale.ROOT) : "";
                int baseScore = interfacePriority(name);
                for (InetAddress addr : Collections.list(nif.getInetAddresses())) {
                    if (!(addr instanceof Inet4Address) || addr.isLoopbackAddress()) continue;
                    String ip = addr.getHostAddress();
                    if (ip == null || ip.isEmpty() || ip.startsWith("169.254.")) continue;
                    int score = baseScore + (addr.isSiteLocalAddress() ? 10 : 0);
                    candidates.add(new ScoredIp(score, ip));
                }
            }
        } catch (Throwable ignored) {
        }
        candidates.sort(Comparator.comparingInt((ScoredIp s) -> s.score).reversed());
        Set<String> unique = new LinkedHashSet<>();
        for (ScoredIp c : candidates) {
            unique.add(c.ip);
        }
        return new ArrayList<>(unique);
    }

    private static int interfacePriority(@NonNull String name) {
        if (name.startsWith("ap") || name.startsWith("softap") || name.startsWith("swlan")) {
            return 100;
        }
        if (name.startsWith("wlan") || name.startsWith("wifi")) {
            return 90;
        }
        if (name.startsWith("rndis") || name.startsWith("eth") || name.startsWith("usb")) {
            return 80;
        }
        if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("tun")
                || name.startsWith("ppp") || name.startsWith("dummy")) {
            return 10;
        }
        return 50;
    }
}
