package org.droiddialogue.core;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;

public final class NetUtil {
    private NetUtil() {
    }

    /** Non-loopback IPv4 addresses of this device, for showing the address to enter in Home Assistant. */
    public static List<String> localIPv4() {
        List<String> out = new ArrayList<String>();
        try {
            Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
            while (en != null && en.hasMoreElements()) {
                NetworkInterface ni = en.nextElement();
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (!a.isLoopbackAddress() && a instanceof Inet4Address) {
                        out.add(a.getHostAddress());
                    }
                }
            }
        } catch (Exception e) {
            // ignore, the list is only informational
        }
        return out;
    }

    /** The address of this device that the peer can reach: the one in the same subnet. */
    public static String localIpFor(InetAddress peer) {
        try {
            Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
            while (en != null && en.hasMoreElements()) {
                NetworkInterface ni = en.nextElement();
                List<InterfaceAddress> list = ni.getInterfaceAddresses();
                if (list == null) {
                    continue;
                }
                for (int i = 0; i < list.size(); i++) {
                    InetAddress a = list.get(i).getAddress();
                    if (a instanceof Inet4Address && peer instanceof Inet4Address
                            && sameSubnet(a.getAddress(), peer.getAddress(), list.get(i).getNetworkPrefixLength())) {
                        return a.getHostAddress();
                    }
                }
            }
        } catch (Exception e) {
            // fall through
        }
        List<String> all = localIPv4();
        return all.isEmpty() ? "127.0.0.1" : all.get(0);
    }

    public static boolean sameSubnet(byte[] a, byte[] b, int prefix) {
        if (a.length != 4 || b.length != 4 || prefix < 0 || prefix > 32) {
            return false;
        }
        int bits = prefix;
        for (int i = 0; i < 4 && bits > 0; i++) {
            int mask = bits >= 8 ? 0xff : (0xff << (8 - bits)) & 0xff;
            if ((a[i] & mask) != (b[i] & mask)) {
                return false;
            }
            bits -= 8;
        }
        return true;
    }
}
